"""Self-test of guard.py: runs it as a subprocess with UTF-8 JSON on stdin, like the client does.

Every "deny" / "ask" case MUST be stopped - a gate never seen failing is not a gate.
Usage: python .claude/hooks/test_guard.py   (exit 0 = all cases as expected; prints the number checked)
"""
import json
import subprocess
import sys
from pathlib import Path

GUARD = Path(__file__).with_name("guard.py")


def shell(tool: str, command: str) -> dict:
    return {"tool_name": tool, "tool_input": {"command": command}}


def path_tool(tool: str, file_path: str) -> dict:
    return {"tool_name": tool, "tool_input": {"file_path": file_path}}


CASES = [
    # --- deny: secrets
    ("deny", path_tool("Read", r"D:\L2Offline\server\game\config\Database.ini")),
    ("deny", path_tool("Read", r"D:\L2Offline\server\login\config\DATABASE.INI")),
    ("deny", path_tool("Read", "D:\\Проекты\\Линейка\\server\\game\\config\\Database.ini")),
    ("deny", path_tool("Read", "D:/L2Offline/server/game/data/aibots/agent.ini")),
    ("deny", path_tool("Edit", "D:/L2Offline/server/game/config/hexid.txt")),
    ("deny", path_tool("Read", "D:/L2Offline/.env")),
    ("deny", shell("PowerShell", r"Get-Content server\login\config\Database.ini")),
    ("deny", shell("Bash", "cat server/game/config/Database.ini | head")),
    ("deny", {"tool_name": "Grep", "tool_input": {"pattern": "Password", "path": r"D:\L2Offline\server\game\config"}}),
    ("deny", {"tool_name": "Grep", "tool_input": {"pattern": "Password", "path": "D:/L2Offline/server"}}),
    # --- deny: the key of the companion's cloud model (AiCloudKey, quiz 10.12)
    # (profile folders below are neutral on purpose: the clone payload refuses a users-folder path, the rule does not depend on it)
    ("deny", path_tool("Read", r"D:\Профили\Имя Фамилия\AppData\Local\L2SinglePlayer\cloud_key.bin")),
    ("deny", path_tool("Read", "D:/home/u/AppData/Local/L2SinglePlayer/CLOUD_KEY.URL")),
    ("deny", shell("PowerShell", r"Get-Content $env:LOCALAPPDATA\L2SinglePlayer\cloud_key.url")),
    ("deny", shell("Bash", "xxd /d/home/u/AppData/Local/L2SinglePlayer/cloud_key.bin")),
    ("deny", {"tool_name": "Grep", "tool_input": {"pattern": "http", "path": r"D:\home\u\AppData\Local\L2SinglePlayer"}}),
    ("deny", {"tool_name": "Glob", "tool_input": {"pattern": "*", "path": "D:/home/u/AppData/Local/L2SinglePlayer/"}}),
    # --- deny: generated Mobius tree, owner-only scripts
    ("deny", path_tool("Edit", r"D:\L2Offline\L2J_Mobius\L2J_Mobius_CT_0_Interlude\java\org\l2jmobius\gameserver\GameServer.java")),
    ("deny", path_tool("Write", "D:/L2Offline/L2J_Mobius/x.java")),
    ("deny", shell("PowerShell", r"& .\setup\02_database.bat")),
    ("deny", shell("PowerShell", r"powershell -File D:\L2Offline\setup\05_admin.ps1")),
    ("deny", shell("Bash", "cmd //c setup/03_client.bat")),
    ("deny", shell("PowerShell", r".\start_server.bat")),
    # --- deny: unreadable input (fail-closed)
    ("deny", None),
    # --- ask: dangerous or outward-facing
    ("ask", shell("Bash", "rm -rf server")),
    ("ask", shell("Bash", 'sh -c "rm -fr tools/jdk-27"')),
    ("ask", shell("PowerShell", "Remove-Item -Recurse -Force tools")),
    ("ask", shell("PowerShell", "rd /s /q build")),
    ("ask", shell("Bash", "git reset --hard HEAD~1")),
    ("ask", shell("PowerShell", r"git -C D:\L2Offline push origin litany/scaffold")),
    ("ask", shell("Bash", "cd x && git push --force")),
    ("ask", shell("Bash", "git clean -fd")),
    ("ask", shell("Bash", "git checkout -- src/aibots")),
    ("ask", shell("Bash", "git branch -D feature/x")),
    ("ask", shell("Bash", 'mysql -e "DROP DATABASE l2jmobiusinterlude"')),
    ("ask", shell("PowerShell", "taskkill /F /IM java.exe")),
    ("ask", shell("PowerShell", "powershell -EncodedCommand AAAA")),
    ("ask", shell("PowerShell", r"Add-Content C:\Windows\System32\drivers\etc\hosts '127.0.0.1 x'")),
    ("ask", shell("PowerShell", "Stop-Service MariaDB")),
    # --- allow: ordinary work
    ("allow", path_tool("Read", r"D:\L2Offline\CLAUDE.md")),
    ("allow", path_tool("Read", "D:/L2Offline/Надейнные баги/найденные баги.txt")),
    ("allow", path_tool("Edit", r"D:\L2Offline\src\aibots\AiBot.java")),
    ("allow", path_tool("Read", "D:/L2Offline/L2J_Mobius/L2J_Mobius_CT_0_Interlude/java/org/l2jmobius/gameserver/GameServer.java")),
    ("allow", path_tool("Write", "D:/L2Offline/docs/litany/README.md")),
    ("allow", {"tool_name": "Grep", "tool_input": {"pattern": "Database.ini", "path": "D:/L2Offline/docs"}}),
    ("allow", {"tool_name": "Grep", "tool_input": {"pattern": "isBot"}}),
    ("allow", {"tool_name": "Glob", "tool_input": {"pattern": "src/**/*.java"}}),
    ("allow", shell("Bash", "git status --short")),
    ("allow", shell("Bash", "git branch -d merged-branch")),
    ("allow", shell("PowerShell", "git log --oneline -5; git diff --stat")),
    ("allow", shell("PowerShell", "Get-ChildItem -Recurse src | Measure-Object")),
    ("allow", shell("PowerShell", r".\setup\09_build_bots.bat")),
    ("allow", shell("PowerShell", "python .claude/hooks/test_guard.py")),
    ("allow", shell("Bash", "git commit -m 'docs: описание каркаса'")),
    ("allow", {"tool_name": "Agent", "tool_input": {"prompt": "rm -rf is only text here"}}),
    ("allow", path_tool("Read", r"D:\L2Offline\src\aibots\AiCloudKey.java")),
    ("allow", shell("PowerShell", r"powershell -NoProfile -ExecutionPolicy Bypass -File tools\cloud_test\run.ps1")),
    ("allow", {"tool_name": "Glob", "tool_input": {"pattern": "*.log", "path": "D:/home/u/AppData/Local/Temp"}}),
]


BOM_CASE = path_tool("Read", "D:/L2Offline/server/game/config/Database.ini")
CASES.append(("deny", BOM_CASE))  # sent with a UTF-8 BOM: must be denied as a secret, not as unreadable input

# A check that crashes inside (a bug of a future rule) must deny, not exit 1: the client treats any exit but 2 as a non-blocking
# error and lets the call through (quiz 10.12; litany "Fail-safe", gotcha-hook-stdin-locale - fail-closed only with a self-test).
# The guard module is imported in a child process, the named check replaced by one that raises, then main() reads the event.
CRASH_CASES = [
    (path_tool("Read", "D:/L2Offline/CLAUDE.md"), "check_path_tool"),
    ({"tool_name": "Grep", "tool_input": {"pattern": "isBot"}}, "check_search_tool"),
    (shell("Bash", "git status --short"), "check_command"),
]
for crash_event, _crash_check in CRASH_CASES:
    CASES.append(("deny", crash_event))


def crash_check(event) -> str | None:
    for crash_event, name in CRASH_CASES:
        if crash_event is event:
            return name
    return None


def run(event) -> str:
    data = b"\xff\xfenot json" if event is None else json.dumps(event, ensure_ascii=False).encode("utf-8")
    if event is BOM_CASE:
        data = b"\xef\xbb\xbf" + data
    command = [sys.executable, "-I", str(GUARD)]
    broken = crash_check(event)
    if broken:
        # -I ignores PYTHONDONTWRITEBYTECODE: without this flag the import leaves __pycache__ beside guard.py (in a clone build too).
        code = ("import sys; sys.dont_write_bytecode = True; sys.path.insert(0, sys.argv[1]); import guard\n"
                "def broken(*args):\n    raise RuntimeError('a check that crashes (self-test)')\n"
                f"guard.{broken} = broken\nguard.main()\n")
        command = [sys.executable, "-I", "-c", code, str(GUARD.parent)]
    done = subprocess.run(command, input=data, capture_output=True, timeout=20)
    if done.returncode != 0:
        return f"exit {done.returncode}"
    if not done.stdout.strip():
        return "allow"
    return json.loads(done.stdout.decode("utf-8"))["hookSpecificOutput"]["permissionDecision"]


def main() -> None:
    failed = 0
    for expected, event in CASES:
        got = run(event)
        if got != expected:
            failed += 1
            shown = "unreadable input" if event is None else json.dumps(event, ensure_ascii=True)
            print(f"FAIL expected {expected}, got {got}: {shown}")
    counts = {kind: sum(1 for expected, _ in CASES if expected == kind) for kind in ("deny", "ask", "allow")}
    print(f"guard self-test: {len(CASES)} cases checked (deny {counts['deny']}, ask {counts['ask']}, allow {counts['allow']}), failed {failed}")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
