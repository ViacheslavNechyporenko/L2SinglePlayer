"""Checks the agent team: the profiles in .claude/agents and the map docs/litany/TEAM.md agree with each other.

Read-only. The client ignores a frontmatter field it does not know without any error, so a typo in a field name is
caught only here.
  python tools/litany/team_check.py               check the project
  python tools/litany/team_check.py --root DIR    check another tree (the self-test of this script uses it)
Exit 1 on any problem, and on zero profiles (a check that checked nothing is not green).
"""
import re
import sys
from pathlib import Path

KNOWN_FIELDS = {
    "name", "description", "tools", "disallowedTools", "model", "permissionMode", "maxTurns", "skills", "mcpServers",
    "hooks", "memory", "effort", "isolation", "color", "initialPrompt", "background", "omitClaudeMd", "autoCompactWindow",
}
REQUIRED_FIELDS = ("name", "description", "tools", "model")
MODEL_CLASSES = {"fable", "opus", "sonnet", "haiku"}  # class aliases of the client, never a model version
EFFORTS = {"low", "medium", "high", "xhigh", "max"}
KNOWN_TOOLS = {"Read", "Grep", "Glob", "Edit", "Write", "Bash", "PowerShell"}
RETURN_CONTRACT = ("Файлы:", "Сводка:", "Не проверено:", "Блокеры:")
# Names of models and vendors must not appear in the prose of a profile or in a role name (they go stale in weeks).
MODEL_WORDS = re.compile(r"\b(fable|opus|sonnet|haiku|claude|anthropic|gpt|gemini)\b", re.I)
ALLOWED_MENTIONS = re.compile(r"CLAUDE\.md|\.claude\b", re.I)
EDIT_MODES = {  # the "Правки" column of the map -> (Edit allowed, Write allowed)
    "нет": (False, False),
    "временный каталог": (False, True),
    "по заданию": (True, True),
}


def split_profile(text: str) -> tuple[dict[str, str], str]:
    match = re.match(r"^---\r?\n(.*?)\r?\n---\r?\n(.*)$", text, re.S)
    if not match:
        return {}, text
    fields = {}
    for line in match.group(1).splitlines():
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        key, sep, value = line.partition(":")
        if sep:
            fields[key.strip()] = value.strip()
    return fields, match.group(2)


def table_rows(text: str, heading: str) -> list[list[str]]:
    """The rows (cells) of the first table under the given '## heading', without its header and separator lines."""
    section = re.search(r"^## " + re.escape(heading) + r"\s*$(.*?)(?=^## |\Z)", text, re.S | re.M)
    if not section:
        return []
    lines = [line for line in section.group(1).splitlines() if line.strip().startswith("|")]
    return [[cell.strip() for cell in line.strip().strip("|").split("|")] for line in lines[2:]]


def without_root(text: str, root: Path) -> str:
    """Drops the project root from the text: a path may hold any word (setup 24 writes the author's root into the profiles)."""
    parts = [re.escape(part) for part in re.split(r"[\\/]+", str(root)) if part]
    return re.sub(r"[\\/]+".join(parts), "", text, flags=re.I) if parts else text


def check(root: Path) -> tuple[list[str], int, int]:
    problems: list[str] = []
    agents_dir = root / ".claude" / "agents"
    team_file = root / "docs" / "litany" / "TEAM.md"
    files = sorted(agents_dir.glob("*.md")) if agents_dir.is_dir() else []
    if not files:
        problems.append(f"no profiles in {agents_dir}")
    profiles: dict[str, dict[str, str]] = {}
    for path in files:
        fields, body = split_profile(path.read_bytes().decode("utf-8"))
        label = path.name
        if not fields:
            problems.append(f"{label}: no frontmatter block")
            continue
        for key in fields:
            if key not in KNOWN_FIELDS:
                problems.append(f"{label}: field '{key}' is not known to the client - it would be ignored silently")
        for key in REQUIRED_FIELDS:
            if not fields.get(key):
                problems.append(f"{label}: required field '{key}' is missing or empty")
        name = fields.get("name", "")
        if name != path.stem:
            problems.append(f"{label}: name '{name}' differs from the file name")
        if name in profiles:
            problems.append(f"{label}: name '{name}' is used twice")
        profiles[name] = fields
        if fields.get("model") and fields["model"] not in MODEL_CLASSES:
            problems.append(f"{label}: model '{fields['model']}' is not a class alias ({', '.join(sorted(MODEL_CLASSES))})")
        if "effort" in fields and fields["effort"] not in EFFORTS:
            problems.append(f"{label}: effort '{fields['effort']}' is not one of {', '.join(sorted(EFFORTS))}")
        tools = [tool.strip() for tool in fields.get("tools", "").split(",") if tool.strip()]
        fields["_tools"] = ",".join(tools)
        for tool in tools:
            if tool not in KNOWN_TOOLS:
                problems.append(f"{label}: tool '{tool}' is not in the list this check knows ({', '.join(sorted(KNOWN_TOOLS))})")
        if "Agent" in tools or "Task" in tools:
            problems.append(f"{label}: the role can start other agents (Agent in tools)")
        for word in RETURN_CONTRACT:
            if word not in body:
                problems.append(f"{label}: the return contract lacks '{word}'")
        if "## Запрещено" not in body:
            problems.append(f"{label}: no section '## Запрещено'")
        prose = ALLOWED_MENTIONS.sub("", without_root(name + "\n" + fields.get("description", "") + "\n" + body, root))
        named = sorted({hit.lower() for hit in MODEL_WORDS.findall(prose)})
        if named:
            problems.append(f"{label}: a model or vendor is named in the text: {', '.join(named)}")

    roles = 0
    if not team_file.is_file():
        problems.append(f"no team map: {team_file}")
        return problems, len(files), roles
    team = team_file.read_bytes().decode("utf-8")
    classes = {}
    for row in table_rows(team, "Классы мощности"):
        if len(row) >= 3:
            classes[row[0]] = (row[1].strip("`"), row[2].strip("`"))
    if not classes:
        problems.append("TEAM.md: the table 'Классы мощности' is missing or empty")
    for title, (model, _) in classes.items():
        if model not in MODEL_CLASSES:
            problems.append(f"TEAM.md: class '{title}' maps to '{model}', not a class alias")
    seen = set()
    for row in table_rows(team, "Роли"):
        if len(row) < 6:
            problems.append(f"TEAM.md: a role row has {len(row)} cells, 6 expected: {row[:1]}")
            continue
        roles += 1
        link = re.search(r"\[([^\]]+)\]\(([^)]+)\)", row[1])
        if not link:
            problems.append(f"TEAM.md: role '{row[0]}' has no link to its profile")
            continue
        name, target = link.group(1), link.group(2)
        if name in seen:
            problems.append(f"TEAM.md: profile '{name}' is listed twice")
        seen.add(name)
        if not (team_file.parent / target).resolve().is_file():
            problems.append(f"TEAM.md: role '{row[0]}' links to a missing file {target}")
        if Path(target).stem != name:
            problems.append(f"TEAM.md: role '{row[0]}': link text '{name}' differs from the file {target}")
        fields = profiles.get(name)
        if fields is None:
            problems.append(f"TEAM.md: role '{row[0]}' names profile '{name}', there is no such file in .claude/agents")
            continue
        if row[3] not in classes:
            problems.append(f"TEAM.md: role '{row[0]}' has class '{row[3]}', not in the table of classes")
        else:
            model, effort = classes[row[3]]
            if fields.get("model") != model:
                problems.append(f"{name}: the map says class '{row[3]}' ({model}), the profile has model '{fields.get('model')}'")
            want_effort = effort if effort in EFFORTS else None
            if fields.get("effort") != want_effort:
                problems.append(f"{name}: the map says effort '{effort}', the profile has '{fields.get('effort')}'")
        if row[4] not in EDIT_MODES:
            problems.append(f"TEAM.md: role '{row[0]}': edits '{row[4]}' is not one of {', '.join(EDIT_MODES)}")
        else:
            may_edit, may_write = EDIT_MODES[row[4]]
            tools = fields.get("_tools", "").split(",")
            if ("Edit" in tools) != may_edit or ("Write" in tools) != may_write:
                problems.append(f"{name}: the map says edits '{row[4]}', the profile has tools {fields.get('_tools')}")
    for name in profiles:
        if name not in seen:
            problems.append(f"{name}: the profile is not in the team map")
    if roles != len(files):
        problems.append(f"roles in the map: {roles}, profile files: {len(files)}")
    return problems, len(files), roles


def main() -> None:
    args = sys.argv[1:]
    root = Path(__file__).resolve().parents[2]
    if args[:1] == ["--root"] and len(args) == 2:
        root = Path(args[1]).resolve()
    elif args:
        print("usage: team_check.py [--root DIR]")
        sys.exit(2)
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except AttributeError:
        pass
    problems, count, roles = check(root)
    for line in problems:
        print(f"  - {line}")
    verdict = "OK" if not problems and count else f"FAILED, {len(problems)} problem(s)"
    print(f"team: {count} profiles, {roles} roles in the map checked - {verdict}")
    sys.exit(0 if not problems and count else 1)


if __name__ == "__main__":
    main()
