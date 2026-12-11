"""
kb_zone_names.py - named areas of the world from the game client (client\\system\\zonename-e.dat) for the map editor.

The client shows a zone name on screen when the player crosses into it; zonename-e.dat is the table behind it. This script
decodes the table and writes kb/zone_names.json for the "Areas" layer of the road map editor:

  territories  the territory banners (Talking Island, Gludio Territory, ...) - no geometry (map tile 0_0)
  regions      every row with a map tile (towns included - a town is a named area too): id, name, tile, z range, priority
  towns        rows with a minimap texture: world point and span of the minimap, texture, pixel anchor

Usage (Python 3.8+, standard library only):
  python kb/tools/kb_zone_names.py --client client --out kb

Format of zonename-e.dat (Lineage2Ver413, decoded by kb_client.decode_ver413; every row checked on the user's client):
  u32 count, then count rows:
    u32 id, u32 priority (207..255; territory rows have priority == id), u32 tileX, u32 tileY, f32 zTop, f32 zBottom,
    ascf name, 6 x i32 block, f32 scale, ascf texture
  then the SafePackage tail (<= 16 bytes).
  Territory rows: tileX == tileY == 0. Rows with a texture: block = [px, py, worldX, worldY, 1024, 1024], scale 0.05
  (span 1024 / scale units); other rows: block = six -1, scale 0.0, empty texture.
  Map tile -> world: worldX = (tileX - 20) * 32768; worldY = (tileY - 18) * 32768; a tile is 32768 units wide.

The output carries no time stamp: the same client file gives the same bytes; a changed source shows in _meta.sha1.
"""

import argparse
import hashlib
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kb_client import read_dat  # noqa: E402

DAT_NAME = "zonename-e.dat"
SOURCE = "client/system/" + DAT_NAME
WORLD = "worldX = (tileX - 20) * 32768; worldY = (tileY - 18) * 32768; tile span 32768"


# ---------------------------------------------------------------------------------------------- reading

def read_rows(system_dir):
	"""All rows of zonename-e.dat in file order, raw values. Raises ValueError when the table does not end where expected."""
	r = read_dat(system_dir, DAT_NAME)
	count = r.u32()
	rows = []
	for _ in range(count):
		row = {}
		row["id"] = r.u32()
		row["pri"] = r.u32()
		row["tile_x"] = r.u32()
		row["tile_y"] = r.u32()
		row["z_top"] = r.f32()
		row["z_bottom"] = r.f32()
		row["name"] = r.ascf()
		row["block"] = [r.i32() for _ in range(6)]
		row["scale"] = r.f32()
		row["tex"] = r.ascf()
		rows.append(row)
	if not r.done():
		raise ValueError("%s: %d bytes left after %d rows" % (DAT_NAME, len(r.b) - r.p, count))
	return rows


def clean_name(name):
	"""Only runs of spaces are collapsed ("Town  of Goddard" -> "Town of Goddard")."""
	return re.sub(r" {2,}", " ", name)


def is_territory(row):
	return row["tile_x"] == 0 and row["tile_y"] == 0


# ---------------------------------------------------------------------------------------------- building

def build_tables(rows):
	"""(territories, regions, towns) records of zone_names.json from the raw rows."""
	territories, regions, towns = [], [], []
	for row in rows:
		name = clean_name(row["name"])
		if is_territory(row):
			territories.append({"id": row["id"], "name": name})
			continue
		regions.append({"id": row["id"], "name": name, "tile": [row["tile_x"], row["tile_y"]],
			"zTop": int(round(row["z_top"])), "zBottom": int(round(row["z_bottom"])), "pri": row["pri"]})
		if row["tex"]:
			b = row["block"]
			towns.append({"id": row["id"], "name": name, "tile": [row["tile_x"], row["tile_y"]], "x": b[2], "y": b[3],
				"size": int(round(1024 / row["scale"])), "tex": row["tex"], "px": b[0], "py": b[1]})
	return territories, regions, towns


def write_tables(path, meta, tables):
	"""One record per line like kb_common.write_json, several lists in the given order; LF line ends."""
	with open(path, "w", encoding="utf-8", newline="\n") as f:
		f.write("{\n\"_meta\": ")
		f.write(json.dumps(meta, ensure_ascii=False, separators=(",", ":")))
		for key, records in tables:
			f.write(",\n\"%s\": [\n" % key)
			for i, rec in enumerate(records):
				f.write(json.dumps(rec, ensure_ascii=False, separators=(",", ":")))
				f.write(",\n" if i < len(records) - 1 else "\n")
			f.write("]")
		f.write("\n}\n")
	return path


def build(client_dir, out_dir):
	system_dir = os.path.join(client_dir, "system")
	with open(os.path.join(system_dir, DAT_NAME), "rb") as f:
		sha1 = hashlib.sha1(f.read()).hexdigest()
	rows = read_rows(system_dir)
	territories, regions, towns = build_tables(rows)
	meta = {"source": SOURCE, "sha1": sha1, "world": WORLD, "rows": len(rows)}
	path = write_tables(os.path.join(out_dir, "zone_names.json"), meta,
		[("territories", territories), ("regions", regions), ("towns", towns)])
	return [
		"rows: %d" % len(rows),
		"territories: %d" % len(territories),
		"towns: %d" % len(towns),
		"regions: %d" % len(regions),
		"written: %s" % path,
		"OK",
	]


def main():
	ap = argparse.ArgumentParser(description=__doc__.strip().split("\n\n")[0])
	ap.add_argument("--client", default="client", help="client folder (with system\\zonename-e.dat)")
	ap.add_argument("--out", default="kb", help="output folder for zone_names.json")
	a = ap.parse_args()
	for line in build(a.client, a.out):
		print(line)


if __name__ == "__main__":
	main()
