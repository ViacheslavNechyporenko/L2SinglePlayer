"""
kb_quest_plan.py - quest plan for the bots (R3): kb/quest_plan.json.

Joins three sources, nothing typed by hand:
  * kb/quest_journal.json (client questname-e): steps by cond - what to do, target name + point, items with counts;
  * kb/quests.json (datapack scripts): start/talk/kill NPCs, quest item -> monsters (collect.from_npcs), rewards, levels;
  * datapack scripts (kb/source/datapack.zip): onEvent labels that change the quest (accept / give / take...) and the
    village master class-change scripts (from class -> to class, level, proof items, bypass event, master NPCs).
Spawns come from kb/npcs.json. The bot engine (AiQuest.java) walks the NPC dialog itself (links of the quest's HTML);
"events" only tell it which links matter.

Usage: python kb_quest_plan.py --kb kb --src kb/source/datapack.zip --out kb
Writes kb/quest_plan.json and kb/build_quest_plan.log.
"""

import argparse
import json
import math
import re
import sys
import zipfile
from collections import defaultdict, Counter
from datetime import datetime, timezone

sys.path.insert(0, __file__.rsplit("/", 1)[0] if "/" in __file__ else ".")
from kb_common import PLAYER_CLASS, CLASS_BY_ID, strip_java_comments  # noqa: E402

# Quests that are mini-games / need things a bot does not do (quiz answers, fishing, pets, weddings, dice).
# Matched against the CamelCase script name, case-sensitive (Q00403_PathOfTheRogue must not match "Hero").
SKIP_SCRIPTS = re.compile(r"GetAPet|LittleWing|StolenDignity|AGameOfCards|WarehouseKeepersPastime|ChestCaught|SpecialBait|Fishing|Wedding|BirthdayParty|Saga|Tutorial|Ketra|Varka|Clan|Alliance(?!Of)")
# Core 07.11c: quests a bot cannot start, checked in the datapack scripts (onTalk, State.CREATED) - every bot walked there and was
# refused (07.11 run: 36 of 68 quests given up). AiQuest also learns new ones at run time (2 bots refused -> nobody tries for 24 h).
NOT_FOR_BOTS = {
	118: "To Lead and Be Led: needs a clan academy member with a sponsor (getPledgeType() == -1 && getSponsor() > 0)",
	123: "The Leader and the Follower: needs a clan academy member with a sponsor (getPledgeType() == -1 && getSponsor() > 0)",
	333: "Hunt of the Black Lion: needs the Black Lion Mark (item 1369) that no other quest script gives",
	505: "Blood Offering: Seven Signs festival / rift helper, no quest steps; the festival guide teleports the player away",
	# Core 18.11 (18.11 run: 36 % of the bots' time on quests, 5 handed in): two plans that eat hours and never finish.
	115: "The Other Side of Truth: cond 7 needs Sculpture 32021 (link Sculpture-04.htm) THEN a different sculpture (32077, link Sculpture-04a.htm); the plan has one talk step - 30 bots took it, 0 done, 19 % of all bot time",
	371: "Shriek of Ghosts: its monsters (20818 / 20820 / 20824) live on the upper floors of the Tower of Insolence (z -592 .. 988); bots stood at the ground floor (z -5096) at 2D distance 83 from the spot - 10 % of all bot time, 0 urns",
	# Core 07.12b (user quiz 07.12): closed for the bots for now.
	344: "TEMPORARY (owner quiz 07.12): 1000 years, the End of Lamentation - 33 bots took it in one night, 32 gave it up 3 s later; no road from Gilmore (Dragon Valley) to the quest monsters; open again when the quests are reworked",
}
ACTION_CALLS = re.compile(r"\b(startQuest|setCond|giveItems|takeItems|exitQuest|giveAdena|addExpAndSp|rewardItems|giveItemRandomly|setPlayerClass|setMemoState|set\()")
# Core 07.11d: calls that change the player or the world. A quest whose onTalk does any of them in the State.CREATED branch (or outside
# a State switch) must not be asked "would you give it to me?" by a dry run (AiQuest.offered) - "probe": false; the bot learns by walking.
PROBE_UNSAFE = re.compile(r"\b(startQuest|setCond|giveItems|takeItems|exitQuest|giveAdena|addExpAndSp|rewardItems|giveItemRandomly|setPlayerClass|setMemoState|teleToLocation|setState|addSpawn|startQuestTimer|showOnScreenMsg)\b|\.set\(")
# Core 16.11: onKill drops that need an item = the monster's id - N (Q105 Skirmish with the Orcs: Kendell's order 1836 -> Uoph 27059 only).
KILL_ITEM_OFFSET = re.compile(r"hasQuestItems\(\s*\w+\s*,\s*npc\.getId\(\)\s*-\s*(\d+)\s*\)")
STEP_TALK_MIN = 3.0      # minutes for a talk step (walk inside a town / to the next one)
ITEM_MIN = 0.6           # minutes per quest item to collect (a kill ~25 s, drop chance ~70%)
KILL_MIN = 0.45          # minutes per kill of a kill-count step


def dist(a, b):
	return math.hypot(a[0] - b[0], a[1] - b[1])


def load(path):
	with open(path, encoding="utf-8") as f:
		return json.load(f)


def spawns_of(npc):
	return [(s["x"], s["y"], s["z"], s.get("count", 1)) for s in npc.get("spawns", [])]


def norm_name(s):
	s = re.sub(r"[^a-z ]", " ", (s or "").lower())
	return " ".join(w for w in s.split() if w not in {"the", "of", "and"})


class Builder:
	def __init__(self, kb, src):
		self.log = []
		self.quests = {q["id"]: q for q in load(f"{kb}/quests.json")["quests"]}
		self.journal = {q["id"]: q for q in load(f"{kb}/quest_journal.json")["quests"]}
		self.npcs = {n["id"]: n for n in load(f"{kb}/npcs.json")["npcs"]}
		self.items = {i["id"]: i for i in load(f"{kb}/items.json")["items"]}
		# Core 16.11d: the resource / recipe quests (kb_craft_quests.py) - their hunt is open: the engine hunts up to the reward's price.
		try:
			self.craft_ids = {c["id"] for c in load(f"{kb}/craft_quests.json")["quests"]}
		except (OSError, KeyError, ValueError):
			self.craft_ids = set()
		self.mob_by_name = defaultdict(list)
		for n in self.npcs.values():
			if n.get("type") in ("Monster", "RaidBoss", "Chest"):
				self.mob_by_name[norm_name(n["name"])].append(n)
		self.zip = zipfile.ZipFile(src)
		self.names = self.zip.namelist()
		self.root = self._root()

	def _root(self):
		for n in self.names:
			m = re.match(r"(.*?)scripts/quests/", n)
			if m:
				return m.group(1)
		return ""

	def read(self, rel):
		return self.zip.read(self.root + rel).decode("utf-8", "replace")

	def java_of(self, script_dir):
		files = [n for n in self.names if n.startswith(self.root + script_dir + "/") and n.endswith(".java")]
		return "\n".join(strip_java_comments(self.zip.read(n).decode("utf-8", "replace")) for n in files)

	# ------------------------------------------------------------ start probe (Core 07.11d)
	@staticmethod
	def probe_safe(src):
		"""True if onTalk shows the start page without side effects for a new player (State.CREATED branch only reads)."""
		m = re.search(r"\bonTalk\s*\(\s*Npc\s+\w+\s*,\s*Player\s+\w+[^)]*\)\s*\{", src)
		if not m:
			return False
		body = src[m.end():]
		end = re.search(r"\n\t@Override|\n\tpublic\s|\n\tprivate\s", body)
		body = body[:end.start()] if end else body
		c = re.search(r"case\s+State\.CREATED\s*:(.*?)(case\s+State\.STARTED|case\s+State\.COMPLETED|default\s*:)", body, re.S)
		if not c:
			return False
		return not PROBE_UNSAFE.search(body[:c.start()]) and not PROBE_UNSAFE.search(c.group(1))

	# ------------------------------------------------------------ Core 16.11: item -> monster of a hunt step
	@staticmethod
	def kill_picks(src):
		"""Monster -> the quest item it needs in the killer's bag (onKill: `case A: case B: { ... hasQuestItems(player, npc.getId() - N)`)."""
		m = re.search(r"\bonKill\s*\([^)]*\)\s*\{", src)
		if not m:
			return {}
		body = src[m.end():]
		end = re.search(r"\n\t@Override|\n\tpublic\s|\n\tprivate\s", body)
		body = body[:end.start()] if end else body
		consts = {k: int(v) for k, v in re.findall(r"\b([A-Z_][A-Z0-9_]*)\s*=\s*(\d+)\s*;", src)}
		out = {}
		for om in KILL_ITEM_OFFSET.finditer(body):
			off = int(om.group(1))
			head = body[:om.start()]
			labels = re.findall(r"case\s+([A-Z_][A-Z0-9_]*|\d+)\s*:", head[head.rfind("break;") + 1:])
			for lab in labels:
				mob = int(lab) if lab.isdigit() else consts.get(lab)
				if mob:
					out[mob] = mob - off
		return out

	# ------------------------------------------------------------ Core 16.11d: what the journal gets wrong (recipe quests)
	def script_fixes(self, qid, q, src, steps):
		"""1. The client journal writes a count as an unsigned -N (Q617 «1000 torches» 4294966296, Q169 «any» 4294967295): N; a resource /
		recipe quest of craft_quests.json - 1 (an open hunt: the engine hunts up to the price of its reward).
		2. A resource / recipe quest with talk steps only whose script drops a quest item in onKill (Q619: giveItemRandomly(RELICS) of a
		non-final constant - quests.json has no collect for it): one open hunt step of that item from the script's addKillId monsters."""
		for st in steps:
			for it in st.get("items", []):
				if it["count"] >= 1000000:
					n = 1 if qid in self.craft_ids else max(1, 4294967296 - it["count"])
					self.log.append(f"  quest {qid} cond {st['cond']}: {it['name']} count {it['count']} (journal unsigned) -> {n}" + (" (open hunt)" if qid in self.craft_ids else ""))
					it["count"] = n
		if (qid not in self.craft_ids) or not q.get("repeatable") or any(st["do"] == "hunt" for st in steps):
			return
		m = re.search(r"\bonKill\s*\([^)]*\)\s*\{", src)
		if not m:
			return
		body = src[m.end():]
		end = re.search(r"\n\t@Override|\n\tpublic\s|\n\tprivate\s", body)
		body = body[:end.start()] if end else body
		consts = {k: int(v) for k, v in re.findall(r"\b([A-Z_][A-Z0-9_]*)\s*=\s*(\d+)\s*;", src)}
		drop = re.search(r"giveItemRandomly\(\s*\w+\s*,\s*\w+\s*,\s*([A-Z_][A-Z0-9_]*|\d+)\s*,", body)
		if not drop:
			return
		item = int(drop.group(1)) if drop.group(1).isdigit() else consts.get(drop.group(1))
		if not item:
			return
		mobs = set()
		for a, b in re.findall(r"for\s*\(\s*int\s+\w+\s*=\s*(\d+)\s*;\s*\w+\s*<=\s*(\d+)\s*;[^)]*\)\s*\{[^}]*addKillId\(\s*\w+\s*\)", src):
			mobs.update(range(int(a), int(b) + 1))
		for args in re.findall(r"addKillId\(([\d,\s]+)\)", src):
			mobs.update(int(x) for x in re.findall(r"\d+", args))
		mobs = sorted(mm for mm in mobs if self.npcs.get(mm, {}).get("spawns"))
		if not mobs:
			return
		lv = [self.npcs[mm]["level"] for mm in mobs if self.npcs[mm].get("level")]
		name = self.items.get(item, {}).get("name", str(item))
		steps[:] = [{"cond": steps[0]["cond"] if steps else 1, "do": "hunt", "items": [{"id": item, "count": 1, "mobs": mobs, "name": name}],
					"spots": self.spots_for(mobs, None), "mob_levels": [min(lv), max(lv)] if lv else None, "title": (steps[0].get("title", "") if steps else "")}]
		self.log.append(f"  quest {qid}: hunt step from the script - {name} ({item}) of {len(mobs)} monsters with spawns (onKill drop, no journal count)")

	# ------------------------------------------------------------ script events
	def action_events(self, src):
		"""onEvent labels whose branch changes the quest (accept, give, take, finish)."""
		m = re.search(r"\bonEvent\s*\([^)]*\)\s*\{", src)
		if not m:
			return [], []
		body = src[m.end():]
		end = re.search(r"\n\t@Override|\n\tpublic\s+\w+\s+on(Talk|Kill|FirstTalk|Attack)", body)
		body = body[:end.start()] if end else body[:20000]
		labels = []
		for lm in re.finditer(r'case\s+"([^"]+)"\s*:|event\.equals(?:IgnoreCase)?\(\s*"([^"]+)"\s*\)|event\.startsWith\(\s*"([^"]+)"', body):
			labels.append((lm.start(), lm.group(1) or lm.group(2) or (lm.group(3) and lm.group(3) + "*")))
		actions, alls = [], []
		for i, (pos, label) in enumerate(labels):
			nxt = labels[i + 1][0] if i + 1 < len(labels) else len(body)
			chunk = body[pos:nxt]
			alls.append(label)
			if ACTION_CALLS.search(chunk):
				actions.append(label)
		# Labels sharing one block (case "a": case "b": { ... }) - the action belongs to all of them.
		return sorted(set(actions)), sorted(set(alls))

	# ------------------------------------------------------------ class change
	def class_changes(self):
		out = []
		vm = sorted({n[len(self.root):].split("/")[2] for n in self.names if n.startswith(self.root + "scripts/village_master/") and n.endswith(".java")})
		for d in vm:
			if not re.search(r"Change[12]$", d):
				continue
			tier = int(d[-1])
			src = self.java_of("scripts/village_master/" + d)
			consts = {k: int(v) for k, v in re.findall(r"\b(?:static\s+)?(?:final\s+)?int\s+(\w+)\s*=\s*(\d+)\s*;", src)}
			npcs = []
			am = re.search(r"int\[\]\s*NPCS\s*=\s*\{([^}]*)\}", src)
			if am:
				npcs = [int(x) for x in re.findall(r"\d{5}", am.group(1))]
			if not npcs:
				for cm in re.finditer(r"add(?:Start|Talk)Npc\(([^)]*)\)|addTalkId\(([^)]*)\)", src):
					npcs += [int(x) for x in re.findall(r"\d{5}", cm.group(0))]
			npcs = sorted(set(npcs))
			masters = []
			for nid in npcs:
				n = self.npcs.get(nid)
				if n and n.get("spawns"):
					s = n["spawns"][0]
					masters.append({"npc": nid, "name": n["name"], "xyz": [s["x"], s["y"], s["z"]], "region": n.get("region")})
			rows = []
			# Style 1: else if ((classId == X) && (player.getPlayerClass() == PlayerClass.Y)) { ... hasQuestItems(player, A, B) ... }
			for bm in re.finditer(r"\(classId\s*==\s*(\w+)\)\s*&&\s*\(player\.getPlayerClass\(\)\s*==\s*PlayerClass\.(\w+)\)", src):
				to = consts.get(bm.group(1))
				frm = PLAYER_CLASS.get(bm.group(2), (None,))[0]
				block = src[bm.end():bm.end() + 1500]
				nb = re.search(r"\(classId\s*==", block)
				block = block[:nb.start()] if nb else block
				lv = re.search(r"getLevel\(\)\s*<\s*(\d+)", block)
				hq = re.search(r"hasQuestItems\(player,\s*([^)]*)\)", block)
				items = [consts.get(x.strip()) for x in hq.group(1).split(",")] if hq else []
				if to is None or frm is None or not items or None in items:
					self.log.append(f"  class change {d}: cannot read block {bm.group(0)}")
					continue
				ev = str(to)
				if not re.search(r'case\s+"%s"\s*:' % ev, src):
					self.log.append(f"  class change {d}: no case \"{ev}\" in onEvent - skipped")
					continue
				rows.append((frm, to, int(lv.group(1)) if lv else 20 * tier, items, ev))
			# Style 2: CLASSES = { { to, from, s1, s2, s3, s4, ITEM... }, ... } and the event is the row index.
			tm = re.search(r"int\[\]\[\]\s*CLASSES\s*=\s*\{(.*?)\};", src, re.S)
			if tm and "Integer.parseInt(event)" in src:
				for i, row in enumerate(re.findall(r"\{([^{}]*)\}", tm.group(1))):
					parts = [p.strip() for p in row.split(",") if p.strip()]
					try:
						to, frm = int(parts[0]), int(parts[1])
					except ValueError:
						continue
					items = [consts.get(p) if not p.isdigit() else None for p in parts[6:]]
					if not items or None in items:
						self.log.append(f"  class change {d}: row {i} items unreadable {parts[6:]}")
						continue
					rows.append((frm, to, 20 * tier, items, str(i)))
			for frm, to, lv, items, ev in rows:
				out.append({"from": frm, "to": to, "from_name": CLASS_BY_ID[frm][0], "to_name": CLASS_BY_ID[to][0], "tier": tier, "level": lv,
							"items": items, "item_names": [self.items.get(i, {}).get("name", "?") for i in items],
							"script": d, "event": ev, "masters": masters})
		return out

	# ------------------------------------------------------------ steps
	def resolve_npc(self, q, j, target, xyz):
		"""NPC of the quest named in a journal target ("Gatekeeper Roxxy") or standing at its point."""
		cands = {}
		for n in q.get("start_npcs", []) + q.get("talk_npcs", []):
			cands[n["id"]] = n
		if j.get("start_npc"):
			cands.setdefault(j["start_npc"], {"id": j["start_npc"]})
		tn = norm_name(target)
		best = None
		for nid in cands:
			npc = self.npcs.get(nid)
			if not npc:
				continue
			nn = norm_name(npc["name"])
			if nn and (tn.endswith(nn) or (" " + nn + " ") in (" " + tn + " ")):
				best = npc
				break
		if best is None and xyz:
			near = []
			for nid in cands:
				npc = self.npcs.get(nid)
				for s in (npc or {}).get("spawns", []):
					d = dist(xyz, (s["x"], s["y"]))
					if d < 1500:
						near.append((d, npc))
			if near:
				best = min(near, key=lambda t: t[0])[1]
		return best

	def hunted_names(self, text, xyz):
		"""Monsters listed in a journal step ("monsters to be hunted - Omen Beast, Tainted Zombies and ...") -> npc ids."""
		m = re.search(r"monsters? to (?:be )?hunt(?:ed)?\s*[-:]\s*(.+)", text, re.I)
		if not m:
			return []
		names = [x.strip(" .") for x in re.split(r",|\band\b", m.group(1).split("\n")[0]) if x.strip(" .")]
		out = []
		for nm in names:
			key = norm_name(nm)
			cands = [n for n in self.mob_by_name.get(key, []) if n.get("spawns")]
			if not cands and key.endswith("s"):
				cands = [n for n in self.mob_by_name.get(key[:-1], []) + self.mob_by_name.get(key[:-2] if key.endswith("es") else "", []) if n.get("spawns")]
			if not cands and key.endswith("i"):
				cands = [n for n in self.mob_by_name.get(key[:-1] + "us", []) if n.get("spawns")]
			if cands and xyz:
				cands.sort(key=lambda n: min(dist((p["x"], p["y"]), xyz) for p in n["spawns"]))
			if cands:
				out.append(cands[0]["id"])
		return sorted(set(out))

	def quest_npcs(self, q, j):
		"""All NPCs of the quest with a spawn: the engine asks them when a step has no known target or talking did nothing."""
		out, seen = [], set()
		for n in q.get("start_npcs", []) + q.get("talk_npcs", []):
			npc = self.npcs.get(n["id"])
			if npc and npc.get("spawns") and n["id"] not in seen:
				seen.add(n["id"])
				s = npc["spawns"][0]
				out.append([n["id"], s["x"], s["y"], s["z"]])
		return out

	def mentioned_npc(self, q, j, text):
		"""A quest NPC whose name the step text mentions (the journal target was empty)."""
		low = " " + norm_name(text) + " "
		for n in q.get("talk_npcs", []) + q.get("start_npcs", []):
			npc = self.npcs.get(n["id"])
			if npc and (" " + norm_name(npc["name"]) + " ") in low:
				return npc
		return None

	def spawners_of(self, q, spawned, xyz):
		"""Kill-registered monsters of the quest (with spawns) whose script spawns one of {@code spawned} (addSpawn)."""
		try:
			src = self.java_of(q["script"])
		except Exception:
			src = ""
		if "addSpawn" not in src:
			return []
		consts = {name: int(val) for name, val in re.findall(r"\b([A-Z_][A-Z0-9_]*)\s*=\s*(\d{4,6})\s*;", src)}
		spawned_ids = set()
		for arg in re.findall(r"addSpawn\(\s*([A-Za-z_0-9]+)", src):
			spawned_ids.add(int(arg) if arg.isdigit() else consts.get(arg, -1))
		if not spawned_ids & set(spawned):
			return []
		out = []
		for k in q.get("kill_npcs", []):
			m = k["id"]
			npc = self.npcs.get(m)
			if m in spawned or not npc or not npc.get("spawns"):
				continue
			if xyz and not any(dist((p["x"], p["y"]), xyz) < 20000 for p in npc["spawns"]):
				continue
			out.append(m)
		return sorted(out)

	def spots_for(self, mobs, xyz):
		"""Up to 6 spawn points of the monsters, nearest to the journal point first (or the biggest groups)."""
		pts = []
		for m in mobs:
			npc = self.npcs.get(m)
			for s in (npc or {}).get("spawns", []):
				pts.append((s["x"], s["y"], s["z"], s.get("count", 1)))
		if not pts:
			return []
		if xyz:
			near = [p for p in pts if dist(p, xyz) < 15000]
			pts = sorted(near or pts, key=lambda p: dist(p, xyz))
		else:
			pts = sorted(pts, key=lambda p: -p[3])
		out = []
		for p in pts:
			if all(dist(p, o) > 1200 for o in out):
				out.append(p)
			if len(out) >= 6:
				break
		return [list(p) for p in out]

	def build_quest(self, qid):
		q, j = self.quests.get(qid), self.journal.get(qid)
		if not q or not j or not j.get("on_server"):
			return None, "no script or journal"
		script = q["script"].rsplit("/", 1)[-1]
		if SKIP_SCRIPTS.search(script):
			return None, "mini-game / skipped kind"
		if qid in NOT_FOR_BOTS:
			return None, "not for bots: " + NOT_FOR_BOTS[qid]
		start = self.npcs.get(j.get("start_npc")) or (self.npcs.get(q["start_npcs"][0]["id"]) if q.get("start_npcs") else None)
		if not start or not start.get("spawns"):
			return None, "start NPC has no spawn"
		collect = {c["item"]: c for c in q.get("collect", [])}
		qitems = {i["id"] for i in q.get("quest_items", [])}
		kill_ids = [k["id"] for k in q.get("kill_npcs", [])]
		steps, problems = [], []
		jsteps = sorted(j["steps"], key=lambda s: s["cond"])
		for s in jsteps:
			step = {"cond": s["cond"]}
			xyz = s.get("xyz")
			text = s.get("text") or ""
			hunted = self.hunted_names(text, xyz)
			items = []
			for it in s.get("items") or []:
				c = collect.get(it["id"])
				mobs = (c or {}).get("from_npcs") or hunted
				info = self.items.get(it["id"], {})
				if mobs:
					items.append({"id": it["id"], "count": max(1, it.get("count", 1)), "mobs": mobs, "name": it["name"]})
				elif not info.get("quest", True) and it["id"] not in qitems:
					problems.append(f"cond {s['cond']}: bring {it['name']} ({it['id']}) - not a quest item, the bot must obtain it")
				# else: a quest item an NPC hands over in the dialog - nothing to hunt.
			if items:
				step["do"] = "hunt"
				step["items"] = items
				step["spots"] = self.spots_for(sorted({m for i in items for m in i["mobs"]}), xyz)
				if not step["spots"]:
					if not xyz:
						problems.append(f"cond {s['cond']}: monsters of the items have no spawn and the journal gives no place")
						continue
					# Monsters the quest script spawns itself (addSpawn) while the player hunts there.
					# R4-fix3: the bot must hunt the monsters whose kill makes the script spawn it (Q276: Kasha Bear 20479 ->
					# Kasha Bear Totem Spirit 27044) - their spots, not only the journal point (30.10: Jorka walked to an empty point).
					spawned = sorted({m for i in items for m in i["mobs"]})
					spawners = self.spawners_of(q, spawned, xyz)
					if spawners:
						for i in items:
							i["mobs"] = sorted(set(i["mobs"]) | set(spawners))
						step["spawned_by"] = spawners
						step["spots"] = self.spots_for(spawners, xyz)
						self.log.append(f"  quest {qid} cond {s['cond']}: {spawned} spawned by killing {spawners}")
					else:
						step["spots"] = [[xyz[0], xyz[1], xyz[2], 1]]
					step["quest_spawned"] = True
				lv = [self.npcs[m]["level"] for i in items for m in i["mobs"] if m in self.npcs and self.npcs[m].get("level")]
				step["mob_levels"] = [min(lv), max(lv)] if lv else None
				back = self.resolve_npc(q, j, s.get("target"), None)
				if back and back.get("spawns"):
					step["npc"] = back["id"]  # Journal names the NPC to bring the items to.
			else:
				npc = self.resolve_npc(q, j, s.get("target"), xyz) or self.mentioned_npc(q, j, text)
				kills = hunted or [m for m in kill_ids if xyz and any(dist((p["x"], p["y"]), xyz) < 12000 for p in self.npcs.get(m, {}).get("spawns", []))]
				if npc and npc.get("spawns"):
					sp = min(npc["spawns"], key=lambda p: dist((p["x"], p["y"]), xyz) if xyz else 0)
					step.update({"do": "talk", "npc": npc["id"], "npc_name": npc["name"], "xyz": [sp["x"], sp["y"], sp["z"]]})
				elif kills and xyz:
					step.update({"do": "kill", "mobs": kills, "spots": self.spots_for(kills, xyz)})
					lv = [self.npcs[m]["level"] for m in kills if self.npcs.get(m, {}).get("level")]
					step["mob_levels"] = [min(lv), max(lv)] if lv else None
				else:
					step["do"] = "ask"  # Unknown target: the engine asks the quest's NPCs, nearest first.
			step["title"] = s.get("title", "")
			steps.append(step)
		if sum(1 for st in steps if st["do"] == "ask") > max(1, len(steps) // 3):
			problems.append("too many steps without a known target")
		if not steps or problems:
			return None, "; ".join(problems) or "no steps"
		src = self.java_of(q["script"])
		# Core 16.11: a hunt step where each monster counts only with its own order item in the bag (Q105) - "picks" for the engine.
		picks = self.kill_picks(src)
		if picks:
			for st in steps:
				mobs = sorted({mm for i in st.get("items", []) for mm in i["mobs"]})
				if st["do"] == "hunt" and mobs and all(mm in picks and picks[mm] in qitems for mm in mobs):
					st["picks"] = [{"have": picks[mm], "mobs": [mm], "spots": self.spots_for([mm], None)} for mm in mobs]
					self.log.append(f"  quest {qid} cond {st['cond']}: monster by item {{{', '.join(f'{picks[mm]}: {mm}' for mm in mobs)}}}")
		self.script_fixes(qid, q, src, steps)
		actions, all_events = self.action_events(src)
		sp = start["spawns"][0]
		# Time estimate (minutes) and value (adena equivalent) for choosing.
		minutes = 0.0
		for st in steps:
			if st["do"] == "talk":
				minutes += STEP_TALK_MIN
			elif st["do"] == "hunt":
				minutes += sum(i["count"] for i in st["items"]) * ITEM_MIN + STEP_TALK_MIN
			else:
				minutes += 10 * KILL_MIN + STEP_TALK_MIN
		rw = q.get("rewards", {})
		items_value = sum(self.items.get(i["id"], {}).get("price", 0) * i.get("count", 1) for i in rw.get("items", []))
		classes = j.get("classes") or [c["id"] for c in q.get("classes", [])]
		races = sorted({CLASS_BY_ID[c][2] for c in classes if c in CLASS_BY_ID}) if classes else []
		rec = {
			"id": qid, "name": j["name"], "script": script, "min": j.get("min_level") or q.get("min_level") or 1,
			"max": j.get("max_level") or q.get("max_level"), "classes": classes, "races": races,
			"repeatable": bool(q.get("repeatable")),
			"start": {"npc": start["id"], "name": start["name"], "xyz": [sp["x"], sp["y"], sp["z"]], "region": start.get("region")},
			"steps": steps, "events": actions, "all_events": len(all_events),
			"reward": {"adena": rw.get("adena", 0), "exp": rw.get("exp", 0), "sp": rw.get("sp", 0),
						"items": [[i["id"], i.get("count", 1)] for i in rw.get("items", [])], "items_value": items_value},
			"quest_items": [i["id"] for i in q.get("quest_items", [])],
			"probe": self.probe_safe(src),
			"npcs": self.quest_npcs(q, j),
			"minutes": round(minutes, 1),
		}
		return rec, None

	def build(self):
		changes = self.class_changes()
		marks = defaultdict(list)  # proof item -> transitions needing it
		for c in changes:
			for it in c["items"]:
				marks[it].append(c)
		plan, skipped = [], Counter()
		reasons = {}
		for qid in sorted(self.journal):
			rec, why = self.build_quest(qid)
			if rec is None:
				skipped[why.split(":")[0].split(";")[0]] += 1
				reasons[qid] = why
				continue
			kinds = []
			gives = {i for i, _ in rec["reward"]["items"]}
			for it in gives:
				for c in marks.get(it, []):
					k = "prof%d" % c["tier"]
					if k not in kinds:
						kinds.append(k)
			if rec["min"] <= 15 and not kinds:
				kinds.append("newbie")
			if not kinds:
				kinds.append("level")
			rec["kind"] = kinds
			rec["gives_marks"] = sorted(i for i in gives if i in marks)
			plan.append(rec)
		# Which quest gives each proof item.
		by_mark = defaultdict(list)
		for rec in plan:
			for it in rec["gives_marks"]:
				by_mark[it].append(rec["id"])
		for c in changes:
			c["quests"] = {str(it): by_mark.get(it, []) for it in c["items"]}
			c["complete"] = all(by_mark.get(it) for it in c["items"])
		self.log.append(f"quests in journal {len(self.journal)}, in plan {len(plan)}, skipped {sum(skipped.values())}")
		for k, v in skipped.most_common():
			self.log.append(f"  skipped: {v:4d}  {k}")
		self.log.append(f"kinds: {Counter(k for r in plan for k in r['kind'])}")
		self.log.append(f"class changes: {len(changes)} (tier1 {sum(c['tier'] == 1 for c in changes)}, tier2 {sum(c['tier'] == 2 for c in changes)}), "
						f"with every proof quest in plan: {sum(c['complete'] for c in changes)}")
		for c in changes:
			if not c["complete"]:
				miss = [f"{self.items.get(int(i), {}).get('name', i)}" for i, qs in c["quests"].items() if not qs]
				self.log.append(f"  incomplete {c['from_name']} -> {c['to_name']}: no quest in plan for {miss}")
		self.reasons = reasons
		return plan, changes


def main():
	ap = argparse.ArgumentParser()
	ap.add_argument("--kb", required=True)
	ap.add_argument("--src", required=True)
	ap.add_argument("--out", required=True)
	a = ap.parse_args()
	b = Builder(a.kb, a.src)
	plan, changes = b.build()
	meta = {"generator": "kb/tools/kb_quest_plan.py", "built": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
			"source": "kb/quest_journal.json (client) + kb/quests.json + datapack scripts (onEvent labels, village_master)",
			"note": "steps by cond: talk (npc, xyz) / hunt (items with count and monsters, spots) / kill (monsters, spots; done when the cond changes); "
					"events = onEvent labels that change the quest; professions = village master class changes (proof items, event, masters)",
			"quests": len(plan), "professions": len(changes)}
	with open(f"{a.out}/quest_plan.json", "w", encoding="utf-8") as f:
		f.write('{\n"_meta": ' + json.dumps(meta, ensure_ascii=False) + ',\n"quests": [\n')
		f.write(",\n".join(json.dumps(r, ensure_ascii=False, separators=(",", ":")) for r in plan))
		f.write('\n],\n"professions": [\n')
		f.write(",\n".join(json.dumps(c, ensure_ascii=False, separators=(",", ":")) for c in changes))
		f.write("\n]\n}\n")
	with open(f"{a.out}/build_quest_plan.log", "w", encoding="utf-8") as f:
		f.write("kb_quest_plan " + meta["built"] + "\n" + "\n".join(b.log) + "\n\nskipped quests:\n")
		for qid, why in sorted(b.reasons.items()):
			f.write(f"  {qid}: {why}\n")
	print("\n".join(b.log))


if __name__ == "__main__":
	main()
