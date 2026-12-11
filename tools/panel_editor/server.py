"""Panel mock-up editor: a local page where the owner redraws the GM / Alt+B panels and tells the agent what to change.

Serves tools/panel_editor/web on http://127.0.0.1:8790/ and keeps everything the owner does in tools/panel_editor/work:
  work/panels.json   the edited and new pages (only those that differ from the library)
  work/summary.txt   the same as a short readable list - what was added, changed, removed, every note
  work/refs/         reference pictures attached to pages
The library is read from the project on every page load and is never written:
  samples/altb/**                       Alt+B pages of the module, reproduced from the Java builders
  server/game/data/html/admin/**        //admin pages and the Shift+click windows (falls back to the Mobius tree)
  server/game/data/html/CommunityBoard  the players' community board of the datapack
  src/datapack/html/**                  NPC windows of the project's datapack overlay
Usage: python tools/panel_editor/server.py [port]      (start.bat does it and opens the browser)
"""
import io
import json
import os
import re
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlparse

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
WEB = os.path.join(HERE, "web")
WORK = os.environ.get("PANEL_EDITOR_WORK") or os.path.join(HERE, "work")  # the variable is for tests only
REFS = os.path.join(WORK, "refs")
SAMPLES = os.path.join(HERE, "samples", "altb")
MOBIUS_GAME = os.path.join(ROOT, "L2J_Mobius", "L2J_Mobius_CT_0_Interlude", "dist", "game")
MAX_BODY = 40 * 1024 * 1024

AREAS = {
    "panel": "Alt+B · Панель ГМа (боты)",
    "market": "Alt+B · Рынок",
    "clans": "Alt+B · Кланы",
    "siege": "Alt+B · Осада (отладка)",
    "craftlab": "Alt+B · Лаборатория крафта",
    "routes": "Отладчик маршрутов",
    "other": "Прочие окна модуля",
}
SHIFT_CLICK = {"charinfo.htm": "игрок", "npcinfo.htm": "NPC / моб", "doorinfo.htm": "дверь"}
MENU_NUMBER = {"": "main", "1": "main", "2": "game", "3": "effects", "4": "server", "5": "mods", "6": "char", "7": "gm"}
MIME = {".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8", ".css": "text/css; charset=utf-8",
        ".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".gif": "image/gif", ".webp": "image/webp",
        ".bmp": "image/bmp", ".json": "application/json; charset=utf-8", ".txt": "text/plain; charset=utf-8"}


def read_text(path):
    with io.open(path, encoding="utf-8", errors="replace") as handle:
        return handle.read()


def first_dir(*candidates):
    for candidate in candidates:
        if os.path.isdir(candidate):
            return candidate
    return None


def walk(folder, extensions):
    for base, dirs, names in os.walk(folder):
        dirs.sort()
        for name in sorted(names):
            if name.lower().endswith(extensions):
                full = os.path.join(base, name)
                yield full, os.path.relpath(full, folder).replace("\\", "/")


def html_title(text, fallback):
    found = re.search(r"<title>(.*?)</title>", text, re.I | re.S)
    return found.group(1).strip() if found and found.group(1).strip() else fallback


def sample_pages():
    pages = []
    if not os.path.isdir(SAMPLES):
        return pages
    for full, rel in walk(SAMPLES, (".htm", ".html")):
        text = read_text(full)
        meta = {}
        header = re.match(r"\s*<!--(.*?)-->", text, re.S)
        if header:
            for line in header.group(1).splitlines():
                key, colon, value = line.partition(":")
                if colon and key.strip().isalpha():
                    meta[key.strip().lower()] = value.strip()
            text = text[header.end():]
        area = rel.split("/")[0]
        pages.append({"id": "altb/" + rel, "title": meta.get("title") or rel, "group": AREAS.get(area, "Alt+B · " + area),
                      "window": "npc" if meta.get("window", "board").startswith("npc") else "board",
                      "source": meta.get("source", ""), "bypass": meta.get("bypass", ""), "desc": meta.get("desc", ""),
                      "html": text.strip()})
    return pages


def admin_pages():
    folder = first_dir(os.path.join(ROOT, "server", "game", "data", "html", "admin"), os.path.join(MOBIUS_GAME, "data", "html", "admin"))
    pages = []
    if not folder:
        return pages
    for full, rel in walk(folder, (".htm", ".html")):
        text = read_text(full)
        parts = rel.split("/")
        name = parts[-1]
        if len(parts) > 1:
            group = "//admin · " + parts[0]
        elif name in SHIFT_CLICK:
            group = "Shift+клик (окна ГМа)"
        elif name.endswith("_menu.htm"):
            group = "//admin · Главные вкладки"
        else:
            group = "//admin · Страницы"
        title = html_title(text, name)
        if name in SHIFT_CLICK:
            title = "Shift+клик: " + SHIFT_CLICK[name] + " - " + title
        pages.append({"id": "admin/" + rel, "title": title, "group": group, "window": "npc",
                      "source": os.path.relpath(full, ROOT).replace("\\", "/"), "bypass": "", "desc": "", "html": text})
    return pages


def folder_pages(folder, prefix, group, window):
    pages = []
    if not os.path.isdir(folder):
        return pages
    for full, rel in walk(folder, (".htm", ".html")):
        text = read_text(full)
        parts = rel.split("/")
        pages.append({"id": prefix + "/" + rel, "title": html_title(text, rel), "group": group + (" · " + parts[0] if len(parts) > 1 else ""),
                      "window": window, "source": os.path.relpath(full, ROOT).replace("\\", "/"), "bypass": "", "desc": "", "html": text})
    return pages


def admin_commands(known):
    """admin command -> the page it shows. Exact for the menu tabs; a guess where a handler names one page only."""
    commands = {}
    for number, name in MENU_NUMBER.items():
        commands["admin_admin" + number] = {"page": "admin/" + name + "_menu.htm", "guess": False}
    folder = first_dir(os.path.join(ROOT, "server", "game", "data", "scripts", "handlers", "chat", "commands", "admin"),
                       os.path.join(MOBIUS_GAME, "data", "scripts", "handlers", "chat", "commands", "admin"))
    if folder:
        for full, _ in walk(folder, (".java",)):
            text = read_text(full)
            names = set(re.findall(r'"(admin_\w+)"', text))
            shown = set(re.sub(r"^.*html/admin/", "", page) for page in re.findall(r'"([\w/\-.]+\.htm)"', text))
            shown = set("admin/" + page for page in shown if "admin/" + page in known)
            if len(shown) == 1:
                page = shown.pop()
                for name in names:
                    commands.setdefault(name, {"page": page, "guess": True})
    return commands


def library():
    pages = sample_pages() + admin_pages()
    pages += folder_pages(os.path.join(ROOT, "server", "game", "data", "html", "CommunityBoard"), "cb", "Alt+B · Доска игрока (датапак)", "board")
    pages += folder_pages(os.path.join(ROOT, "src", "datapack", "html"), "dp", "Окна NPC (оверлей проекта)", "npc")
    order = list(AREAS.values()) + ["//admin · Главные вкладки", "Shift+клик (окна ГМа)", "//admin · Страницы"]
    pages.sort(key=lambda page: order.index(page["group"]) if page["group"] in order else len(order))
    known = set(page["id"] for page in pages)
    return {"pages": pages, "commands": admin_commands(known)}


def safe_name(name):
    name = re.sub(r"[^A-Za-z0-9._-]+", "_", os.path.basename(name or "ref"))[-60:]
    return name or "ref"


def write_atomic(path, data):
    temp = path + ".tmp"
    with open(temp, "wb") as handle:
        handle.write(data)
    os.replace(temp, path)


class Handler(BaseHTTPRequestHandler):
    server_version = "PanelEditor/1"

    def log_message(self, pattern, *args):
        pass

    def send(self, code, body, mime="application/json; charset=utf-8"):
        if not isinstance(body, bytes):
            body = json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def file(self, folder, name):
        full = os.path.normpath(os.path.join(folder, name))
        if not full.startswith(os.path.normpath(folder) + os.sep) or not os.path.isfile(full):
            return self.send(404, {"error": "not found"})
        with open(full, "rb") as handle:
            self.send(200, handle.read(), MIME.get(os.path.splitext(full)[1].lower(), "application/octet-stream"))

    def do_GET(self):
        path = unquote(urlparse(self.path).path)
        if path == "/api/library":
            return self.send(200, library())
        if path == "/api/work":
            saved = os.path.join(WORK, "panels.json")
            return self.send(200, read_text(saved).encode("utf-8") if os.path.isfile(saved) else {})
        if path.startswith("/refs/"):
            return self.file(REFS, path[6:])
        return self.file(WEB, "index.html" if path == "/" else path.lstrip("/"))

    def do_POST(self):
        # The header keeps other web pages in the browser from writing here (they cannot send it cross-origin).
        if self.headers.get("X-PanelEditor") != "1":
            return self.send(403, {"error": "forbidden"})
        length = int(self.headers.get("Content-Length") or 0)
        if length > MAX_BODY:
            return self.send(413, {"error": "too large"})
        body = self.rfile.read(length)
        url = urlparse(self.path)
        os.makedirs(REFS, exist_ok=True)
        if url.path == "/api/work":
            data = json.loads(body.decode("utf-8"))
            summary = data.pop("summary", "")
            saved = os.path.join(WORK, "panels.json")
            if os.path.isfile(saved):
                os.replace(saved, os.path.join(WORK, "panels.bak.json"))
            write_atomic(saved, json.dumps(data, ensure_ascii=False, indent=1).encode("utf-8"))
            write_atomic(os.path.join(WORK, "summary.txt"), summary.replace("\r\n", "\n").replace("\n", "\r\n").encode("utf-8"))
            return self.send(200, {"ok": True, "time": time.strftime("%H:%M:%S")})
        if url.path == "/api/ref":
            name = safe_name(parse_qs(url.query).get("name", ["ref.png"])[0])
            if os.path.splitext(name)[1].lower() not in (".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp"):
                return self.send(400, {"error": "pictures only"})
            name = time.strftime("%m%d_%H%M%S_") + name
            write_atomic(os.path.join(REFS, name), body)
            return self.send(200, {"file": name})
        if url.path == "/api/ref/delete":
            name = safe_name(json.loads(body.decode("utf-8")).get("file", ""))
            full = os.path.join(REFS, name)
            if os.path.isfile(full):
                os.remove(full)
            return self.send(200, {"ok": True})
        return self.send(404, {"error": "not found"})


def main():
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8790
    os.makedirs(REFS, exist_ok=True)
    found = library()
    print("Panel editor: http://127.0.0.1:%d/   pages in the library: %d   (Ctrl+C to stop)" % (port, len(found["pages"])))
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()


if __name__ == "__main__":
    main()
