#!/usr/bin/env python3
"""The project guide docs/GUIDE.md against the code: what an owner or a player can see must be named in the guide.

Checked (read as text, no build, no server):
  - every key of life.ini (AiLife.DEFAULT_CONFIG) is named in the guide as `Key`;
  - every key the settings page may change (AiConsole.SETTINGS) is a key of life.ini;
  - every //aibot subcommand (the switch of AiBotManager.AdminAiBot) is named as `//aibot <word>`;
  - every page of src/aibots/web (*.html) is named;
  - every setup step (setup/NN_name.bat, not an undo) is named;
  - every link of the contents and every in-page link points to a heading of the guide.

Run: python tools/guide_test/check.py [--root <project root>]
Last line: GUIDE CHECK ALL OK (N) or GUIDE CHECK FAILED (k of N). Does not depend on line endings.
"""
import re
import sys
from pathlib import Path


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8").replace("\r\n", "\n")


def anchor(heading: str) -> str:
    """The anchor GitHub and VS Code give a heading."""
    text = heading.strip().lower().replace("`", "")
    text = re.sub(r"[^\w\- ]", "", text, flags=re.UNICODE)
    return text.replace(" ", "-")


def life_keys(src: str) -> list[str]:
    start = src.index("DEFAULT_CONFIG = String.join")
    end = src.index("private static volatile", start)
    return re.findall(r'^\s*"([A-Za-z][A-Za-z0-9]*) = ', src[start:end], flags=re.M)


def page_keys(src: str) -> list[str]:
    start = src.index("SETTINGS;")
    end = src.index("SETTINGS = Collections", start)
    block = src[start:end]
    keys = re.findall(r'm\.put\("([A-Za-z0-9]+)"', block)
    # ADR-0108: several keys of one kind in one line - List.of("A", "B").forEach(key -> m.put(key, Kind.BOOL)).
    for group in re.findall(r'List\.of\(([^)]*)\)\.forEach\(key -> m\.put\(key', block):
        keys += re.findall(r'"([A-Za-z0-9]+)"', group)
    return keys


def commands(src: str) -> list[str]:
    start = src.index("class AdminAiBot")
    out = []
    for word in re.findall(r'^\t\t\t\tcase "([a-z0-9_]+)":', src[start:], flags=re.M):
        if word not in out:
            out.append(word)
    return out


def main(argv: list[str]) -> int:
    root = Path(argv[argv.index("--root") + 1]) if "--root" in argv else Path(__file__).resolve().parents[2]
    results: list[tuple[bool, str]] = []

    def check(ok: bool, name: str) -> None:
        results.append((bool(ok), name))
        if not ok:
            print("FAIL " + name)

    guide_path = root / "docs" / "GUIDE.md"
    check(guide_path.is_file(), "docs/GUIDE.md is there")
    if not guide_path.is_file():
        print("GUIDE CHECK FAILED (1 of 1)")
        return 1
    guide = read(guide_path)

    keys = life_keys(read(root / "src" / "aibots" / "AiLife.java"))
    check(len(keys) > 50, f"life.ini keys found in AiLife.DEFAULT_CONFIG ({len(keys)})")
    for key in keys:
        check(f"`{key}`" in guide, f"life.ini key {key} is named in the guide")
    for key in page_keys(read(root / "src" / "aibots" / "AiConsole.java")):
        check(key in keys, f"settings page key {key} is a key of life.ini")

    words = commands(read(root / "src" / "aibots" / "AiBotManager.java"))
    check(len(words) > 30, f"//aibot subcommands found ({len(words)})")
    for word in words:
        check(re.search(r"`//aibot " + re.escape(word) + r"(?![a-z0-9_])", guide) is not None, f"command //aibot {word} is named in the guide")

    pages = sorted(p.name for p in (root / "src" / "aibots" / "web").glob("*.html"))
    check(len(pages) >= 5, f"browser pages found ({len(pages)})")
    for page in pages:
        check(page in guide, f"page {page} is named in the guide")

    steps = sorted(p.name for p in (root / "setup").glob("[0-9][0-9]*_*.bat") if "_undo" not in p.name)
    check(len(steps) > 25, f"setup steps found ({len(steps)})")
    for step in steps:
        check(step in guide, f"setup step {step} is named in the guide")

    anchors = {anchor(h) for h in re.findall(r"^#{1,6} (.+)$", guide, flags=re.M)}
    links = re.findall(r"\]\(#([^)]+)\)", guide)
    check(len(links) >= 12, f"in-page links found ({len(links)})")
    for link in links:
        check(link in anchors, f"link #{link} points to a heading")

    failed = sum(1 for ok, _ in results if not ok)
    total = len(results)
    print(f"GUIDE CHECK ALL OK ({total})" if failed == 0 else f"GUIDE CHECK FAILED ({failed} of {total})")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
