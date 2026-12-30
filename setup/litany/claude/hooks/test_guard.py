"""Self-test of guard.py: runs it as a subprocess with UTF-8 JSON on stdin, like the client does.

Every "deny" / "ask" case MUST be stopped - a gate never seen failing is not a gate.
A project folder with brackets in its name is tried in temporary copies of the guard: the root is the folder the guard lies in.
Usage: python .claude/hooks/test_guard.py   (exit 0 = all cases as expected; prints the number checked)
"""
import json
import re
import subprocess
import sys
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

GUARD = Path(__file__).with_name("guard.py")
ROOT = Path(__file__).resolve().parents[2]  # the project root as the guard sees it (computed: the clone has its own root)
ROOT_WIN, ROOT_FWD = str(ROOT), ROOT.as_posix()
ROOT_BASH = f"/{ROOT_FWD[0].lower()}{ROOT_FWD[2:]}" if ROOT_FWD[1:2] == ":" else ROOT_FWD  # D:/x as Git Bash /d/x


def typed(path: str) -> str:
    """The path as it is typed in a command: quoted when it has a space or a character of the shell (a project folder may have one)."""
    return path if re.fullmatch(r"[\w./\\:-]+", path) else f'"{path}"'


DRIVE = ROOT_WIN[:3] if ROOT_WIN[1:2] == ":" else "/"
CONFIG_CWD = ROOT_WIN + r"\server\game\config"  # a working folder inside the server config (owner quiz 5, 19.12)
DATA_CWD, LOG_CWD = ROOT_WIN + r"\server\game\data", ROOT_WIN + r"\server\game\log"  # neighbours of the config folder (review 4)


def shell(tool: str, command: str, cwd: str | None = None) -> dict:
    event = {"tool_name": tool, "tool_input": {"command": command}}
    if cwd is not None:
        event["cwd"] = cwd  # the session folder of the call: a common field of the hook event
    return event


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
    # --- deny: the shell reaches the secret folders too (owner quiz 18.12): content search over server, server/login|game and
    # their config folder; a wildcard inside server/(login|game)/config for any program; the cloud key folder in any command
    ("deny", shell("PowerShell", r"rg password server\game\config")),
    ("deny", shell("Bash", "rg -uuu x server")),
    ("deny", shell("Bash", "grep -r pass server/login/config/")),
    ("deny", shell("PowerShell", r"findstr /s /i pass server\game\config\*")),
    ("deny", shell("PowerShell", r"Select-String -Path server\game\config\* -Pattern x")),
    ("deny", shell("PowerShell", r"type server\game\config\*.ini")),
    ("deny", shell("PowerShell", r'Get-Content "D:\L2Offline\server\game\config\*"')),
    ("deny", shell("PowerShell", r"gci $env:LOCALAPPDATA\L2SinglePlayer")),
    ("deny", shell("PowerShell", r"dir %LOCALAPPDATA%\L2SinglePlayer")),
    ("deny", shell("PowerShell", r"cmd /c dir %LOCALAPPDATA%\L2SinglePlayer")),
    ("deny", shell("Bash", "ls /d/home/u/AppData/Local/L2SinglePlayer")),
    ("deny", shell("PowerShell", "Get-ChildItem (Join-Path ${env:LOCALAPPDATA} 'L2SinglePlayer')")),
    ("deny", shell("PowerShell", "[Environment]::GetFolderPath('LocalApplicationData') + '/L2SinglePlayer' | gci")),
    ("deny", shell("PowerShell", "rg -e pass D:/L2Offline/server/game")),
    ("deny", shell("Bash", "git -C . grep pass -- server/login")),
    ("deny", shell("PowerShell", r"cmd /c rg pass server\game")),
    ("deny", shell("PowerShell", r"""powershell -NoProfile -Command "rg pass 'server\login\config'" """)),
    ("deny", shell("Bash", "rg -t java pass ./server/game/")),
    ("deny", shell("Bash", "rg pass server/*")),
    ("deny", shell("PowerShell", r"Get-Content server\*\config\*")),
    ("deny", shell("PowerShell", r"Get-Content server\game\conf*\Player.ini")),
    ("deny", shell("PowerShell", r"findstr /s /d:server\game\config pass Player.ini")),
    ("deny", shell("PowerShell", r"Get-ChildItem src | Select-String -SimpleMatch pass server\login")),
    ("deny", shell("Bash", "grep -rli password server/game/config/.. | head")),
    # --- deny: a line read several ways (owner quiz 19.12) - an escaped quote does not hide the path from the POSIX / PowerShell
    # reading, an apostrophe does not hide it from the cmd reading
    ("deny", shell("Bash", r'rg "pass\"word" server/game/config')),
    ("deny", shell("PowerShell", r'rg "pass`"word" server\game\config')),
    ("deny", shell("Bash", r'grep -r "a\"b" server/login')),
    # (19.12, quiz 5: a known shell reads the top line its own way only; the bare cmd line moved to test_codex_guard.py - every
    # reading there; a line given to cmd is read every way, at any depth)
    ("deny", shell("PowerShell", r"""cmd /c "findstr it's & rg pass server\game\config" """)),
    ("deny", shell("Bash", r"""cmd //c "findstr it's & rg pass server\game\config" """)),
    # --- deny: the config folder named anywhere + a reading / search program anywhere; a cd into server/ and then reading
    ("deny", shell("PowerShell", "$d='server/game/config'; rg pw $d")),
    ("deny", shell("PowerShell", r"cd server\game\config; rg x .")),
    ("deny", shell("PowerShell", r"gci server\game\config | sls x")),
    ("deny", shell("PowerShell", r"pushd server\login\config && type *")),
    ("deny", shell("PowerShell", "Set-Location server; Get-ChildItem -Recurse | Select-String pass")),
    ("deny", shell("Bash", "cat server/game/config/")),
    ("deny", shell("PowerShell", r"copy server\game\config backup\cfg")),
    ("deny", shell("Bash", "tar -czf backup/x.tgz server/login/config")),
    ("deny", shell("PowerShell", rf"Get-Content -Path:{ROOT_WIN}\server\game\config")),
    ("deny", shell("Bash", "git -C server/game/config grep pass")),
    ("deny", shell("Bash", "cd server/game && head -5 log/aibots/debug.log")),
    ("deny", shell("Bash", "bash <<'X'\nrg pass server/game/config\nX")),  # a heredoc fed to a shell is commands
    ("deny", shell("PowerShell", "@'\nrg pass server\\login\n'@ | powershell -Command -")),
    # --- deny: a recursive search that does not read .gitignore over the project root (cwd from the event; none - fail-closed)
    ("deny", shell("Bash", "grep -rn pass .", ROOT_WIN)),
    ("deny", shell("Bash", "grep -r pass")),
    ("deny", shell("Bash", "grep --recursive pass ..", ROOT_WIN + r"\src")),
    ("deny", shell("Bash", "egrep -d recurse pass", ROOT_WIN)),
    ("deny", shell("Bash", "rgrep pass", ROOT_FWD)),
    ("deny", shell("PowerShell", "findstr /s /i pass *", ROOT_WIN)),
    ("deny", shell("PowerShell", "findstr /s pass *.ini")),
    ("deny", shell("PowerShell", "gci -r | sls pass", ROOT_WIN)),
    ("deny", shell("PowerShell", "Get-ChildItem -Recurse -File | Select-String -Pattern pass")),
    ("deny", shell("PowerShell", "dir /s /b *.ini | findstr pass", ROOT_WIN)),
    ("deny", shell("Bash", "rg -uuu pass .", ROOT_WIN)),
    ("deny", shell("Bash", "rg --no-ignore pass", ROOT_WIN)),
    ("deny", shell("Bash", f"rg -nu pass {typed(ROOT_FWD)}")),
    ("deny", shell("Bash", f"grep -rn pass {typed(ROOT_BASH + '/')}")),
    ("deny", shell("PowerShell", f"grep -rn pass {typed(ROOT_WIN.lower() + chr(92))}")),
    ("deny", shell("PowerShell", f"gci {DRIVE} -r -include *.ini | gc")),
    ("deny", shell("Bash", "cd src && grep -rn pass .", ROOT_WIN)),  # a cd in the line: the folder is unknown
    ("deny", shell("Bash", 'grep -rn pass "$PWD"', ROOT_WIN)),
    ("deny", shell("Bash", "grep -rn pass $(pwd)", ROOT_WIN)),
    ("deny", shell("PowerShell", "gci (Get-Location) -r | sls pass", ROOT_WIN)),
    # --- deny: gci -r with a reader anywhere in the line, not only first in a command (review 3, finding 4)
    ("deny", shell("PowerShell", "gci -r -File | % { gc $_ }", ROOT_WIN)),
    ("deny", shell("PowerShell", "gci -r -Filter *.ini | % { gc $_.FullName }", ROOT_WIN)),
    ("deny", shell("PowerShell", "Get-ChildItem -Recurse | ForEach-Object { [IO.File]::ReadAllText($_.FullName) }", ROOT_WIN)),
    # --- deny: git grep that walks the ignored files (review 3, finding 5): --no-index without --exclude-standard,
    # --no-exclude-standard; roots under git -C, an unreadable -C - unknown (fail-closed)
    ("deny", shell("Bash", "git grep --no-index x", ROOT_WIN)),
    ("deny", shell("Bash", "git grep --no-index x")),
    ("deny", shell("Bash", "git grep --untracked --no-exclude-standard x", ROOT_WIN)),
    ("deny", shell("Bash", "git -C src grep --no-index x -- ..", ROOT_WIN)),
    ("deny", shell("Bash", "git -C $d grep --no-index x", ROOT_WIN)),
    # --- deny: a reading or search program run from a working folder inside server/ (owner quiz 5, 19.12; review 3, finding
    # 1); a cd in the same line does not lift it (fail-closed: cd to the root in a separate call)
    ("deny", shell("Bash", "cat *", CONFIG_CWD)),
    ("deny", shell("Bash", "grep -n Pass *", CONFIG_CWD)),
    ("deny", shell("PowerShell", "Get-Content *.ini", CONFIG_CWD)),
    ("deny", shell("PowerShell", "type *.ini", CONFIG_CWD)),
    ("deny", shell("Bash", "cat log/x.log", ROOT_WIN + r"\server\game")),
    ("deny", shell("Bash", f"cd {ROOT_BASH} && cat README.md", CONFIG_CWD)),
    ("deny", shell("PowerShell", "sls Pass *.ini", ROOT_BASH + "/server/login/config")),
    ("deny", shell("PowerShell", "cmd /c type *.ini", ROOT_WIN + r"\server")),
    # --- deny: a reading program nested in a command (review 4, finding 1): after timeout / winpty / xargs / find -exec, in
    # % { }, foreach (...) { }, $( ), backquotes, a while loop - from the config folder, with the config folder named, or as the
    # reader of a recursive listing from the root
    ("deny", shell("PowerShell", "gci | % { gc $_ }", CONFIG_CWD)),
    ("deny", shell("PowerShell", "foreach ($f in gci) { gc $f }", CONFIG_CWD)),
    ("deny", shell("Bash", "ls | xargs cat", CONFIG_CWD)),
    ("deny", shell("Bash", "timeout 5 cat *", CONFIG_CWD)),
    ("deny", shell("Bash", "find . -name '*.ini' -exec cat {} +", CONFIG_CWD)),
    ("deny", shell("Bash", "timeout 20 grep -rn pass server/game/config", ROOT_WIN)),
    ("deny", shell("Bash", "find server/game/config -type f -exec cat {} +", ROOT_WIN)),
    ("deny", shell("Bash", "find server/game/config -name '*.ini' | xargs head -5", ROOT_WIN)),
    ("deny", shell("Bash", "echo $(grep -rn pass server/game/config)", ROOT_WIN)),
    ("deny", shell("Bash", "echo `grep -rn pass server/game/config`", ROOT_WIN)),
    ("deny", shell("Bash", "winpty rg pass server/game/config", ROOT_WIN)),
    ("deny", shell("Bash", "ls server/game/config | while read f; do head -3 server/game/config/$f; done", ROOT_WIN)),
    ("deny", shell("PowerShell", r"gci server\game\config | % { gc $_.FullName }", ROOT_WIN)),
    ("deny", shell("PowerShell", r"Get-ChildItem server\game\config -File | ForEach-Object { Get-Content $_.FullName }", ROOT_WIN)),
    ("deny", shell("PowerShell", r"foreach ($f in gci server\game\config) { gc $f.FullName }", ROOT_WIN)),
    ("deny", shell("PowerShell", "sls Port (gci -r -File)", ROOT_WIN)),
    ("deny", shell("PowerShell", "Select-String -Pattern Port -Path (Get-ChildItem -Recurse -File)", ROOT_WIN)),
    # --- deny: a path with .. from a working folder inside server/ is read from that folder (review 4, finding 2)
    ("deny", shell("Bash", "cat ../config/*.ini", DATA_CWD)),
    ("deny", shell("PowerShell", r"gc ..\config\*.ini", DATA_CWD)),
    ("deny", shell("Bash", "rg -n Port ../config", DATA_CWD)),
    ("deny", shell("Bash", "cd ../config; cat *", DATA_CWD)),
    ("deny", shell("Bash", "cat ../config/*.ini", LOG_CWD)),
    ("deny", shell("PowerShell", r"gc ..\config\*.ini", LOG_CWD)),
    ("deny", shell("Bash", "rg -n Port ../config", LOG_CWD)),
    ("deny", shell("PowerShell", r"cd ..\config; cat *", LOG_CWD)),
    # --- deny: bash brace expansion (finding 3), ANSI-C quotes (finding 4)
    ("deny", shell("Bash", "grep -rn Port server/{login,game}/config", ROOT_WIN)),
    ("deny", shell("Bash", "rg -n Port server/{login,game}/config", ROOT_WIN)),
    ("deny", shell("Bash", "cat server/game/{config,log}/*", ROOT_WIN)),
    ("deny", shell("Bash", "grep -rn pass $'server/game/config'", ROOT_WIN)),
    # --- deny: more reading programs (finding 5) and .NET readers of a file (finding 6)
    ("deny", shell("Bash", "sed -n 1,20p *.ini", CONFIG_CWD)),
    ("deny", shell("Bash", "awk 'FNR<5' *", CONFIG_CWD)),
    ("deny", shell("PowerShell", r"Copy-Item server\game\config $env:TEMP\cfg -Recurse", ROOT_WIN)),
    ("deny", shell("Bash", "rsync -a server/game/config/ /tmp/cfg", ROOT_WIN)),
    ("deny", shell("Bash", "diff -ruN /tmp/empty server/game/config", ROOT_WIN)),
    ("deny", shell("PowerShell", "gci -r -File | % { [IO.File]::ReadLines($_.FullName) }", ROOT_WIN)),
    # --- deny: the cloud key folder - its path, or the local application data folder with its name or the key (quiz 19.12)
    ("deny", shell("PowerShell", r"ls $env:LOCALAPPDATA\L2Single*")),
    ("deny", shell("PowerShell", "gci $env:LOCALAPPDATA -r -filter cloud_key*")),
    ("deny", shell("PowerShell", "Get-ChildItem ([Environment]::GetFolderPath('LocalApplicationData')) -Filter L2Single*")),
    # --- deny: generated Mobius tree, owner-only scripts
    ("deny", path_tool("Edit", r"D:\L2Offline\L2J_Mobius\L2J_Mobius_CT_0_Interlude\java\org\l2jmobius\gameserver\GameServer.java")),
    ("deny", path_tool("Write", "D:/L2Offline/L2J_Mobius/x.java")),
    ("deny", shell("PowerShell", r"& .\setup\02_database.bat")),
    ("deny", shell("PowerShell", r"powershell -File D:\L2Offline\setup\05_admin.ps1")),
    ("deny", shell("Bash", "cmd //c setup/03_client.bat")),
    ("deny", shell("PowerShell", r".\start_server.bat")),
    # --- deny: every other way to start the servers and the models (owner quiz 18.12, ADR-0080: Codex started them via run\*.bat)
    ("deny", shell("PowerShell", r"& D:\L2Offline\run\game.bat")),
    ("deny", shell("PowerShell", r"Start-Process -FilePath run\login.bat -WorkingDirectory D:\L2Offline")),
    ("deny", shell("Bash", "cmd //c run/game.bat > backup/x/game-console.txt 2> backup/x/game-stderr.txt")),
    ("deny", shell("PowerShell", r"Start-Process java -ArgumentList '-jar','..\libs\GameServer.jar' -WorkingDirectory server\game")),
    ("deny", shell("Bash", "cd server/login && java -Xmx512m -jar ../libs/LoginServer.jar")),
    ("deny", shell("Bash", "sh server/game/GameServer.sh")),
    ("deny", shell("PowerShell", r"& D:\L2Offline\llm\start_llm.bat")),
    ("deny", shell("PowerShell", r"Start-Process llm\run_4b.bat")),
    ("deny", shell("PowerShell", r"cmd /c llm\start_llm_4b.bat")),
    ("deny", shell("PowerShell", r'& "D:\L2Offline\llm\bin\llama-server.exe" -m "llm\models\Qwen3-4B-Q4_K_M.gguf" --port 8080')),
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
    # --- ask: -EncodedCommand in any spelling (quiz 19.12), wrapped too; the old rules still read heredoc bodies
    ("ask", shell("PowerShell", "powershell -e AAAA")),
    ("ask", shell("Bash", "pwsh -ec AAAA")),
    ("ask", shell("PowerShell", "powershell -NoProfile -enco AAAA")),
    ("ask", shell("PowerShell", "cmd /c powershell -En:AAAA")),
    ("ask", shell("Bash", "git commit -F - <<'X'\nthen git push origin x\nX")),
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
    # --- allow: reading the jars and the processes is not a start (ADR-0080)
    ("allow", shell("PowerShell", r"Get-FileHash D:\L2Offline\server\libs\GameServer.jar, D:\L2Offline\server\libs\LoginServer.jar")),
    ("allow", shell("Bash", "unzip -l server/libs/GameServer.jar | head")),
    ("allow", shell("PowerShell", "Get-Process java, llama-server -ErrorAction SilentlyContinue")),
    ("allow", shell("Bash", "tail -5 llm/logs/llm_4b.log")),
    ("allow", shell("PowerShell", r"Get-ChildItem tools\endgame.bat.txt")),
    # --- allow: a named file in the config folder, listing it without a mask, searches elsewhere (owner quiz 18.12)
    ("allow", shell("PowerShell", r"type server\game\config\Player.ini")),
    ("allow", shell("PowerShell", r"rg AiBot src\aibots")),
    ("allow", shell("PowerShell", r"ls server\game\config")),
    ("allow", shell("Bash", "git grep foo -- src")),
    ("allow", shell("PowerShell", r"rg server kb\tools")),
    ("allow", shell("Bash", 'rg -n "server/game/config" docs')),
    ("allow", shell("PowerShell", r"Select-String -Path docs\STATUS.md -Pattern server")),
    ("allow", shell("Bash", "git log --oneline --grep server -5")),
    ("allow", shell("PowerShell", r"Get-ChildItem server\game\config -Name")),
    ("allow", shell("PowerShell", r"rg -g '*.java' isBot src\aibots tools")),
    ("allow", shell("Bash", "grep -rn AiCloudKey src/aibots/AiCloud*.java")),
    ("allow", shell("PowerShell", r"Get-Content server\game\log\aibots\debug.log -Tail 50 2>&1 | Select-String NO WAY")),
    # --- allow: the commands of the project (quiz 19.12: no false denials)
    ("allow", shell("PowerShell", r"python tools\litany\agents_check.py")),
    ("allow", shell("PowerShell", r"powershell -NoProfile -ExecutionPolicy Bypass -File setup\09_build_bots.ps1")),
    ("allow", shell("PowerShell", r"'' | powershell -NoProfile -ExecutionPolicy Bypass -File setup\09_build_bots.ps1")),
    ("allow", shell("PowerShell", "cmd /c dir")),
    ("allow", shell("PowerShell", r"tools\jdk-27+35\bin\java.exe -cp build Foo")),
    ("allow", shell("Bash", "node --check a.js")),
    ("allow", shell("Bash", "git status", ROOT_WIN)),
    ("allow", shell("Bash", "git diff --stat 2>&1 | head", ROOT_WIN)),
    ("allow", shell("PowerShell", r'python -c "import json; print(json.dumps({\"a\": 1}))"')),
    ("allow", shell("PowerShell", r"rg -n onLogin src\aibots", ROOT_WIN)),
    ("allow", shell("Bash", "grep -rn AiBot src/aibots", ROOT_WIN)),
    ("allow", shell("Bash", "grep -rn AiBot server/game/data/aibots", ROOT_WIN)),
    ("allow", shell("Bash", "git grep foo", ROOT_WIN)),
    ("allow", shell("Bash", "grep -rn AiBot src/aibots")),
    ("allow", shell("Bash", "grep -rn x .", ROOT_WIN + r"\src")),
    ("allow", shell("Bash", "grep -R pass ./", ROOT_FWD + "/src")),
    ("allow", shell("Bash", "rg -u x src", ROOT_WIN)),
    ("allow", shell("Bash", "rg x .", ROOT_WIN)),
    ("allow", shell("PowerShell", "gci -r src | sls x", ROOT_WIN)),
    ("allow", shell("PowerShell", r"findstr /s x src\*.java", ROOT_WIN)),
    ("allow", shell("PowerShell", "Get-ChildItem -Recurse | Measure-Object", ROOT_WIN)),
    ("allow", shell("Bash", "grep -e x file.txt")),
    ("allow", shell("Bash", "rg -e pass src")),
    ("allow", shell("PowerShell", r"cd src\aibots; rg -n onLogin .")),
    ("allow", shell("Bash", "gc server/game/config/Player.ini")),
    ("allow", shell("PowerShell", r"gci server\game\config")),
    ("allow", shell("Bash", "git log --grep L2SinglePlayer > /d/home/u/AppData/Local/Temp/out.txt")),
    ("allow", shell("Bash", r'echo "x\"y" ; git status')),
    # --- allow: the lines of review 3 (findings 2-3) in their own shell - an apostrophe and ';' of the cmd reading no longer
    # count for Bash and PowerShell (owner quiz 5, 19.12); Codex reads them every way (test_codex_guard.py)
    ("allow", shell("Bash", "grep -rn 'foo|bar' src/aibots --include=*.java", ROOT_WIN)),
    ("allow", shell("PowerShell", "grep -rn 'foo|bar' src/aibots --include=*.java", ROOT_WIN)),
    ("allow", shell("Bash", "grep -rnE 'a|b' src", ROOT_WIN)),
    ("allow", shell("PowerShell", "grep -rnE 'a|b' src", ROOT_WIN)),
    ("allow", shell("Bash", "grep -rn 'a&b' src", ROOT_WIN)),
    ("allow", shell("PowerShell", "grep -rn 'a&b' src", ROOT_WIN)),
    ("allow", shell("Bash", "grep -rn x src; ls .", ROOT_WIN)),
    ("allow", shell("PowerShell", "grep -rn x src; ls .", ROOT_WIN)),
    ("allow", shell("Bash", "grep -rn x src; cd ..", ROOT_WIN)),
    ("allow", shell("PowerShell", "grep -rn x src; cd ..", ROOT_WIN)),
    ("allow", shell("Bash", 'grep -n "^x" .gitignore; ls server/game', ROOT_WIN)),
    ("allow", shell("PowerShell", 'grep -n "^x" .gitignore; ls server/game', ROOT_WIN)),
    # --- allow: a working folder outside server/(login|game)/config; listing and git inside it (no reading program)
    ("allow", shell("Bash", "cat x.log", ROOT_WIN + r"\server\game\log")),
    ("allow", shell("Bash", "grep -n NO_WAY debug.log", ROOT_WIN + r"\server\game\log\aibots")),
    ("allow", shell("PowerShell", "ls", CONFIG_CWD)),
    ("allow", shell("Bash", "git status", CONFIG_CWD)),
    ("allow", shell("Bash", "cat README.md", ROOT_WIN)),
    # --- allow: gci -r over a narrow root with a reader; git grep that reads .gitignore or walks a narrow root
    ("allow", shell("PowerShell", "gci -r src | % { gc $_ }", ROOT_WIN)),
    ("allow", shell("PowerShell", "gci -r -Filter *.java src | % { gc $_.FullName }", ROOT_WIN)),
    ("allow", shell("Bash", "git grep --no-index --exclude-standard x", ROOT_WIN)),
    ("allow", shell("Bash", "git grep --no-index x src", ROOT_WIN)),
    ("allow", shell("Bash", "git -C src grep --no-index x", ROOT_WIN)),
    # --- allow: the neighbours of review 4 - the same turns over a safe folder, a .. path that stays out of the config folder,
    # a brace group and an ANSI-C quote over src, a search pattern that names the config folder after timeout
    ("allow", shell("PowerShell", "gci src | % { gc $_ }", ROOT_WIN)),
    ("allow", shell("PowerShell", "foreach ($f in gci src) { gc $f.FullName }", ROOT_WIN)),
    ("allow", shell("Bash", "find src -name '*.java' -exec cat {} +", ROOT_WIN)),
    ("allow", shell("Bash", "timeout 5 cat README.md", ROOT_WIN)),
    ("allow", shell("Bash", "echo $(grep -rn x src)", ROOT_WIN)),
    ("allow", shell("Bash", "ls src | xargs cat", ROOT_WIN)),
    ("allow", shell("Bash", "sed -n 1,20p README.md", ROOT_WIN)),
    ("allow", shell("Bash", "diff -u a.txt b.txt", ROOT_WIN)),
    ("allow", shell("Bash", "cat ../log/x.log", DATA_CWD)),
    ("allow", shell("Bash", "ls ../config", DATA_CWD)),
    ("allow", shell("Bash", "grep -rn x src/{aibots,datapack}", ROOT_WIN)),
    ("allow", shell("Bash", "grep -rn x $'src'", ROOT_WIN)),
    ("allow", shell("Bash", 'timeout 5 rg -n "server/game/config" docs', ROOT_WIN)),
    ("allow", shell("PowerShell", "gci -r src -File | % { [IO.File]::ReadLines($_.FullName) }", ROOT_WIN)),
    # --- allow: the everyday commands of the lead session (review 4)
    ("allow", shell("Bash", f"cd {ROOT_BASH} && rg -n 'x|y' AGENTS.md", ROOT_WIN)),
    ("allow", shell("Bash", f"cd {ROOT_BASH} && git status --short && wc -l .claude/hooks/guard.py", ROOT_WIN)),
    ("allow", shell("Bash", "sed -n 556,610p .claude/hooks/guard.py", ROOT_WIN)),
    ("allow", shell("Bash", "python - docs/litany/README.md <<'PYEOF'\nimport sys, pathlib\np = pathlib.Path(sys.argv[1])\n"
                            "print(len(p.read_bytes()))\nPYEOF", ROOT_WIN)),
    ("allow", shell("Bash", "git diff --stat -- docs/litany/ADR-0080-codex-entry.md", ROOT_WIN)),
    ("allow", shell("Bash", 'ls "D:/home/u/AppData/Local/Temp/claude/s/1/scratchpad" | head', ROOT_WIN)),
    ("allow", shell("Bash", f"cd {ROOT_BASH} && timeout 120 python tools/x.py 2>&1 | tail -20", ROOT_WIN)),
    # --- allow: heredoc and here-string bodies are data unless the line feeds them to a shell (quiz 19.12)
    ("allow", shell("Bash", "git commit -F - <<'X'\ncat notes\nrg x server/game/config\nX")),
    ("allow", shell("PowerShell", "$s = @'\ncd server\ncat x\n'@\n$s.Length")),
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


# The project in a folder with brackets in its name (a second ZIP gives "L2Offline (1)"): the ')' of the name belongs to the path,
# the ')' of $(...) and (...) does not. <W> - the root as D:\x, <F> - as D:/x, <B> - as /d/x of Git Bash, <E> - <F> with bash escapes.
BRACKET_FOLDERS = ["L2 (1)", "L2(1)", "L2 (1) copy", "Work (1)/proj", "L2 (a (1))", "(1)"]
BRACKET_CASES = [
    ("deny", "Bash", 'rg -nu pass "<F>"'),
    ("deny", "Bash", "rg -nu pass '<F>'"),
    ("deny", "Bash", "rg -nu pass <E>"),
    ("deny", "Bash", 'grep -rn pass "<B>"'),
    ("deny", "Bash", 'echo $(grep -rn pass "<F>")'),
    ("deny", "Bash", 'git -C "<F>" grep --no-index pass'),
    ("deny", "Bash", 'cmd /c "findstr /s pass \\"<W>\\""'),
    ("deny", "PowerShell", 'rg -nu pass "<W>"'),
    ("deny", "PowerShell", "rg -nu pass '<W>'"),
    ("deny", "PowerShell", "gci -r '<W>' | sls pass"),
    ("deny", "PowerShell", 'sls pass (gci "<W>" -r)'),
    ("deny", "PowerShell", '(gci -r "<W>") | % { gc $_ }'),
    ("deny", "PowerShell", '& { rg -nu pass "<W>"}'),
    ("deny", "Bash", "grep -rn pass $(pwd)"),  # the closing bracket of a substitution is still taken off
    ("deny", "PowerShell", "gci (Get-Location) -r | sls pass"),
    ("deny", "PowerShell", "sls pass (gci -r -File)"),
    ("allow", "Bash", 'rg -n pass "<F>"'),
    ("allow", "Bash", 'grep -rn pass "<F>/src"'),
    ("allow", "PowerShell", "gci -r '<W>\\src' | sls pass"),
    ("allow", "Bash", "echo $(grep -rn x src)"),
]
PARENT_OF_ROOT = ("deny", "Bash", 'rg -nu pass "<P>"')  # Work (1) of Work (1)/proj holds the project
KEEP_BRACKET = b'if word[-1] == ")" and closes_name(word):'
SPOILED_BRACKET = {  # the rule taken out, the rule that keeps every bracket: the cases must notice both
    "without the rule": b"if False:", "with every closing bracket kept": b'if word[-1] == ")":'}


def bracket_check(tmp: Path) -> tuple[int, list[str]]:
    """(cases checked, failures) for the guard copied into folders with brackets; then the same with the rule spoiled."""
    source, failures, checked = GUARD.read_bytes(), [], 0
    for number, folder in enumerate(BRACKET_FOLDERS):
        root = tmp / folder
        copy = root / ".claude" / "hooks" / "guard.py"
        copy.parent.mkdir(parents=True)
        copy.write_bytes(source)
        fwd = root.as_posix()
        names = {"W": str(root), "F": fwd, "B": f"/{fwd[0].lower()}{fwd[2:]}" if fwd[1:2] == ":" else fwd,
                 "E": re.sub(r"([ ()])", r"\\\1", fwd), "P": root.parent.as_posix()}
        lines = [*BRACKET_CASES, *([PARENT_OF_ROOT] if "/" in folder else [])]
        cases = [(want, tool, re.sub("<([WFBEP])>", lambda mark: names[mark[1]], line)) for want, tool, line in lines]

        def decisions() -> list[str]:
            with ThreadPoolExecutor(4) as pool:
                return list(pool.map(lambda case: run(shell(case[1], case[2], str(root)), copy), cases))

        checked += len(cases)
        for (want, tool, line), got in zip(cases, decisions()):
            if got != want:
                failures.append(f"FAIL folder {folder!r}, expected {want}, got {got}: {tool} {line}")
        for name, spoiled in SPOILED_BRACKET.items() if number == 0 else ():
            copy.write_bytes(source.replace(KEEP_BRACKET, spoiled))
            checked += 1
            if source.count(KEEP_BRACKET) != 1 or decisions() == [want for want, _, _ in cases]:
                failures.append(f"FAIL a guard {name} for the bracket of a name passes all the same: the cases prove nothing")
    return checked, failures


def crash_check(event) -> str | None:
    for crash_event, name in CRASH_CASES:
        if crash_event is event:
            return name
    return None


def run(event, guard: Path = GUARD) -> str:
    data = b"\xff\xfenot json" if event is None else json.dumps(event, ensure_ascii=False).encode("utf-8")
    if event is BOM_CASE:
        data = b"\xef\xbb\xbf" + data
    command = [sys.executable, "-I", str(guard)]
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
    output = json.loads(done.stdout.decode("utf-8"))["hookSpecificOutput"]
    if event is not None and not broken and "guard.py" in output["permissionDecisionReason"]:
        return "deny by a crash"  # a rule that raises denies too: an ordinary case must be denied by its rule, not by the fail-closed net
    return output["permissionDecision"]


def main() -> None:
    failed = 0
    for expected, event in CASES:
        got = run(event)
        if got != expected:
            failed += 1
            shown = "unreadable input" if event is None else json.dumps(event, ensure_ascii=True)
            print(f"FAIL expected {expected}, got {got}: {shown}")
    with tempfile.TemporaryDirectory(prefix="guard_test_") as tmp:
        bracket_cases, failures = bracket_check(Path(tmp).resolve())
    failed += len(failures)
    for line in failures:
        print(line.encode("ascii", "backslashreplace").decode("ascii"))
    counts = {kind: sum(1 for expected, _ in CASES if expected == kind) for kind in ("deny", "ask", "allow")}
    print(f"guard self-test: {len(CASES)} cases checked (deny {counts['deny']}, ask {counts['ask']}, allow {counts['allow']}),"
          f" {bracket_cases} with brackets in the name of the project folder, failed {failed}")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
