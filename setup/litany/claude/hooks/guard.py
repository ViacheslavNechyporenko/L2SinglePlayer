"""PreToolUse guard of the litany layer (docs/litany/ADR-0001-litany-triage.md).

Reads the hook JSON from stdin as UTF-8 bytes (never as locale text) and answers:
  deny - secret files, direct edits of the Mobius tree, owner-only scripts;
  ask  - dangerous or outward-facing shell commands (one "yes" = one call);
  (no output) - everything else.
Fail-closed on unreadable input and on a check that crashes (quiz 10.12); a guard that cannot start at all (no Python, a broken
path) is blocked by "onFailure": "block" in .claude/settings.json (Claude Code v2.1.295+). The self-test is .claude/hooks/test_guard.py.
"""
import json
import re
import sys

# cloud_key.bin / cloud_key.url - the key of the companion's cloud model (src/aibots/AiCloudKey.java, ADR-0037; quiz 10.12)
SECRET_NAMES = r"database\.ini|hexid\.txt|agent\.ini|cloud_key\.(?:bin|url)"
SECRET_PATH = re.compile(rf"(?:^|/)(?:{SECRET_NAMES})$|(?:^|/)\.env(?:\.[^/]*)?$|\.cnf$")
SECRET_IN_COMMAND = re.compile(rf"{SECRET_NAMES}|\.cnf\b|(?:^|[\s/\"'=])\.env\b")
SERVER_CONFIG_DIR = re.compile(r"(?:^|/)server(?:/(?:login|game)(?:/config)?)?/?$")
CLOUD_KEY_DIR = re.compile(r"(?:^|/)appdata/local/l2singleplayer(?:/|$)")
MOBIUS_TREE = re.compile(r"(?:^|/)l2j_mobius/")
OWNER_ONLY = re.compile(r"setup/(?:02a?|03b?|05)_\w+\.(?:bat|ps1)|start_server\.bat")

SEG = r"[^|;&\n]*"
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
    (r"-encodedcommand\b|-enc\s|\binvoke-expression\b|\biex\b|\beval\s", "command hidden from the guard (eval / encoded)"),
]
DANGEROUS = [(re.compile(p), label) for p, label in DANGEROUS]
FORCE_DELETE_BRANCH = re.compile(rf"\bgit\b{SEG}\bbranch\b{SEG}\s-D\b")  # case-sensitive: -d is safe


def norm(text: str) -> str:
    return text.replace("\\", "/").lower()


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
        answer("deny", "Content search over server config would print Database.ini (CLAUDE.md 4a.1). Search a narrower path.")
    if CLOUD_KEY_DIR.search(path):
        answer("deny", "The folder of the cloud model key (cloud_key.bin / cloud_key.url, AiCloudKey) is never searched or listed.")


def check_command(tool_input: dict) -> None:
    raw = str(tool_input.get("command") or "")
    command = norm(raw)
    if SECRET_IN_COMMAND.search(command):
        answer("deny", "The command names a secret file (Database.ini / hexid.txt / agent.ini / cloud_key.bin / cloud_key.url / .env / *.cnf) - CLAUDE.md 4a.1.")
    if OWNER_ONLY.search(command):
        answer("deny", "Owner-only step (database, hosts, admin rights, server start): give the command to the owner, do not run it.")
    if FORCE_DELETE_BRANCH.search(raw.replace("\\", "/")):
        answer("ask", "Dangerous: git branch -D. One yes = one call.")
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
            check_command(tool_input)
    except Exception as error:
        answer("deny", f"guard.py failed inside its check ({type(error).__name__}); run .claude/hooks/test_guard.py.")


if __name__ == "__main__":
    main()
