"""PreToolUse guard of the litany layer (docs/litany/ADR-0001-litany-triage.md).

Reads the hook JSON from stdin as UTF-8 bytes (never as locale text) and answers:
  deny - secret files, direct edits of the Mobius tree, owner-only scripts;
  ask  - dangerous or outward-facing shell commands (one "yes" = one call);
  (no output) - everything else.
Fail-closed on unreadable input and on a check that crashes (quiz 10.12); a guard that cannot start at all (no Python, a broken
path) is blocked by "onFailure": "block" in .claude/settings.json (Claude Code v2.1.295+). The self-test is .claude/hooks/test_guard.py.

The guard stops ACCIDENTS, not a deliberate way around it (owner quiz 19.12): the natural paths are closed; obfuscation, a script
written to a file, a pager or editor with a shell escape are forbidden by the text of the rules, not by this file.
The secret folders (server config, the cloud key folder) are closed for the shell too, not only for Grep / Glob (owner quiz 18.12,
19.12): a content search over server, server/login|game or their config folder; a wildcard inside server/(login|game)/config; a
reading or search program in a command that names the config folder or enters server/ (cd), or run from a working folder inside
server/ (the event cwd; a cd in the line does not lift it); a recursive search that does not read .gitignore (grep -r, findstr /s,
gci -r with a reader anywhere in the line, rg -u, git grep --no-index) over the project root, where server/ lies; the cloud key
folder. A program counts at the head of a simple command and nested in it (timeout 5 cat, xargs cat, find -exec cat {} +,
% { gc $_ }, $(grep ...)); a word is checked in each bash brace variant (server/{login,game}/config); a path with .. is also
read from a working folder inside server/ (cat ../config/x from server/game/data) - review 4, 19.12. A shell line is read several ways (READINGS: plain quotes, cmd with ^, POSIX / MSVCRT with \\, PowerShell with `) and these
rules deny when any reading trips them; a known shell (owner quiz 5, 19.12: Bash - posix, PowerShell - powershell) reads the top
line its own way only, a wrapped line (cmd /c, bash -c ...) is read every way. Heredoc and here-string bodies are data, unless the
line feeds them to a shell. The parser
(Command, command_parses, program, the wrappers) may be imported by the guard of another agent; its own rules live in its file.
"""
import fnmatch
import functools
import json
import posixpath
import re
import sys
from pathlib import Path
from typing import NamedTuple

# cloud_key.bin / cloud_key.url - the key of the companion's cloud model (src/aibots/AiCloudKey.java, ADR-0037; quiz 10.12)
SECRET_NAMES = r"database\.ini|hexid\.txt|agent\.ini|cloud_key\.(?:bin|url)"
SECRET_PATH = re.compile(rf"(?:^|/)(?:{SECRET_NAMES})$|(?:^|/)\.env(?:\.[^/]*)?$|\.cnf$")
SECRET_IN_COMMAND = re.compile(rf"{SECRET_NAMES}|\.cnf\b|(?:^|[\s/\"'=])\.env\b")
SERVER_CONFIG_DIR = re.compile(r"(?:^|/)server(?:/(?:login|game)(?:/config)?)?/?$")
CLOUD_KEY_DIR = re.compile(r"(?:^|/)appdata/local/l2singleplayer(?:/|$)")
# The cloud key folder in a shell command (quiz 19.12): the path AppData/Local/L2Single..., or the local application data folder
# (%LOCALAPPDATA%, $env:LOCALAPPDATA, ${env:LOCALAPPDATA}, GetFolderPath('LocalApplicationData')) together with its name or the key
CLOUD_KEY_PATH = re.compile(r"appdata/+local/+l2single")
CLOUD_KEY_BASE = re.compile(r"localappdata|localapplicationdata")
CLOUD_KEY_NAME = re.compile(r"l2single|cloud_key")
# A path that runs through server/<login|game>/<config> - each part may be a wildcard (checked by fnmatch in config_wildcard)
CONFIG_WALK = re.compile(r"(?:^|[^\w.-])server/([^/\s\"'|;&<>()]*)/([^/\s\"'|;&<>()]*)(/[^\s\"'|;&<>()]*)?")
CONFIG_FOLDER = re.compile(r"(?:^|/)server/([^/]+)/([^/]+)$")
WILDCARD = re.compile(r"[*?\[]")
SEARCH_PROGRAMS = {"rg", "grep", "egrep", "fgrep", "findstr", "select-string", "sls", "ag", "ack"}
# Programs that print or carry file contents (quiz 19.12): with the config folder named, or after a cd into server/, denied
READ_PROGRAMS = SEARCH_PROGRAMS | {
    "cat", "type", "gc", "get-content", "more", "less", "head", "tail", "sort", "strings", "xxd", "od", "format-hex", "certutil",
    "base64", "copy", "cp", "xcopy", "robocopy", "move", "mv", "tar", "compress-archive", "7z", "zip",
    # review 4, finding 5: editors of a stream, comparers, copiers and dumpers print or carry the contents too
    "sed", "awk", "gawk", "mawk", "nawk", "diff", "diff3", "sdiff", "cmp", "fc", "comp", "copy-item", "cpi", "move-item", "mi",
    "rsync", "scp", "hexdump", "nl", "tac", "cut", "paste", "iconv", "import-csv"}
CD_PROGRAMS = {"cd", "pushd", "set-location", "sl", "chdir", "push-location"}
LISTERS = {"gci", "get-childitem", "ls", "dir"}
LISTER_PARTNERS = {"sls", "select-string", "findstr", "gc", "get-content", "cat", "type"}  # gci -r | <one of these, any word>
PARTNER_WRAP = re.compile(r"^(?:\$?\(|\{)+|[});]+$")  # { gc $_ }, (gc x), $(gc x) around a partner word
# .NET readers of a file (review 4, finding 6): ReadAll*, ReadLines, OpenText, OpenRead, Open(, a StreamReader
READ_ALL = re.compile(r"\[(?:system\.)?io\.(?:file\]::(?:readall|readlines|opentext|openread|open\b)|streamreader\])")
# A nested command (review 4, finding 1): a word inside a simple command that names one of these programs starts a command of
# its own - timeout 5 cat *, xargs cat, find -exec cat {} +, % { gc $_ }, foreach (...) { gc $f }, $(grep ...), `grep ...`
NESTED_PROGRAMS = READ_PROGRAMS | LISTERS | CD_PROGRAMS | {"git"}
NESTED_LEAD = re.compile(r"^(?:[$@]?\(|\{|`)+")
NESTED_TAIL = ")};`"  # stripped from the end of the words of a nested command ('}' only while it closes no '{' of the word)
# Bash brace expansion (review 4, finding 3): {a,b} - one variant per item; a group without a comma ({1..3}) is a mask
BRACE_GROUP = re.compile(r"\{[^{}\s]*,[^{}\s]*\}")
BRACE_LIMIT = 64  # variants of one word; more - the word is judged unsafe (fail-closed)
# A working folder inside server/ at any depth: a path with .. is read from it too (review 4, finding 2)
SERVER_INSIDE = re.compile(r"(?:^|/)server(?:/|$)")
UP_PATH = re.compile(r"(?:^|/)\.\.(?:/|$)")
UNKNOWN_ROOT = "\0"  # a search root the guard cannot read (git -C $x): unsafe
# The working folder of the call inside server/ (owner quiz 5, 19.12): any reading program there can take in Database.ini
SERVER_CWD = re.compile(r"(?:^|/)server(?:/(?:login|game)(?:/config(?:/.*)?)?)?$")
LISTER_VALUES = ("filter", "include", "exclude", "depth", "attributes")
LISTER_PATHS = ("path", "literalpath", "lp", "pspath")
CWD_WORDS = {"$pwd", "${pwd}", "pwd", "%cd%", "get-location", "$pwd.path", "get-location.path", "(get-location).path"}
# Flags that take the next word as a value (not as the pattern): only where the flag is a value flag for sure (a switch listed
# here would shift the "first positional = pattern" onto the real path - fail-open)
SEARCH_VALUE_FLAGS = {
    "rg": {"-t", "-T", "-g", "-m", "-A", "-B", "-C", "-j", "-M", "-E", "--type", "--type-not", "--glob", "--iglob", "--max-count",
           "--context", "--after-context", "--before-context", "--max-depth", "--threads", "--max-columns", "--encoding"},
    "grep": {"-m", "-A", "-B", "-C", "-d", "-D", "--max-count", "--context", "--after-context", "--before-context",
             "--include", "--exclude", "--exclude-dir"},
}
REDIRECT = re.compile(r"^\d?(?:>>?|<)(&\d)?(.*)$")
WRAPPING = re.compile(r"^(?:[$@]?\(|\{)+")
BLANKS = re.compile(r"[ \t\f\v]+")
EXE_SUFFIX = re.compile(r"\.(?:exe|com)$")
POSIX_DOUBLE = re.compile(r'\\(["\\$`])')
POWERSHELL_DOUBLE = re.compile(r"`(.)", re.S)
PS_COMMAND_FLAGS = {"-c", "-com", "-comm", "-comma", "-comman", "-command", "/c", "/command"}
PS_FILE_FLAGS = {"-f", "-fi", "-fil", "-file", "/f", "/file"}
# -EncodedCommand: -e, -ec and every prefix from -en on (quiz 19.12: the same answer as an encoded command in DANGEROUS)
PS_ENCODED_FLAGS = {"-e", "-ec", "/e", "/ec"} | {lead + "encodedcommand"[:size] for lead in "-/" for size in range(2, 15)}
PS_VALUE_FLAGS = {"-ex", "-ep", "-exec", "-executionpolicy", "-wd", "-workingdirectory", "-w", "-windowstyle", "-v", "-version",
                  "-if", "-inputformat", "-of", "-outputformat", "-psconsolefile", "-config", "-configurationname", "-settings",
                  "-settingsfile", "-custompipename", "-ea", "-encodedarguments"}
SH_VALUE_FLAGS = {"-o", "-O", "+o", "+O", "--rcfile", "--init-file"}
WSL_VALUE_FLAGS = {"-d", "--distribution", "-u", "--user", "--cd", "--shell-type"}
INHERITING = ("cmd", "bash", "sh", "zsh", "wsl")  # wrappers whose inner commands read the wrapper's own stdin
START_FLAG = re.compile(r"^(?://?[a-z]+|-[a-z]+(?::\S*)?)$", re.I)
START_VALUE_FLAGS = ("/d", "/node", "/affinity")
SP_SWITCHES = ("nonewwindow", "wait", "passthru", "loaduserprofile", "usenewenvironment")
CONHOST_VALUE_FLAGS = ("--width", "--height", "--signal", "--server", "--feature", "--vtmode")
ENV_ASSIGN = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=")
DIR_SWITCH = re.compile(r"^/{1,2}-?[a-z]{1,2}(?::[a-z-]*)?$", re.I)
SHELL_FEED = re.compile(r"(?:^|[\s|;&(/\\\"'])(?:bash|sh|zsh|dash|ksh|cmd|powershell|pwsh|wsl|%comspec%|\$env:comspec"
                        r"|\$\{env:comspec\})(?:\.exe)?(?=$|[\s|;&)\"'<])", re.I)
MOBIUS_TREE = re.compile(r"(?:^|/)l2j_mobius/")
PARSE_BUDGET = 4_000_000  # characters scanned for one command line, every reading and wrapped command included; more is denied

SEG = r"[^|;&\n]*"
# Owner-only: setup steps 02 / 02a / 03 / 03b / 05 and every way to start the servers or the models (owner quiz 18.12, ADR-0080):
# start_server.bat and what it calls (run/game.bat, run/login.bat), a direct java -jar of the server jars, the .sh launchers,
# the model launchers in llm/ and llama-server with a model. Reading the jars (hash, unzip) and listing processes stay allowed.
OWNER_ONLY = re.compile(
    r"setup/(?:02a?|03b?|05)_\w+\.(?:bat|ps1)|start_server\.bat"
    r"|(?:^|[^\w.-])(?:game|login)\.bat\b"
    r"|(?:gameserver|loginserver)(?:task)?\.sh\b"
    rf"|-jar\b{SEG}?(?:gameserver|loginserver)\.jar"
    r"|(?:^|[^\w.-])(?:start_llm\w*|run_[48]b)\.bat\b"
    rf"|llama-server\b{SEG}\s(?:-m|--model|-hf)\s"
)

HIDDEN_LABEL = "command hidden from the guard (eval / encoded)"
DANGEROUS = [
    (r"\brm\s+(?:-\w+\s+)*-\w*[rf]", "rm -r / rm -f"),
    (rf"\b(?:remove-item|ri|rd|rmdir|del|erase)\b{SEG}(?:-recurse|-force|\s/s\b|\s-r\b)", "recursive or forced delete"),
    (rf"\bgit\b{SEG}\breset\b{SEG}--hard", "git reset --hard"),
    (rf"\bgit\b{SEG}\bclean\b{SEG}\s-\w*f", "git clean -f"),
    (rf"\bgit\b{SEG}\bpush\b", "git push (outward-facing; force push included)"),
    (rf"\bgit\b{SEG}\bcheckout\b{SEG}\s--(?:\s|$)", "git checkout -- (drops edits)"),
    (rf"\bgit\b{SEG}\brestore\b", "git restore (drops edits)"),
    (r"\b(?:drop\s+(?:table|database|schema|user)|truncate\s+table|delete\s+from)\b", "destructive SQL"),
    (r"\b(?:stop-process|taskkill|pkill)\b|\bkill\s+-9\b", "killing processes"),
    (r"\b(?:stop-service|restart-service|net\s+stop)\b|\bsc(?:\.exe)?\s+(?:stop|delete)\b", "stopping services"),
    (r"\b(?:mkfs|diskpart|format-volume)\b|\bdd\s+if=", "disk-level command"),
    (r"drivers/etc/hosts", "Windows hosts file"),
    (r"-encodedcommand\b|-enc\s|\binvoke-expression\b|\biex\b|\beval\s", HIDDEN_LABEL),
]
DANGEROUS = [(re.compile(p), label) for p, label in DANGEROUS]
FORCE_DELETE_BRANCH = re.compile(rf"\bgit\b{SEG}\bbranch\b{SEG}\s-D\b")  # case-sensitive: -d is safe

SECRET_REASON = "The command names a secret file (Database.ini / hexid.txt / agent.ini / cloud_key.bin / cloud_key.url / .env / *.cnf) - CLAUDE.md 4a.1."
SERVER_SEARCH_REASON = "Content search over server config would print Database.ini (CLAUDE.md 4a.1). Search a narrower path."
CONFIG_WILDCARD_REASON = ("A wildcard inside server/(login|game)/config can take in Database.ini (CLAUDE.md 4a.1). Name the file"
                          " (listing the folder without a mask is allowed).")
CONFIG_READ_REASON = ("A reading or search program in a command that names the server config folder or enters server/ can print"
                      " Database.ini (CLAUDE.md 4a.1). Name the file (type server/game/config/Player.ini) or list the folder alone.")
UNIGNORED_REASON = ("A recursive search that does not read .gitignore over the project root walks into server/ and prints"
                    " Database.ini (CLAUDE.md 4a.1). Use rg (it skips the ignored server/) or a narrower path.")
SERVER_CWD_REASON = ("A reading or search program run from a working folder inside server/ (server, server/login|game, their"
                     " config) can print Database.ini (CLAUDE.md 4a.1). Read by the path from the project root: first cd to the"
                     " root in a separate call.")
CLOUD_KEY_REASON = "The folder of the cloud model key (cloud_key.bin / cloud_key.url, AiCloudKey) is never searched or listed."


def norm(text: str) -> str:
    return text.replace("\\", "/").lower()


def canonical(path: str) -> str | None:
    """A lower-case absolute path as d:/x (from d:\\x, /d/x of Git Bash, /mnt/d/x of WSL); None when the path is relative."""
    path = norm(path)
    drive = re.match(r"^([a-z]):(.*)$", path, re.S) or re.match(r"^(?:/mnt|/cygdrive)?/([a-z])((?:/.*)?)$", path, re.S)
    if drive:
        return drive[1] + ":" + posixpath.normpath("/" + drive[2].lstrip("/"))
    if path.startswith(("/", "~")):
        return posixpath.normpath(path)
    return None


PROJECT_ROOT = canonical(str(Path(__file__).resolve().parents[2])) or ""


def answer(decision: str, reason: str) -> None:
    payload = {
        "hookSpecificOutput": {
            "hookEventName": "PreToolUse",
            "permissionDecision": decision,
            "permissionDecisionReason": reason,
        }
    }
    sys.stdout.buffer.write(json.dumps(payload, ensure_ascii=False).encode("utf-8"))
    sys.exit(0)


def check_path_tool(tool: str, tool_input: dict) -> None:
    path = norm(str(tool_input.get("file_path") or tool_input.get("notebook_path") or ""))
    if SECRET_PATH.search(path):
        answer("deny", "Secret file (CLAUDE.md 4a.1): passwords / keys are never opened. Ask the owner for the non-secret lines.")
    if tool != "Read" and MOBIUS_TREE.search(path):
        answer("deny", "The Mobius tree is generated: core changes go only through Apply-Hook in setup/09_build_bots.ps1 (CLAUDE.md 4).")


def check_search_tool(tool: str, tool_input: dict) -> None:
    path = norm(str(tool_input.get("path") or ""))
    if SECRET_PATH.search(path) or (tool == "Grep" and SERVER_CONFIG_DIR.search(path)):
        answer("deny", SERVER_SEARCH_REASON)
    if CLOUD_KEY_DIR.search(path):
        answer("deny", CLOUD_KEY_REASON)


# --- the shell command parser (may be imported by the guard of another agent) ---

class Command(NamedTuple):
    """One simple command of a shell line as one reading sees it."""
    words: list[str]  # case kept; quotes and escapes resolved, backslashes turned into /, redirections dropped
    stdin: bool = False  # stdin is not the terminal: after a |, < file, a heredoc / here-string, inside a script fed to a shell
    detached: bool = False  # runs in a new console window (start without /b, Start-Process without -NoNewWindow)


class Wrapped(NamedTuple):
    """A command line that a wrapper runs (cmd /c, powershell -Command, bash -c, wsl, start, Start-Process, conhost, env)."""
    text: str
    inherit: bool  # the inner commands read the wrapper's own stdin
    detached: bool = False
    stdin: bool = False  # the wrapper gives the inner command a stdin of its own (Start-Process -RedirectStandardInput)


# The readings of a line (quiz 19.12, fail-closed): (quote characters, escape character, ';' separates). plain - '...' and "..."
# with no escape (the reading of 18.12); cmd - only "...", ^ escapes outside quotes, ';' is no separator; posix - bash and MSVCRT:
# \" and \\ inside "...", \x outside (but \x that is not a quote / blank / operator stays: server\game is a Windows path, not an
# escape); powershell - ` escapes outside '...'. A reading differs from plain only when the line holds one of its marks.
READINGS = {"plain": ("'\"", "", True), "cmd": ("\"", "^", False), "posix": ("'\"", "\\", True), "powershell": ("'\"", "`", True)}
READING_MARKS = {"cmd": ("'", "^", ";"), "posix": ("\\", "$'", '$"'), "powershell": ("`",)}
POSIX_ALONE = set(" \t\"'\\|;&<>()`$")
ANSI_C = {"n": "\n", "t": "\t"}  # bash $'...': \\ \' \n \t; any other \x gives x


def token_pattern(quotes: str, escape: str, semicolon: bool) -> re.Pattern:
    """One token of a reading: here-string / heredoc start, escape, quoted run, separator, < redirection, blanks, plain words.
    The posix reading knows bash $'...' (ANSI-C) and $"..." (as "...") too (review 4, finding 4)."""
    esc = re.escape(escape)
    double = {"\\": r'"(?:[^"\\]|\\.)*"?', "`": r'"(?:[^"`]|`.)*"?'}.get(escape, r'"[^"]*"?')
    posix = escape == "\\"
    special = "\\s\"'|;&<@" + esc + ("$" if posix else "")
    found = [r"(?P<here>@(?P<hq>['\"])[ \t]*(?=\r?\n))",
             r"(?P<heredoc><<(?!<)(?P<tabs>-?)[ \t]*(?P<delim>'[^'\n]*'|\"[^\"\n]*\"|\\?[\w.-]+))"]
    found += [rf"(?P<esc>{esc}.)"] if escape else []
    found += [r"(?P<ansi>\$'(?:[^'\\]|\\.)*'?)", r'(?P<ldq>\$"(?:[^"\\]|\\.)*"?)'] if posix else []
    found += [rf"(?P<dq>{double})"] + ([r"(?P<sq>'[^']*'?)"] if "'" in quotes else [])
    found += [r"(?P<sep>&&|\|\||\||" + (";|" if semicolon else "") + r"\r?\n|\r|(?<!>)&(?!>))",
              r"(?P<input><(?:<<)?)", r"(?P<ws>[ \t\f\v]+)",
              rf"(?P<run>[^{special}]+(?:[ \t\f\v]+[^{special}]+)*)", r"(?P<other>.)"]
    return re.compile("|".join(found), re.S)


PATTERNS = {name: token_pattern(*spec) for name, spec in READINGS.items()}


def call_stripped(words: list[str]) -> list[str]:
    """The words of a simple command without the call prefixes & . call @."""
    while words and words[0].lower() in ("&", ".", "call", "@"):
        words = words[1:]
    if words and words[0].startswith("@"):
        words = [words[0][1:]] + words[1:]
    return [word for word in words if word]


def closes_name(word: str) -> bool:
    """The ')' at the end closes a '(' of a file name ("D:/Project (1)", copy(2)), not a wrapper ($(x), @(x), -Path:(x), f(a/b))."""
    depth = 0
    for index in range(len(word) - 1, 0, -1):
        depth += {")": 1, "(": -1}.get(word[index], 0)
        if depth == 0:
            before, inside = word[index - 1], word[index + 1:-1]
            return (before.isalnum() or before in " _-./\\") and not any(char in inside for char in "/\\$")
    return False


def strip_tail(word: str, chars: str) -> str:
    """The word without the closing wrappers at its end ($(x), { gc $_ }, `x`); a '}' that closes a '{' of the word stays
    (server/{login,game} is a brace word, ${env:x} a variable), and so does a ')' of a file name: the project may live in
    "D:/Project (1)", and a root without its last character is not recognised as the root."""
    while word and word[-1] in chars:
        if word[-1] == "}" and word.count("{") >= word.count("}"):
            break
        if word[-1] == ")" and closes_name(word):
            break
        word = word[:-1]
    return word


def ansi_c(body: str) -> str:
    """The text of a bash $'...' quote (its body after $'): \\\\ \\' \\n \\t, any other \\x gives x; a bare ' ends it."""
    found, index = [], 0
    while index < len(body) and body[index] != "'":
        if body[index] == "\\" and index + 1 < len(body):
            found.append(ANSI_C.get(body[index + 1], body[index + 1]))
            index += 2
            continue
        found.append(body[index])
        index += 1
    return "".join(found)


class Scanner:
    """One reading of a shell line: its simple commands in order. A heredoc (<<X, <<'X', <<-X ... X) or here-string (@'...'@,
    @"..."@) body is data and is skipped - unless its line feeds it to a shell (SHELL_FEED): then its lines are commands too."""

    def __init__(self, text: str, reading: str) -> None:
        self.text, self.reading, self.pattern = text, reading, PATTERNS[reading]
        self.commands: list[Command] = []
        self.words: list[str] = []
        self.parts: list[str] | None = None  # the word being built; None between words
        self.stdin = self.piped = self.drop_next = False
        self.pending: list[tuple[str, bool]] = []  # heredoc delimiters waiting for the end of their line
        self.line_start, self.fed_until = 0, -1  # fed_until: the end of a heredoc body that a shell reads as its script

    def run(self) -> list[Command]:
        index = 0
        while index < len(self.text):
            index = self.step(self.pattern.match(self.text, index))
        self.end_segment(len(self.text), False)
        return self.commands

    def step(self, match: re.Match) -> int:
        kind, text = match.lastgroup, match.group()
        if kind == "run":
            pieces = BLANKS.split(text)
            self.add(pieces[0])
            for piece in pieces[1:]:
                self.flush()
                self.add(piece)
        elif kind in ("other", "esc", "dq", "sq", "ansi", "ldq"):
            self.add(self.piece(kind, text))
        elif kind == "ws":
            self.flush()
        elif kind in ("input", "heredoc"):
            self.redirect_input((match.group("delim"), match.group("tabs") == "-") if kind == "heredoc" else None)
        elif kind == "here":
            return self.here_string(match)
        else:  # a separator
            self.end_segment(match.start(), text == "|")
            if text in ("\n", "\r\n", "\r"):
                return self.newline(match.end())
        return match.end()

    def piece(self, kind: str, text: str) -> str:
        """The text a quoted run, an escape or an odd character adds to the word."""
        if kind == "other":
            return text
        if kind == "ansi":
            return ansi_c(text[2:])
        if kind == "ldq":
            kind, text = "dq", text[1:]
        if kind == "esc":
            char = text[1]
            if char in "\r\n":
                return ""  # a line continuation
            return "\\" + char if self.reading == "posix" and char not in POSIX_ALONE else char
        inner = text[1:-1] if len(text) > 1 and text[-1] == text[0] else text[1:]
        if kind == "dq" and self.reading == "posix":
            return POSIX_DOUBLE.sub(r"\1", inner)
        if kind == "dq" and self.reading == "powershell":
            return POWERSHELL_DOUBLE.sub(r"\1", inner)
        return inner

    def add(self, piece: str) -> None:
        if self.parts is None:
            self.parts = []
        self.parts.append(piece)

    def flush(self) -> None:
        if self.parts is None:
            return
        word, self.parts = "".join(self.parts), None
        if self.drop_next:
            self.drop_next = False
            return
        if word[:1] in ("$", "@", "(") or (word[:1] == "{" and not BRACE_GROUP.match(word)):  # {a,b}/x is a brace word
            word = WRAPPING.sub("", word)
        word = strip_tail(word, ")}")
        redirect = REDIRECT.match(word) if word[:1] in ("<", ">") or word[1:2] in ("<", ">") else None
        if redirect:
            self.drop_next = not redirect.group(1) and not redirect.group(2)  # '>' alone: the target is the next word
        elif word:
            self.words.append(word.replace("\\", "/"))

    def redirect_input(self, heredoc: tuple[str, bool] | None) -> None:
        """< file, <<< text, <<X: stdin is not the terminal; the file / text is not a word, a heredoc body waits for the line end."""
        if self.parts is not None and "".join(self.parts).isdigit():
            self.parts = None  # 0< file: the descriptor is not a word
        self.flush()
        self.stdin = True
        if heredoc:
            self.pending.append((heredoc[0].strip("'\"").lstrip("\\"), heredoc[1]))
        else:
            self.drop_next = True

    def end_segment(self, index: int, piped_next: bool) -> None:
        self.flush()
        words = call_stripped(self.words)
        if words:
            self.commands.append(Command(words, self.stdin or self.piped or index <= self.fed_until))
        self.words, self.stdin, self.piped, self.drop_next = [], False, piped_next, False

    def newline(self, index: int) -> int:
        """The end of a line: skip the bodies of its heredocs (or keep them as commands when the line feeds a shell)."""
        line, pending = self.text[self.line_start:index], self.pending
        self.line_start, self.pending = index, []
        if not pending:
            return index
        end = index
        for delim, tabs in pending:
            closing = re.compile("(?m)^" + ("\t*" if tabs else "") + re.escape(delim) + r"[ \t]*\r?$")
            found = closing.search(self.text, end)
            end = found.end() if found else len(self.text)
        if SHELL_FEED.search(line):
            self.fed_until = end  # a script for the shell: its lines are commands, all reading the heredoc
            return index
        self.line_start = end
        return end

    def here_string(self, match: re.Match) -> int:
        """A PowerShell here-string: skip the body up to the line that starts with '@ / "@ (a body fed to a shell is read)."""
        self.flush()
        found = re.compile("(?m)^" + re.escape(match.group("hq")) + "@").search(self.text, match.end())
        body_end, end = (found.start(), found.end()) if found else (len(self.text), len(self.text))
        line_end = self.text.find("\n", end)
        after = self.text[end:line_end if line_end >= 0 else len(self.text)]
        if SHELL_FEED.search(self.text[self.line_start:match.start()] + " " + after):
            body = Scanner(self.text[match.end():body_end], self.reading).run()
            self.commands.extend(command._replace(stdin=True) for command in body)
        self.line_start = body_end
        return end


@functools.lru_cache(maxsize=4096)
def program(word: str) -> str:
    """The program name of a word: no folder, no .exe / .com, lower case; %COMSPEC%, $env:ComSpec, ${env:ComSpec} are cmd."""
    name = EXE_SUFFIX.sub("", word.lower().rsplit("/", 1)[-1])
    return "cmd" if name.strip("${}%") in ("comspec", "env:comspec") else name


def argv_text(words: list[str]) -> str:
    """Words back into one command line; a word with blanks goes in double quotes."""
    return " ".join(f'"{word}"' if BLANKS.search(word) and '"' not in word else word for word in words)


def powershell_parts(args: list[str]) -> tuple[str, list[str], bool]:
    """powershell / pwsh arguments: (mode, the words after the mode flag, -NoExit seen before it).

    mode: command (-Command / -c), file (-File / -f), encoded (-EncodedCommand), positional (a script or a command), '' (none).
    """
    noexit, index = False, 0
    while index < len(args):
        arg = args[index]
        flag = arg.lower().split(":", 1)[0]
        if flag in PS_COMMAND_FLAGS:
            return "command", args[index + 1:], noexit
        if flag in PS_FILE_FLAGS:
            return "file", args[index + 1:], noexit
        if flag in PS_ENCODED_FLAGS:
            return "encoded", args[index + 1:], noexit
        if flag.lstrip("-/") in ("noe", "noex", "noexi", "noexit"):
            noexit = True
        elif flag in PS_VALUE_FLAGS and ":" not in arg:
            index += 1  # -ExecutionPolicy Bypass: the value is not a script
        elif not flag.startswith(("-", "/")):
            return "positional", args[index:], noexit
        index += 1
    return "", [], noexit


def posix_shell_parts(args: list[str]) -> tuple[str, list[str], str]:
    """bash / sh / zsh arguments: (mode, the words from the command or script on, the short flag letters seen).

    mode: command (-c), script (a positional, '-' included), '' (none).
    """
    letters, index = "", 0
    while index < len(args):
        arg = args[index]
        if arg == "--":
            return ("script", args[index + 1:], letters) if index + 1 < len(args) else ("", [], letters)
        if arg in SH_VALUE_FLAGS:
            index += 2
            continue
        if arg.startswith("--"):
            index += 1
            continue
        if arg.startswith(("-", "+")) and len(arg) > 1:
            letters += arg[1:]
            index += 1
            if "c" in arg[1:]:
                return "command", args[index:], letters
            continue
        return "script", args[index:], letters
    return "", [], letters


def wsl_parts(args: list[str]) -> tuple[str, list[str]]:
    """wsl arguments: (mode, the command words); mode: command, manage (--list, --status, ...) or '' (a login shell)."""
    index = 0
    while index < len(args):
        arg = args[index].lower()
        if arg in ("-e", "--exec", "--"):
            return ("command", args[index + 1:]) if index + 1 < len(args) else ("", [])
        if arg in WSL_VALUE_FLAGS:
            index += 2
            continue
        if arg.startswith("-"):
            return "manage", []
        return "command", args[index:]
    return "", []


def inner_command(words: list[str]) -> str | None:
    """The command line a shell wrapper runs: cmd /c|/k X, powershell -Command X (or a positional), bash -c X, wsl X."""
    name, args = program(words[0]), words[1:]
    if name == "cmd":
        for index, arg in enumerate(args):
            flag = re.sub(r"^//", "/", arg)  # Git Bash spelling: cmd //c
            if flag[:2].lower() in ("/c", "/k"):
                return " ".join(([flag[2:]] if flag[2:] else []) + args[index + 1:])
        return None
    if name in ("powershell", "pwsh"):
        mode, rest, _ = powershell_parts(args)
        return " ".join(rest) if mode in ("command", "positional") and rest != ["-"] else None
    if name in ("bash", "sh", "zsh"):
        mode, rest, _ = posix_shell_parts(args)
        return rest[0] if mode == "command" and rest else None
    if name == "wsl":
        mode, rest = wsl_parts(args)
        return " ".join(rest) if mode == "command" else None
    return None


def skip_start_flags(args: list[str]) -> list[str]:
    index = 0
    while index < len(args) and START_FLAG.match(args[index]):
        index += 2 if re.sub(r"^//", "/", args[index]).lower() in START_VALUE_FLAGS else 1
    return args[index:]


def start_process_parts(args: list[str]) -> tuple[list[str], bool, bool]:
    """Start-Process [-FilePath] X [[-ArgumentList] a,b] ...: (X and its arguments, -NoNewWindow given, -RedirectStandardInput)."""
    named, positional, attached, stdin, index = {}, [], False, False, 0
    while index < len(args):
        arg, index = args[index], index + 1
        if len(arg) < 2 or arg[0] != "-":
            positional.append(arg)
            continue
        flag, colon, value = arg[1:].partition(":")
        body = flag.lower()
        if body == "nnw" or (len(body) >= 3 and "nonewwindow".startswith(body)):
            attached = True
        elif body in ("lup", "une") or any(len(body) >= 2 and switch.startswith(body) for switch in SP_SWITCHES):
            continue
        else:  # a value flag (an unknown one too: its value is then not taken for the program)
            if not colon and index < len(args):
                value, index = args[index], index + 1
            stdin = stdin or (len(body) > 16 and "redirectstandardinput".startswith(body))
            key = "file" if "filepath".startswith(body) else "args" if body == "args" or "argumentlist".startswith(body) else ""
            if key:
                named[key] = value
    file = named.get("file") or (positional.pop(0) if positional else "")
    rest = (named.get("args") or " ".join(positional)).replace(",", " ").split()
    return ([file] + rest if file else []), attached, stdin


def start_wrapped(args: list[str]) -> list[Wrapped]:
    """cmd start ["title"] [/b] [/wait] [/min] ... X, or PowerShell start (= Start-Process). Only /b (or -NoNewWindow) keeps the
    console: without it X opens in a new window - its stdin is that window's keyboard, write_stdin of the agent does not reach
    it (the owner sees the window on screen). So a detached X is still read by the folder rules, but is not interactive."""
    first = skip_start_flags(args)
    second = skip_start_flags(first[1:]) if first else []  # the first word may be a window title (its quotes are gone)
    ps_words, no_new_window, stdin = start_process_parts(args)
    ps_words = [] if ps_words and START_FLAG.match(ps_words[0]) else ps_words  # /b is a flag of cmd start, not a program
    attached = no_new_window or any(re.sub(r"^//", "/", arg).lower() == "/b" for arg in args)
    texts = [argv_text(words) for words in (first, second, ps_words) if words] or (["cmd"] if attached else [])
    return [Wrapped(text, False, not attached, stdin) for text in dict.fromkeys(texts)]


def env_text(args: list[str]) -> str:
    """env [-i] [-u NAME] [-C DIR] [-S 'X ...'] [NAME=value ...] X ...: the command env runs ('' - it prints the environment)."""
    index = 0
    while index < len(args):
        arg = args[index]
        if arg in ("-S", "--split-string"):
            return " ".join(args[index + 1:])
        if arg.startswith(("-S", "--split-string=")):
            return " ".join([arg.split("=", 1)[1] if arg.startswith("--") else arg[2:]] + args[index + 1:])
        index += 2 if arg in ("-u", "--unset", "-C", "--chdir") else 1
        if not (arg.startswith("-") or ENV_ASSIGN.match(arg)):
            return argv_text(args[index - 1:])
    return ""


def wrapped(words: list[str]) -> list[Wrapped]:
    """The command lines a simple command runs inside it (shell wrappers and launchers)."""
    name, args = program(words[0]), words[1:]
    if name == "start":
        return start_wrapped(args)
    if name == "start-process":
        inner, attached, stdin = start_process_parts(args)
        return [Wrapped(argv_text(inner), False, not attached, stdin)] if inner else []
    if name == "conhost":  # with no program it opens %COMSPEC%; checked with and without --headless (quiz 19.12)
        index = 0
        while index < len(args) and args[index].startswith("-"):
            index += 2 if args[index].lower() in CONHOST_VALUE_FLAGS else 1
        return [Wrapped(argv_text(args[index:]) or "cmd", False)]
    if name == "env":
        text = env_text(args)
        return [Wrapped(text, True)] if text else []
    inner = inner_command(words)
    return [Wrapped(inner, name in INHERITING)] if inner else []


class ParseState:
    """The budget of one command line (fail-closed past it) and the wrapped command lines already read."""

    def __init__(self) -> None:
        self.budget = PARSE_BUDGET
        self.seen: dict[tuple[str, str | None], list[list[Command]]] = {}


def parse_all(text: str, depth: int, state: ParseState, shell: str | None = None) -> list[list[Command]]:
    """Every reading of a line, each with the commands its wrappers run (right after the wrapper). shell - the one reading of
    the top line when its shell is known (owner quiz 5, 19.12: Bash - posix, PowerShell - powershell); a wrapped line is read
    every way, at any depth."""
    if depth > 8:
        raise ValueError("wrappers nested deeper than 8")  # fail-closed: the caller denies a check that raised
    if shell is not None and shell not in READINGS:
        raise ValueError(f"unknown shell reading {shell!r}")
    key = (text, shell)
    if key in state.seen:
        return state.seen[key]
    parses = []
    names = [shell] if shell else ["plain"] + [name for name, marks in READING_MARKS.items()
                                               if any(mark in text for mark in marks)]
    for name in names:
        state.budget -= len(text)
        if state.budget < 0:
            raise ValueError("the command line is too long to read")
        parses.append(with_wrapped(Scanner(text, name).run(), depth, state))
    state.seen[key] = parses
    return parses


def with_wrapped(commands: list[Command], depth: int, state: ParseState) -> list[Command]:
    found = []
    for command in commands:
        found.append(command)
        for inner in wrapped(command.words):
            stdin = inner.stdin or (inner.inherit and command.stdin)
            detached = inner.detached or command.detached
            for parse in parse_all(inner.text, depth + 1, state):
                found.extend(each._replace(stdin=each.stdin or stdin, detached=each.detached or detached) for each in parse)
    return found


@functools.lru_cache(maxsize=8)
def command_parses(text: str, shell: str | None = None) -> tuple[tuple[Command, ...], ...]:
    """The readings of a shell line (READINGS; shell - only that one for the top line) with the commands its wrappers run; a
    rule denies if any reading trips it. The cache key holds shell: the same text read by another set of readings differs."""
    return tuple(tuple(parse) for parse in parse_all(text, 0, ParseState(), shell))


def parsed_commands(text: str, shell: str | None = None) -> list[Command]:
    return [command for parse in command_parses(text, shell) for command in parse]


def simple_commands(text: str, shell: str | None = None) -> list[list[str]]:
    """The words of every simple command of every reading (wrapped ones included)."""
    return [command.words for command in parsed_commands(text, shell)]


# --- content search over the server folders, wildcards inside the config folder ---

def git_subcommand(words) -> int:
    """The index of the git subcommand word (git -C x grep: 3); -1 - not git or no subcommand."""
    if not words or program(words[0]) != "git":
        return -1
    index = 1
    while index < len(words) and words[index].startswith("-"):
        index += 2 if words[index] in ("-C", "-c", "--git-dir", "--work-tree", "--namespace") else 1
    return index if index < len(words) else -1


def search_args(words: list[str]) -> tuple[str, list[str]] | None:
    """(program, arguments) when the simple command is a content search; git grep is named git-grep."""
    name = program(words[0])
    if name in SEARCH_PROGRAMS:
        return name, list(words[1:])
    index = git_subcommand(words)
    if index > 0 and words[index].lower() == "grep":
        return "git-grep", list(words[index + 1:])
    return None


def search_flag(name: str, word: str) -> bool:
    if name == "findstr":  # /s /i /c:text /d:dirs; an absolute /d/x/y path is not a flag
        return bool(re.match(r"^[/-](?:[a-z?]:|[a-z?]+$)", word, re.I))
    return word.startswith("-") and len(word) > 1


def pattern_flag(name: str, word: str) -> int:
    """0 - not a pattern flag; 1 - the pattern is attached (-epass, --regexp=x, /c:x); 2 - the pattern is the next word."""
    low = word.lower()
    if name in ("select-string", "sls"):
        return 2 if len(low) >= 4 and "-pattern".startswith(low) else 0
    if name == "findstr":
        return 1 if low.startswith(("/c:", "/g:", "-c:", "-g:")) else 0
    if word.startswith("--"):
        key, equals, _ = word.partition("=")
        return (1 if equals else 2) if key in ("--regexp", "--file", "--match") else 0
    if word.startswith("-") and name in ("rg", "grep", "egrep", "fgrep", "git-grep"):
        for index, char in enumerate(word[1:], 1):
            if char in "ef":  # -e pattern, -f pattern file (case-sensitive: -E / -F are other flags)
                return 1 if index < len(word) - 1 else 2
    return 0


def search_words(name: str, args: list[str], values: bool = True) -> tuple[list[str], list[str]]:
    """(paths, patterns) of a content search: every non-flag word is a path but the pattern (the first one when no pattern flag
    is given); the value of -Path / -g is a path too (fail-closed) - unless values is False (search roots: -d recurse is none)."""
    insensitive = name in ("select-string", "sls", "findstr")
    flags = {"-path", "-literalpath", "-lp", "-pspath"} if insensitive else SEARCH_VALUE_FLAGS.get(
        "grep" if name in ("egrep", "fgrep", "git-grep", "rgrep") else name, set())
    pattern_seen = any(pattern_flag(name, word) for word in args)
    paths, patterns, index, ended = [], [], 0, False
    while index < len(args):
        word = args[index]
        index += 1
        if not ended and word == "--":
            ended = True
        elif not ended and search_flag(name, word):
            if pattern_flag(name, word) == 2:
                patterns.extend(args[index:index + 1])
                index += 1
            elif (word.lower() if insensitive else word) in flags and index < len(args):
                paths.extend(args[index:index + 1] if values else [])
                index += 1
            elif name == "findstr" and word.lower().startswith(("/d:", "-d:")):
                paths.extend(word[3:].split(";"))
        elif not pattern_seen:
            pattern_seen = True
            patterns.append(word)
        else:
            paths.append(word)
    return paths, patterns


def search_paths(name: str, args: list[str], values: bool = True) -> list[str]:
    return search_words(name, args, values)[0]


def expand_braces(text: str) -> list[str] | None:
    """Bash brace expansion of one word: {a,b} gives one word per item (nested groups too); a group without a comma that holds
    .. ({1..3}, {a..z}) is not expanded but becomes the mask * (fail-closed); ${x} and an unclosed { stay. None - over the limit."""
    start = 0
    while True:
        start = text.find("{", start)
        if start < 0:
            return [text]
        depth, commas, end = 0, [], -1
        for index in range(start, len(text)):
            char = text[index]
            if char == "{":
                depth += 1
            elif char == "}":
                depth -= 1
                if not depth:
                    end = index
                    break
            elif char == "," and depth == 1:
                commas.append(index)
        if end < 0:
            return [text]
        if start and text[start - 1] == "$":
            start = end + 1
            continue
        if not commas:
            if ".." in text[start + 1:end]:
                text = text[:start] + "*" + text[end + 1:]
            start += 1
            continue
        found = []
        bounds = [start] + commas + [end]
        for left, right in zip(bounds, bounds[1:]):
            more = expand_braces(text[:start] + text[left + 1:right] + text[end + 1:])
            if more is None or len(found) + len(more) > BRACE_LIMIT:
                return None
            found.extend(more)
        return found


@functools.lru_cache(maxsize=4096)
def brace_variants(word: str) -> tuple[str, ...] | None:
    """The words a word stands for after bash brace expansion (itself when it has no group); None - more than BRACE_LIMIT
    variants or groups: the caller judges the word unsafe (review 4, finding 3)."""
    if "{" not in word:
        return (word,)
    if word.count("{") > BRACE_LIMIT:
        return None
    found = expand_braces(word)
    return None if found is None else tuple(dict.fromkeys(found))


@functools.lru_cache(maxsize=4096)
def protected_dir(word: str) -> bool:
    """protected_one for every brace variant of the word (server/{login,game}/config); too many variants - protected."""
    variants = brace_variants(word)
    return variants is None or any(protected_one(variant) for variant in variants)


def protected_one(word: str) -> bool:
    """server, server/login|game, server/login|game/config - or a mask under server that can match one of them (server/*)."""
    if not word:
        return False
    path = posixpath.normpath(word.lower())
    if SERVER_CONFIG_DIR.search(path):
        return True
    below = re.search(r"(?:^|/)server((?:/[^/]*){0,2})$", path)
    if not (below and WILDCARD.search(path)):
        return False
    targets = (("login", "game"), ("config",))
    return all(any(fnmatch.fnmatchcase(target, part) for target in targets[level])
               for level, part in enumerate(below.group(1).split("/")[1:]))


def distinct(parses: tuple[tuple[Command, ...], ...]) -> list[list[str]]:
    """The words of every command once (the readings and repeated segments mostly give the same commands)."""
    return [list(words) for words in dict.fromkeys(tuple(command.words) for parse in parses for command in parse)]


@functools.lru_cache(maxsize=4096)
def nested(words: tuple[str, ...]) -> tuple[tuple[int, tuple[str, ...]], ...]:
    """The commands of one simple command as (start index, words): the command itself, then a nested command at every word
    that names a program of NESTED_PROGRAMS once its wrappers are off ({ ( $( ` in front; ) } ; ` behind) - timeout 5 cat *,
    xargs cat, find -exec cat {} +, % { gc $_ }, foreach (...) { gc $f }, echo $(grep ...). The words of a nested command lose
    their closing wrappers too. The git subcommand (git diff, git log) is no program of its own (review 4, finding 1)."""
    found, skip = [(0, words)], git_subcommand(words)
    for index, word in enumerate(words):
        head = NESTED_LEAD.sub("", strip_tail(word, NESTED_TAIL))
        if not head or index == skip or (index == 0 and head == word) or program(head) not in NESTED_PROGRAMS:
            continue
        rest = (strip_tail(each, NESTED_TAIL) for each in words[index + 1:])
        found.append((index, (head,) + tuple(each for each in rest if each)))
    return tuple(found)


def subcommands(parses: tuple[tuple[Command, ...], ...]) -> list[list[str]]:
    """The words of every command and every nested command of a line once."""
    return [list(sub) for sub in dict.fromkeys(sub for words in distinct(parses) for _, sub in nested(tuple(words)))]


def searches_server(parses: tuple[tuple[Command, ...], ...]) -> bool:
    for words in subcommands(parses):
        found = search_args(words)
        if found and any(protected_dir(path) for path in search_paths(*found)):
            return True
    return False


def walk_wildcard(command: str) -> bool:
    for match in CONFIG_WALK.finditer(command):
        part, config, rest = match.group(1), match.group(2), match.group(3) or ""
        if not (fnmatch.fnmatchcase("login", part) or fnmatch.fnmatchcase("game", part)):
            continue
        if fnmatch.fnmatchcase("config", config) and WILDCARD.search(part + config + rest):
            return True
    return False


def config_wildcard(command: str) -> bool:
    """A path inside server/(login|game)/config with a wildcard (any program): the mask can take in Database.ini. A token with
    braces is checked in every brace variant (server/game/{config,log}/*); too many variants - unsafe."""
    if walk_wildcard(command):
        return True
    for token in re.split(r"[\s\"'|;&<>()]+", command) if "{" in command else []:
        if "{" in token and "server" in token:
            variants = brace_variants(token)
            if variants is None or any(walk_wildcard(variant) for variant in variants):
                return True
    return False


# --- the config folder with a reading program; a recursive search that does not read .gitignore (owner quiz 19.12) ---

def config_folder_word(word: str) -> bool:
    """A word that holds the path of the config folder itself (server/login|game/config, a mask allowed; -Path:x, $d=x too),
    in any of its brace variants (server/{login,game}/config); too many variants - it does."""
    low = word.lower()
    if "server" not in low:
        return False
    variants = brace_variants(low)
    if variants is None:
        return True
    for variant in variants:
        for piece in re.split(r"[=:,;'\"(){}`]", variant) if "server/" in variant else []:
            found = CONFIG_FOLDER.search(posixpath.normpath(piece)) if piece else None
            if found and any(fnmatch.fnmatchcase(target, found[1]) for target in ("login", "game")) \
                    and fnmatch.fnmatchcase("config", found[2]):
                return True
    return False


def path_words(words: list[str]) -> list[str]:
    """The words of a command that may name a path: the patterns of its first content search - the command itself or a nested
    one - are not paths (rg -n "server/game/config" docs, timeout 5 rg -n "server/game/config" docs)."""
    for start, sub in nested(tuple(words)):
        found = search_args(list(sub))
        if not found:
            continue
        remaining = list(sub)
        for pattern in search_words(*found)[1]:
            if pattern in remaining[1:]:
                del remaining[remaining.index(pattern, 1)]
        return list(words[:start]) + remaining
    return list(words)


def reads_content(words: list[str]) -> bool:
    return program(words[0]) in READ_PROGRAMS or search_args(words) is not None \
        or any(READ_ALL.search(word.lower()) for word in words)


def enters_server(words: list[str]) -> bool:
    """cd / pushd / Set-Location into server, server/login|game or their config folder."""
    return program(words[0]) in CD_PROGRAMS and any(
        protected_dir(piece) for word in words[1:] for piece in (word, word.split(":", 1)[-1]))


def config_folder_read(parses: tuple[tuple[Command, ...], ...]) -> bool:
    """A reading or search program anywhere in a line (a nested one too) that names the config folder, or after a cd into
    server/."""
    commands, subs = distinct(parses), subcommands(parses)
    if any(config_folder_word(word) for words in commands for word in path_words(words)):
        return any(reads_content(words) for words in subs)
    if not any(enters_server(words) for words in subs):
        return False
    for parse in parses:  # the order matters only for cd: a reading program after it
        entered = False
        for command in parse:
            for _, sub in nested(tuple(command.words)):
                if entered and reads_content(list(sub)):
                    return True
                entered = entered or enters_server(list(sub))
    return False


def parent_paths(parses: tuple[tuple[Command, ...], ...], cwd: str) -> tuple[tuple[tuple[Command, ...], ...], str]:
    """A working folder inside server/ (any depth): every relative path with .. (cat ../config/x, cd ..\\config) is added to its
    command read from that folder, so the folder rules see where it leads (review 4, finding 2). Returns the parses with the
    added words and their text (for config_wildcard); a folder outside server/ or unknown changes nothing."""
    here = canonical(cwd) if cwd else None
    if not here or not SERVER_INSIDE.search(here):
        return parses, ""
    added, found = [], []
    for parse in parses:
        commands = []
        for command in parse:
            extra = []
            for word in command.words:
                for piece in re.split(r"[=,;'\"()`]", word.lower()) if ".." in word else []:
                    piece = piece.split(":", 1)[1] if piece.startswith("-") and ":" in piece else piece
                    if UP_PATH.search(piece) and canonical(piece) is None:
                        extra.append(posixpath.normpath(here.rstrip("/") + "/" + piece))
            added.extend(extra)
            commands.append(command._replace(words=command.words + extra) if extra else command)
        found.append(tuple(commands))
    return tuple(found), " ".join(added)


def grep_recursive(args: list[str]) -> bool:
    """grep -r / -R / --recursive / -d recurse (a short cluster: -rn, -Rli)."""
    for index, arg in enumerate(args):
        if arg == "--":
            return False
        if arg in ("--recursive", "--dereference-recursive") or (arg.startswith("-") and arg.endswith("recurse")):
            return True
        if arg in ("-d", "--directories") and args[index + 1:index + 2] == ["recurse"]:
            return True
        if arg.startswith("-") and not arg.startswith("--"):
            for char in arg[1:]:
                if char in "rR":
                    return True
                if char in "efmABCdD":
                    break  # the rest of the cluster is a value
    return False


def rg_unrestricted(args: list[str]) -> bool:
    """rg -u / -uu / -uuu / --unrestricted / --no-ignore*: it no longer skips the ignored server/."""
    for arg in args:
        if arg == "--":
            return False
        if arg == "--unrestricted" or arg.startswith("--no-ignore"):
            return True
        if arg.startswith("-") and not arg.startswith("--"):
            for char in arg[1:]:
                if char == "u":
                    return True
                if char in "tTgmABCjMEef":
                    break
    return False


def findstr_roots(args: list[str]) -> list[str] | None:
    """findstr /s: the folders it walks (/d:dirs, else the folders of the file masks; a bare mask - the working folder)."""
    if not any(re.match(r"^[/-][a-z]+$", arg, re.I) and "s" in arg[1:].lower() for arg in args):
        return None
    dirs = [part for arg in args if arg.lower().startswith(("/d:", "-d:")) for part in arg[3:].split(";")]
    masks = [path for path in search_paths("findstr", args) if path not in dirs]
    return dirs or [posixpath.dirname(mask) for mask in masks] or [""]


def lister_recursive(args: list[str]) -> bool:
    """gci -r / -Recurse / -Depth, dir /s, ls -R."""
    for arg in args:
        flag = arg.lower().split(":", 1)[0]
        if flag in ("/s", "//s") or (len(flag) >= 2 and "-recurse".startswith(flag)) \
                or (len(flag) >= 3 and "-depth".startswith(flag)) or re.match(r"^-[a-zA-Z]*R", arg):
            return True
    return False


def lister_roots(args: list[str]) -> list[str]:
    """The folders gci / ls / dir walk: positional words and -Path / -LiteralPath (a, b - each); none - the working folder."""
    roots, index = [], 0
    while index < len(args):
        arg, index = args[index], index + 1
        if DIR_SWITCH.match(arg):
            continue
        if len(arg) < 2 or arg[0] != "-":
            roots.extend(arg.split(","))
            continue
        flag, colon, value = arg[1:].partition(":")
        names = [name for name in LISTER_VALUES + LISTER_PATHS if name.startswith(flag.lower())]
        if not names or flag.lower().startswith("r"):
            continue  # a switch: -Recurse, -Force, -Name, -File ...
        if not colon and index < len(args):
            value, index = args[index], index + 1
        if any(name in LISTER_PATHS for name in names):
            roots.extend(value.split(","))
    return roots


def git_grep_roots(words: list[str]) -> list[str] | None:
    """git [-C dir] grep --no-index without --exclude-standard, or with --no-exclude-standard: it walks the ignored files too.
    The roots - its pathspecs (none - the working folder) under -C dir; a -C value it cannot read - UNKNOWN_ROOT (fail-closed)."""
    found = search_args(words)
    if not found or found[0] != "git-grep":
        return None
    flags = found[1][:found[1].index("--")] if "--" in found[1] else found[1]
    if "--no-exclude-standard" not in flags and ("--no-index" not in flags or "--exclude-standard" in flags):
        return None
    base, index = "", 1
    while index < len(words) and words[index].startswith("-"):
        if words[index] == "-C":
            value = words[index + 1] if index + 1 < len(words) else ""
            if not value or re.search(r"[$%(*?\[]", value):
                return [UNKNOWN_ROOT]
            base = value if not base or canonical(value) is not None else base.rstrip("/") + "/" + value
        index += 2 if words[index] in ("-C", "-c", "--git-dir", "--work-tree", "--namespace") else 1
    roots = search_paths("git-grep", found[1], False) or [""]
    return [root if not base or canonical(root) is not None else base.rstrip("/") + "/" + root for root in roots]


def recursive_roots(words: list[str], partner: bool) -> list[str] | None:
    """The roots of a recursive content search that does not read .gitignore; None - the command is not one."""
    name, args = program(words[0]), words[1:]
    roots = None
    if name == "git":
        roots = git_grep_roots(words)
    elif name in ("grep", "egrep", "fgrep") and grep_recursive(args) or name == "rgrep":
        roots = search_paths("grep" if name == "rgrep" else name, args, False)
    elif name == "rg" and rg_unrestricted(args):
        roots = search_paths("rg", args, False)
    elif name == "findstr":
        roots = findstr_roots(args)
    elif name in LISTERS and partner and lister_recursive(args):
        roots = lister_roots(args)
    return None if roots is None else roots or [""]


def unsafe_root(root: str, cwd: str) -> bool:
    """A search root that holds the project root or the server folders (in any brace variant; too many - unsafe). cwd ''
    (unknown): ., .., '' and ../x count as unsafe."""
    if root == UNKNOWN_ROOT:
        return True
    variants = brace_variants(root)
    return variants is None or any(unsafe_one(variant, cwd) for variant in variants)


def unsafe_one(root: str, cwd: str) -> bool:
    path = norm(root)
    path = "" if path in CWD_WORDS else path  # $PWD, $(pwd), %CD%, (Get-Location): the working folder itself
    parts = path.split("/")
    cut = next((index for index, part in enumerate(parts) if WILDCARD.search(part)), len(parts))
    base = "/".join(parts[:cut]) or ("/" if path.startswith("/") else "")
    if protected_dir(path) or protected_dir(base):
        return True
    full = canonical(base)
    if full is None:
        here = canonical(cwd) if cwd else None
        if here is None:
            relative = posixpath.normpath(base or ".")
            return relative in (".", "..") or relative.startswith("../")
        full = canonical(here.rstrip("/") + "/" + base)
    return full == PROJECT_ROOT or PROJECT_ROOT.startswith(full.rstrip("/") + "/") or protected_dir(full)


def lister_partner(commands: list[list[str]]) -> bool:
    """A reader for gci -r: a word of LISTER_PARTNERS anywhere in any command (% { gc $_ } too), or [IO.File]::ReadAll*."""
    return any(program(PARTNER_WRAP.sub("", word)) in LISTER_PARTNERS or READ_ALL.search(word.lower())
               for words in commands for word in words)


def unignored_search(parses: tuple[tuple[Command, ...], ...], cwd: str) -> bool:
    commands = subcommands(parses)  # nested ones too: sls Port (gci -r -File), timeout 20 grep -rn x .
    partner = lister_partner(commands)
    here = "" if any(program(words[0]) in CD_PROGRAMS for words in commands) else cwd  # after a cd the folder is unknown
    for words in commands:
        roots = recursive_roots(words, partner)
        if roots and any(unsafe_root(root, here) for root in roots):
            return True
    return False


def hidden_powershell(parses: tuple[tuple[Command, ...], ...]) -> bool:
    """powershell / pwsh -EncodedCommand in any of its spellings (-e, -ec, -enc ...): the guard cannot read the command."""
    return any(program(words[0]) in ("powershell", "pwsh") and powershell_parts(words[1:])[0] == "encoded"
               for words in distinct(parses))


def server_cwd(cwd: str) -> bool:
    """The working folder is server, server/login|game, their config or a folder inside that config (by name, any root)."""
    return bool(cwd) and bool(SERVER_CWD.search((canonical(cwd) or posixpath.normpath(norm(cwd))).rstrip("/")))


def check_command(tool_input: dict, cwd: str = "", shell: str | None = None) -> None:
    """A shell command; cwd - the working folder of the call from the hook event ('' - unknown, judged fail-closed); shell - the
    reading of the top line (READINGS) when the shell of the call is known, None - every reading (Codex: its shell is unseen)."""
    raw = str(tool_input.get("command") or "")
    command = norm(raw)
    if SECRET_IN_COMMAND.search(command):
        answer("deny", SECRET_REASON)
    if CLOUD_KEY_PATH.search(command) or (CLOUD_KEY_BASE.search(command) and CLOUD_KEY_NAME.search(command)):
        answer("deny", CLOUD_KEY_REASON)
    if config_wildcard(command):
        answer("deny", CONFIG_WILDCARD_REASON)
    parses, upward = parent_paths(command_parses(raw, shell), cwd)  # ../config from a folder inside server/ (review 4)
    if config_wildcard(upward):
        answer("deny", CONFIG_WILDCARD_REASON)
    if searches_server(parses):
        answer("deny", SERVER_SEARCH_REASON)
    if config_folder_read(parses):
        answer("deny", CONFIG_READ_REASON)
    if server_cwd(cwd) and any(reads_content(words) for words in subcommands(parses)):  # a cd in the line does not lift it
        answer("deny", SERVER_CWD_REASON)
    if unignored_search(parses, cwd):
        answer("deny", UNIGNORED_REASON)
    if OWNER_ONLY.search(command):
        answer("deny", "Owner-only step (database, hosts, admin rights, server or model start): give the command to the owner, do not run it.")
    if FORCE_DELETE_BRANCH.search(raw.replace("\\", "/")):
        answer("ask", "Dangerous: git branch -D. One yes = one call.")
    if hidden_powershell(parses):
        answer("ask", f"Dangerous or outward-facing: {HIDDEN_LABEL}. One yes = one call.")
    for pattern, label in DANGEROUS:
        if pattern.search(command):
            answer("ask", f"Dangerous or outward-facing: {label}. One yes = one call.")


def main() -> None:
    try:
        event = json.loads(sys.stdin.buffer.read().decode("utf-8-sig"))  # a leading BOM is tolerated
        tool = str(event["tool_name"])
        tool_input = event.get("tool_input") or {}
        if not isinstance(tool_input, dict):
            raise ValueError("tool_input is not an object")
    except Exception as error:  # fail-closed: an unreadable event is not an allowed one
        answer("deny", f"guard.py could not read the hook input ({type(error).__name__}); run .claude/hooks/test_guard.py.")
    try:  # fail-closed: a check that crashed is not an allowed call (any exit but 2 lets the call through)
        if tool in ("Read", "Edit", "Write", "NotebookEdit"):
            check_path_tool(tool, tool_input)
        elif tool in ("Grep", "Glob"):
            check_search_tool(tool, tool_input)
        elif tool in ("Bash", "PowerShell"):
            # the session folder of the call (a common hook field); the reading of its own shell: Git Bash, Windows PowerShell
            check_command(tool_input, str(event.get("cwd") or ""), "posix" if tool == "Bash" else "powershell")
    except Exception as error:
        answer("deny", f"guard.py failed inside its check ({type(error).__name__}); run .claude/hooks/test_guard.py.")


if __name__ == "__main__":
    main()
