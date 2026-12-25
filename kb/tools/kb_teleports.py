#!/usr/bin/env python3
"""World teleports for the bots' journey planner (ARCHITECTURE 17c).

Reads the datapack teleporter lists (teleporters/town, teleporters/others incl. IvoryTower) and the NPC spawns of
kb/npcs.json, writes kb/teleports.json:

  {"teleporters": [{"npc": 30427, "name": "Siff", "x": .., "y": .., "z": .., "town": -1,
                    "dests": [{"name": "TI Dungeon outside -> inside", "x": .., "y": .., "z": .., "fee": 0,
                               "list": "OTHER", "index": 0}]}]}

Usable by an ordinary player only: NORMAL and OTHER lists paid in adena (or free). Left out: noblesse lists,
Seven Signs dungeon gatekeepers (period / registration rules), castle / clan hall / doorman teleports (owners only),
Ketra / Varka teleporters (alliance only), custom NPCs without a spawn.
"town" = index of the same gatekeeper in kb/travel.json (-1 if he is not a town gatekeeper there).

Usage: python kb_teleports.py --datapack kb/source/datapack.zip --kb kb --out kb
"""
import argparse
import json
import os
import re
import sys
import zipfile
import xml.etree.ElementTree as ET

ADENA = 57
LISTS = ("NORMAL", "OTHER")
SKIP_FILES = ("Ketra.xml", "Varka.xml")
SKIP_NPCS = {50009, 900103}  # custom: GM teleporter and the start folk, no spawn in the world
# ADR-0120: teleports of a script, not of a teleporter list: npc -> (places, highest level let in).
# Mozella, the only way into the Cruma Tower - scripts/ai/areas/CrumaTower/CrumaTower.java (MAX_LEVEL, TELEPORT_LOC1).
SCRIPT_LISTS = {30483: ([("Cruma Tower Entrance -> Cruma Tower 1st floor", 17776, 113968, -11671, 0)], 55)}
COMMENT = re.compile(r"<location\b([^>]*)/>\s*<!--(.*?)-->")
# Datapack shorthands -> the names players use.
ALIASES = {"TI Dungeon": "Elven Ruins", "Cruma level": "Cruma Tower level"}


def label_of(name):
    """'TI Dungeon outside -> inside' -> 'Elven Ruins inside'; 'Cruma Tower 1st floor -> Cruma Tower Entrance' -> 'Cruma Tower Entrance'."""
    if "->" in name:
        left, right = [p.strip() for p in name.split("->", 1)]
        if len(right.split()) < 2:
            right = " ".join(left.split()[:-1] + [right])
        name = right
    for short, full in ALIASES.items():
        if name.startswith(short):
            name = full + name[len(short):]
    return name


def location_comments(text):
    """Comments after <location .../> lines: the only name OTHER teleports have ('TI Dungeon outside -> inside')."""
    out = {}
    for attrs, comment in COMMENT.findall(text):
        xyz = tuple(re.search(r'\b%s="(-?\d+)"' % k, attrs).group(1) for k in ("x", "y", "z"))
        out[xyz] = comment.strip()
    return out


def read_lists(zf, names):
    """npc id -> list of (list type, index in the list, name, x, y, z, fee)."""
    result = {}
    for name in names:
        text = zf.read(name).decode("utf-8")
        comments = location_comments(text)
        root = ET.fromstring(text)
        for npc in root.iter("npc"):
            npc_id = int(npc.get("id"))
            dests = result.setdefault(npc_id, [])
            for tp in npc.iter("teleport"):
                kind = tp.get("type", "NORMAL")
                if kind not in LISTS:
                    continue
                for index, loc in enumerate(tp.iter("location")):
                    fee_id = int(loc.get("feeId", ADENA))
                    fee = int(loc.get("feeCount", 0))
                    if (fee > 0) and (fee_id != ADENA):
                        continue
                    x, y, z = loc.get("x"), loc.get("y"), loc.get("z")
                    label = loc.get("name") or comments.get((x, y, z)) or ""
                    dests.append({"name": label, "label": label_of(label), "x": int(x), "y": int(y), "z": int(z), "fee": fee, "list": kind, "index": index})
    return result


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--datapack", required=True)
    ap.add_argument("--kb", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()

    with open(os.path.join(a.kb, "npcs.json"), encoding="utf-8") as f:
        raw = json.load(f)
    npcs = raw if isinstance(raw, list) else raw.get("npcs", [])
    by_id = {n["id"]: n for n in npcs}
    with open(os.path.join(a.kb, "travel.json"), encoding="utf-8") as f:
        towns = json.load(f)["towns"]
    town_of = {t["gk"]: i for i, t in enumerate(towns)}

    zf = zipfile.ZipFile(a.datapack)
    files = [n for n in zf.namelist() if re.search(r"teleporters/(town|others)/.*\.xml$", n) and os.path.basename(n) not in SKIP_FILES]
    lists = read_lists(zf, files)
    for npc_id, (places, _) in SCRIPT_LISTS.items():
        lists.setdefault(npc_id, []).extend({"name": n, "label": label_of(n), "x": x, "y": y, "z": z, "fee": fee, "list": "OTHER", "index": i}
                                            for i, (n, x, y, z, fee) in enumerate(places))

    out = []
    skipped = []
    for npc_id, dests in sorted(lists.items()):
        npc = by_id.get(npc_id)
        if (npc_id in SKIP_NPCS) or (npc is None) or not npc.get("spawns") or not dests:
            skipped.append(npc_id)
            continue
        # One entry per destination point (the same place is in NORMAL and OTHER of the Ivory Tower lifts).
        seen = set()
        unique = []
        for d in dests:
            key = (d["x"], d["y"], d["z"])
            if key in seen:
                continue
            seen.add(key)
            unique.append(d)
        for sp in npc["spawns"]:
            entry = {"npc": npc_id, "name": npc["name"], "x": sp["x"], "y": sp["y"], "z": sp["z"],
                     "town": town_of.get(npc_id, -1), "region": npc.get("region") or "", "dests": unique}
            if npc_id in SCRIPT_LISTS:
                entry["max_level"] = SCRIPT_LISTS[npc_id][1]
            out.append(entry)
    os.makedirs(a.out, exist_ok=True)
    with open(os.path.join(a.out, "teleports.json"), "w", encoding="utf-8") as f:
        json.dump({"teleporters": out}, f, ensure_ascii=False, separators=(",", ":"))
    total = sum(len(t["dests"]) for t in out)
    missing = [t for t in towns if t["gk"] not in {o["npc"] for o in out}]
    print("teleports.json: %d teleporters, %d destinations, skipped npcs %s, town gatekeepers missing %d" % (len(out), total, skipped, len(missing)))
    return 0 if not missing else 1


if __name__ == "__main__":
    sys.exit(main())
