"""SessionStart hook: prints project, root, branch and commit so a session opened outside the project root is visible.

Plain stdout becomes context for the agent. No line from this hook at session start = the session is not in the root.
The "[litany] dev:" line (are the project rules in origin/dev newer than in this branch) comes from tools/litany/rules_text.py,
beside the other work of the hook: 9 s and a kill at most, under the 15 s timeout in .claude/settings.json. The start hook of
Codex runs this file with --no-dev and asks for that line itself.
"""
import hashlib
import json
import os
import subprocess
import sys
import threading
from pathlib import Path

DEV_WAIT_SECONDS = 11.5  # rules_text.DEV_SECONDS + KILL_SECONDS with a little over


def git(root: str, *args: str) -> str | None:
    """Output of a git command; None when git could not answer (not the same as an empty answer)."""
    try:
        done = subprocess.run(["git", "-C", root, *args], capture_output=True, timeout=5)
    except Exception:
        return None
    if done.returncode != 0:
        return None
    return done.stdout.decode("utf-8", "replace").strip()


def lf_sha(path: Path) -> str | None:
    """SHA-256 of the file with CRLF turned into LF (the clone hash contract); None when there is no file."""
    if not path.is_file():
        return None
    return hashlib.sha256(path.read_bytes().replace(b"\r\n", b"\n")).hexdigest()


def read_json(path: Path) -> dict:
    return json.loads(path.read_bytes().decode("utf-8-sig"))


def payload_digest(manifest: dict) -> str:
    rows = sorted(manifest["files"], key=lambda item: item["path"])
    text = "".join(f"{item['path']} {item['sha256']}\n" for item in rows)
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def installed_clone_lines(base: Path, install: Path, manifest_path: Path) -> list[str]:
    """The clone side: a newer build waits in setup/litany, or installed rule files were edited here."""
    lines = []
    state = read_json(install)
    if manifest_path.is_file():
        manifest = read_json(manifest_path)
        if payload_digest(manifest) != state["payload_digest"]:
            lines.append(f"[litany] clone: setup/litany has a newer build ({manifest.get('built')}) than installed"
                         f" ({state.get('payload_built')}) - run setup\\24_litany.bat")
    edited = 0
    for item in state["files"]:
        if item.get("kind") != "rules":
            continue
        current = lf_sha(base / item["target"])
        proposed = item.get("proposed_sha256")
        seen = current or "deleted"  # a proposed deletion is marked "deleted": no hash can stand for a missing file
        if current != item["installed_sha256"] and seen != proposed:
            edited += 1
    if edited:
        lines.append(f"[litany] clone: you edited {edited} installed rule file(s) - to send them to the layer owner:"
                     " setup\\24_litany.bat -Propose")
    return lines


def source_build(base: Path) -> tuple[Path, str] | None:
    """The layer owner's side: (the folder setup/litany of the clone build, its --out); None when there is no build.

    The build lives in this root when the generator is here with a build next to it; otherwise in the tree named by
    .claude/litany-clone.json (written by every build into another tree, e.g. the clone branch).
    """
    if (base / "tools" / "litany" / "clone_build.py").is_file() and (base / "setup" / "litany" / "MANIFEST.json").is_file():
        return base / "setup" / "litany", "."
    record = base / ".claude" / "litany-clone.json"
    if not record.is_file():
        return None
    out = read_json(record)["out"]
    payload = Path(out) / "setup" / "litany"
    if not (payload / "MANIFEST.json").is_file():
        return None
    return payload, out


def source_clone_lines(base: Path, payload: Path, out: str) -> list[str]:
    """The layer owner's side: sources changed since the clone build, or the author sent proposals."""
    lines = []
    manifest = read_json(payload / "MANIFEST.json")
    tracks = {track["path"]: track["sha256"] for item in manifest["files"] for track in item.get("tracks", [])}
    changed = sum(1 for rel, digest in tracks.items() if lf_sha(base / rel) != digest)
    if changed:
        lines.append(f"[litany] clone: {changed} layer source file(s) changed since the clone build {manifest.get('built')}"
                     " - rebuild into the clone branch: python tools/litany/clone_build.py build --out <clone branch root>")
    proposal = payload / "proposals" / "PROPOSAL.json"
    if proposal.is_file():
        count = len(read_json(proposal)["files"])
        lines.append(f"[litany] clone: proposals from the author in setup/litany/proposals ({count} file(s))"
                     f" - review: python tools/litany/clone_build.py proposals --out {out}")
    return lines


def clone_lines(root: str) -> list[str]:
    """State of the litany clone (contract with setup/24_litany); never raises."""
    try:
        base = Path(root)
        install = base / ".claude" / "litany-install.json"
        manifest_path = base / "setup" / "litany" / "MANIFEST.json"
        if install.is_file():
            return installed_clone_lines(base, install, manifest_path)
        build = source_build(base)
        return source_clone_lines(base, *build) if build else []
    except Exception as error:
        return [f"[litany] clone: status unknown ({type(error).__name__})"]


def start_dev_check(root: str) -> tuple[threading.Thread, list[str]] | None:
    """Starts the check of the rules in origin/dev in a thread; None when tools/litany/rules_text.py is not there."""
    folder = Path(__file__).resolve().parents[2] / "tools" / "litany"
    if not (folder / "rules_text.py").is_file():
        return None
    found: list[str] = []

    def work() -> None:
        try:
            sys.path.insert(0, str(folder))
            sys.dont_write_bytecode = True
            import rules_text
            found.extend(rules_text.dev_lines(Path(root)))
        except Exception as error:
            found.append(f"[litany] dev: not checked - {type(error).__name__}")

    thread = threading.Thread(target=work, daemon=True)  # daemon: a check that hangs does not hold the start
    thread.start()
    return thread, found


def main() -> None:
    root = os.environ.get("CLAUDE_PROJECT_DIR") or os.getcwd()
    dev = None if "--no-dev" in sys.argv[1:] else start_dev_check(root)
    branch = git(root, "branch", "--show-current") or "unknown"
    commit = git(root, "log", "-1", "--format=%h %s") or "unknown"
    status = git(root, "status", "--porcelain")
    tree = "unknown" if status is None else ("clean" if not status else "has uncommitted changes")
    lines = [
        f"[litany] L2SinglePlayer | root: {root} | branch: {branch} | commit: {commit}",
        f"[litany] tree: {tree} | rules: .claude/rules/litany.md | layer: docs/litany/README.md",
    ]
    if branch in ("main", "stage", "dev"):
        lines.append(f"[litany] WARNING: on {branch} - work goes to a feature/* or fix/* branch from dev; dev only through a PR (CLAUDE.md 8).")
    if " " in root or any(ord(ch) > 127 for ch in root):
        lines.append("[litany] WARNING: project path has spaces or non-ASCII - setup scripts need a plain path (README).")
    lines.extend(clone_lines(root))
    if dev:
        dev[0].join(DEV_WAIT_SECONDS)
        lines.extend(list(dev[1]) or ["[litany] dev: not checked - no answer in time"])
    sys.stdout.buffer.write(("\n".join(lines) + "\n").encode("utf-8"))


if __name__ == "__main__":
    main()
