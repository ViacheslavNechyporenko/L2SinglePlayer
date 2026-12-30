"""
kb_quest_plan.py - quest plan for the bots (R3): kb/quest_plan.json.

Joins three sources, nothing typed by hand but the stages of STAGES (ADR-0145: read from the scripts' onTalk / onKill):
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
# ADR-0145: the weapon a kill counts with (Q212 cond 2: Knight's Tear only when Herod dies by the Old Knight Sword in the right hand).
HAND_WEAPON = re.compile(r"(?:isCond\((\d+)\)|getCond\(\)\s*==\s*(\d+))[^;{]*?getPaperdollItemId\(\s*Inventory\.PAPERDOLL_RHAND\s*\)\s*==\s*([A-Z_][A-Z0-9_]*|\d+)")
# ADR-0145 (quest lab 27.12: Q216 stood at cond 5, Q221 at cond 1 - "talked to the NPC of the plan, then walked round the others"): a cond
# the script keeps while several chains of items go on; the journal has one line for it. The stages of such a cond, read from the script
# (onTalk / onKill of the quest; every id below is a constant of that script): the first stage whose items fit is what the bot does.
# A stage: (name, have, lack, action); have / lack - item ids (count 1) or (id, count): "have" = at least so many, "lack" = fewer.
# action: ("talk", npc) | ("talk", npc, roaming script) - an NPC without a spawn, the places come from its script |
# ("hunt", [(item, count, monsters, items per kill)]) | ("run", [commands of AiAgentRun]) |
# ("market", item, count) - ADR-0146 (owner quiz 28.12): no NPC sells it and no hunt gives so many - the bots' Market (AiBazaarBot) |
# ("make", recipe item) - ADR-0146: the bot makes the item by the quest's own recipe (Recipes.xml of the datapack; "have" names its materials).
STAGES = {
	216: {5: [
		("Altran's recommendation to Norman", [3123], [], ("talk", 30210)),
		("Norman's receipt to Duning", [3126], [], ("talk", 30688)),
		("30 keys to Duning", [3127, (3128, 30)], [], ("talk", 30688)),
		("Duning's keys of the Breka orcs", [3127], [], ("hunt", [(3128, 30, [20267, 20268, 20269, 20270, 20271], 1)])),
		("30 keys to Norman", [(3128, 30)], [], ("talk", 30210)),
		("the four materials to Norman", [3129, (3130, 70), (3131, 70), (3132, 70), (3133, 70)], [], ("talk", 30210)),
		("the materials of Norman's list", [3129], [], ("hunt", [(3130, 70, [20200, 20201], 5), (3131, 70, [20083], 7), (3132, 70, [20202], 7), (3133, 70, [20168], 10)])),
		("Altran's recommendation to Pinter", [3124], [], ("talk", 30298)),
		("70 amber beads to Pinter", [3135, (3136, 70)], [], ("talk", 30298)),
		("amber beads of the ants", [3135], [], ("hunt", [(3136, 70, [20079, 20080], 5)])),
	], 6: [
		# Valkon counts exactly seven rings; a ring = Journeyman Gem + Journeyman Deco Beads + 10 Crystal: D-Grade (recipe 3024, list 315).
		("seven rings to Valkon", [(3139, 7)], [], ("talk", 30103)),
		("a Journeyman Ring by the recipe", [3134, 3138, (1458, 10)], [], ("make", 3024)),
		("D-grade crystals for the rings", [3134, 3138], [], ("run", ["buy Crystal: D-Grade | 70"])),
	]},
	221: {1: [
		("the collection license of Lockirin", [], [3241, 3246], ("talk", 30531)),
		("notice to Spiron", [3247], [], ("talk", 30532)),
		("Shari's contribution to Spiron", [3252], [], ("talk", 30532)),
		("the contribution of Shari", [3246], [3258, 3252], ("talk", 30517)),
		("notice to Balanki", [3248], [], ("talk", 30533)),
		("two contributions to Balanki", [3254, 3253], [], ("talk", 30533)),
		("the contribution of Mion", [3246], [3259, 3253], ("talk", 30519)),
		("100 animal skins to Maryse", [3255, (1867, 100)], [], ("talk", 30553)),
		("animal skins for Maryse", [3255], [], ("market", 1867, 100)),
		("the request of Maryse", [3246], [3259, 3254, 3255], ("talk", 30553)),
		("notice to Keef", [3249], [], ("talk", 30534)),
		("Torocco's procuration to Keef", [3263], [], ("talk", 30534)),
		("the procuration of Torocco", [3246], [3260, 3263], ("talk", 30555)),
		("notice to Filaur", [3250], [], ("talk", 30535)),
		("Bolter's receipt to Filaur", [3257], [], ("talk", 30535)),
		("the receipt of Bolter", [3246], [3261, 3257], ("talk", 30554)),
		("notice to Arin", [3251], [], ("talk", 30536)),
		("Toma's contribution to Arin", [3256], [], ("talk", 30536)),
		("the contribution of Toma", [3246], [3262, 3256], ("talk", 30556, "scripts/ai/areas/DwarvenVillage/Toma/Toma.java")),
		("five receipts to Lockirin", [3246, 3258, 3259, 3260, 3261, 3262], [], ("talk", 30531)),
		("the blessed seed of Piotur", [], [3242], ("talk", 30597)),
		("the bouquet to Emily", [3267], [3243], ("talk", 30620)),
		("petals and moss to Bright", [3264, (3265, 20), (3266, 10)], [3243], ("talk", 30466)),
		("petals and moss of Bright's list", [3264], [3243], ("hunt", [(3265, 20, [20223, 20154, 20155, 20156], 1), (3266, 10, [20228], 1)])),
		("the list of Bright", [], [3243, 3264, 3267], ("talk", 30466)),
		("the brooch to Lilith", [3428], [3244], ("talk", 30368)),
		("the brooch of Wilford", [], [3244, 3428], ("talk", 30005)),
	], 8: [
		# The script sets cond 8 at 20 shells + 10 sacs + 10 thorns; the Box of Titan opens only with the Key of Titan (recipe 3023, list 314:
		# those 40 + 10 Crystal: D-Grade, which no monster of the step gives).
		("the Key of Titan to the Box", [3030], [], ("talk", 30622)),
		("the Key of Titan by the recipe", [(3273, 20), (3274, 10), (3275, 10), (1458, 10)], [], ("make", 3023)),
		("D-grade crystals for the key", [(3273, 20), (3274, 10), (3275, 10)], [], ("run", ["buy Crystal: D-Grade | 10"])),
	]},
}
# ADR-0147: reward items of these body parts are put on when the quest is done (hair accessories: they change no armor of the bot).
WORN_LOOKS = {"hair", "hair2", "hairall", "face"}
# ADR-0147: the quests whose "bring" steps the generator turns into stages (the accessories: the ears and the formal wear chain). The other
# quests with such steps stay out of the plan until somebody looks at each (Q372 asks for blueprints only monsters drop).
BRING_QUESTS = {32, 33, 34, 35, 36, 37}
# ADR-0147: a quest its start NPC gives only while another quest stands at a cond (the scripts of Q33-Q36 look at Q37): quest -> (quest, cond).
INSIDE = {33: (37, 7), 34: (37, 6), 35: (37, 6), 36: (37, 6)}
# ADR-0147: an item that is the reward of a quest taken inside this one -> that quest (a "quests" stage instead of a purchase).
CHAIN_ITEMS = {7076: 34, 7077: 35, 7078: 36, 7113: 33}
# ADR-0147: what a step asks to bring that the journal does not say: quest -> cond -> [(item, count)].
BRING_MORE = {37: {7: [(7113, 1)]}}
# ADR-0147: adena the script takes in the talks of the quest (Q33: 200 000 for Woodley's work, 300 000 for Ian) - a resource of the quest.
QUEST_ADENA = {33: 500000}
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
		self.kb = kb
		self._sold = None
		self.zip = zipfile.ZipFile(src)
		self.names = self.zip.namelist()
		self.root = self._root()
		# ADR-0146: the recipes of the datapack by the id of the recipe item: what it needs and what it makes (a "make" stage).
		self.recipes = {}
		for rid, body in re.findall(r'<item\b[^>]*\brecipeId="(\d+)"[^>]*>(.*?)</item>', self.read("Recipes.xml"), re.S):
			made = re.search(r'<production id="(\d+)" count="(\d+)"', body)
			if made:
				self.recipes[int(rid)] = {"needs": [(int(i), int(n)) for i, n in re.findall(r'<ingredient id="(\d+)" count="(\d+)"', body)], "makes": int(made.group(1))}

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

	# ------------------------------------------------------------ ADR-0134: steps only a kill moves on
	@staticmethod
	def method_body(src, name):
		m = re.search(r"\b" + name + r"\s*\([^)]*\)\s*\{", src)
		if not m:
			return ""
		body = src[m.end():]
		end = re.search(r"\n\t@Override|\n\tpublic\s|\n\tprivate\s", body)
		return body[:end.start()] if end else body

	def kill_conds(self, src):
		"""cond -> monsters whose kill moves it on (onKill: `case MOB: ... isCond(N) ... setCond(M)`, M > N)."""
		consts = {k: int(v) for k, v in re.findall(r"\b([A-Z_][A-Z0-9_]*)\s*=\s*(\d+)\s*;", src)}
		parts = re.split(r"((?:case\s+(?:[A-Z_][A-Z0-9_]*|\d+)\s*:\s*)+)", self.method_body(src, "onKill"))
		out = defaultdict(set)
		for labels, block in zip(parts[1::2], parts[2::2]):
			mobs = {int(x) if x.isdigit() else consts.get(x) for x in re.findall(r"case\s+([A-Z0-9_]+)", labels)} - {None}
			tests = list(re.finditer(r"isCond\((\d+)\)|getCond\(\)\s*==\s*(\d+)", block))
			for i, t in enumerate(tests):
				cond = int(t.group(1) or t.group(2))
				branch = block[t.end():tests[i + 1].start() if i + 1 < len(tests) else len(block)]
				if any(int(n) > cond for n in re.findall(r"setCond\((\d+)", branch)):
					out[cond] |= mobs
		return out

	def kill_steps(self, qid, src, steps, jsteps):
		"""ADR-0134 (Q215 cond 10: the journal says "kill Nahir" and names Petron - the plan said "talk to Petron", nobody passed it): a talk /
		ask step the script moves on by the kill of one kind of monster is a kill step. Several kinds (Q213 cond 16: four items of four
		monsters) and monsters without a spawn (the script spawns them after a talk) stay as they are."""
		conds = self.kill_conds(src)
		places = {s["cond"]: s.get("xyz") for s in jsteps}
		for st in steps:
			mobs = sorted(conds.get(st["cond"], ()))
			if st["do"] not in ("talk", "ask") or len(mobs) != 1 or not self.npcs.get(mobs[0], {}).get("spawns"):
				continue
			was = f"{st['do']} {st.get('npc_name', '')}".strip()
			title, cond, level = st["title"], st["cond"], self.npcs[mobs[0]].get("level")
			st.clear()
			st.update({"cond": cond, "do": "kill", "mobs": mobs, "spots": self.spots_for(mobs, places.get(cond)), "mob_levels": [level, level] if level else None, "title": title})
			self.log.append(f"  quest {qid} cond {cond}: {was} -> kill {self.npcs[mobs[0]]['name']} ({mobs[0]}), the script's onKill")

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

	# ------------------------------------------------------------ ADR-0145: spawners by item, the weapon in the hand, stages of a cond
	def kill_cases(self, src):
		"""onKill by its case blocks: [(monsters of the labels, the block's text)]."""
		consts = {k: int(v) for k, v in re.findall(r"\b([A-Z_][A-Z0-9_]*)\s*=\s*(\d+)\s*;", src)}
		parts = re.split(r"((?:case\s+(?:[A-Z_][A-Z0-9_]*|\d+)\s*:\s*)+)", self.method_body(src, "onKill"))
		out = []
		for labels, block in zip(parts[1::2], parts[2::2]):
			mobs = {int(x) if x.isdigit() else consts.get(x) for x in re.findall(r"case\s+([A-Z0-9_]+)", labels)} - {None}
			out.append((mobs, block, consts))
		return out

	def spawn_cases(self, src):
		"""Spawned monster -> the monsters whose kill spawns it (onKill: `case A: case B: ... addSpawn(X, ...)`)."""
		out = defaultdict(set)
		for mobs, block, consts in self.kill_cases(src):
			for arg in re.findall(r"addSpawn\(\s*([A-Za-z_0-9]+)", block):
				spawned = int(arg) if arg.isdigit() else consts.get(arg)
				if spawned:
					out[spawned] |= mobs
		return out

	def hand_weapons(self, qid, src, steps):
		"""A hunt / kill step whose kill counts only with one weapon in the right hand: "equip" (the item). The monsters of that case
		that have no spawn (the script brings them) - "equip_for": the weapon is taken when one of them is in sight; with a spawn - for
		the whole step."""
		for mobs, block, consts in self.kill_cases(src):
			for m in HAND_WEAPON.finditer(block):
				cond = int(m.group(1) or m.group(2))
				item = int(m.group(3)) if m.group(3).isdigit() else consts.get(m.group(3))
				st = next((s for s in steps if s["cond"] == cond and s["do"] in ("hunt", "kill")), None)
				if not item or st is None:
					continue
				st["equip"] = item
				rare = sorted(mm for mm in mobs if not self.npcs.get(mm, {}).get("spawns"))
				if rare:
					st["equip_for"] = rare
				self.log.append(f"  quest {qid} cond {cond}: the kill counts with {self.items.get(item, {}).get('name', item)} ({item}) in the hand" + (f", taken when {rare} is in sight" if rare else ""))

	def roaming(self, rel):
		"""The places of an NPC a script moves about (`new Location(x, y, z...)` of that script)."""
		return [[int(x), int(y), int(z)] for x, y, z in re.findall(r"new Location\(\s*(-?\d+)\s*,\s*(-?\d+)\s*,\s*(-?\d+)", self.read(rel))]

	def stage_steps(self, qid, steps):
		"""STAGES -> "stages" of the step. @return the minutes the stages add to the quest's estimate"""
		minutes = 0.0
		for cond, stages in STAGES.get(qid, {}).items():
			st = next((s for s in steps if s["cond"] == cond), None)
			if st is None:
				raise SystemExit(f"STAGES: quest {qid} has no cond {cond} in the plan")
			out = []
			for name, have, lack, act in stages:
				rec = {"name": name}
				for key, ids in (("have", have), ("lack", lack)):
					pairs = [[i, 1] if isinstance(i, int) else [i[0], i[1]] for i in ids]
					for i, _ in pairs:
						if i not in self.items:
							raise SystemExit(f"STAGES: quest {qid} cond {cond} '{name}': no item {i}")
					if pairs:
						rec[key] = pairs
					if key == "have":
						pairs_have = [tuple(x) for x in pairs]
				if act[0] == "talk":
					npc = self.npcs.get(act[1])
					places = self.roaming(act[2]) if len(act) > 2 else []
					if not npc or not (npc.get("spawns") or places):
						raise SystemExit(f"STAGES: quest {qid} cond {cond} '{name}': NPC {act[1]} has no spawn and no places")
					sp = npc["spawns"][0] if npc.get("spawns") else None
					rec.update({"do": "talk", "npc": npc["id"], "npc_name": npc["name"], "xyz": [sp["x"], sp["y"], sp["z"]] if sp else places[0]})
					if places:
						rec["places"] = places
					minutes += STEP_TALK_MIN
				elif act[0] == "hunt":
					items, spots = [], []
					for item, count, mobs, per in act[1]:
						if item not in self.items or any(not self.npcs.get(mm, {}).get("spawns") for mm in mobs):
							raise SystemExit(f"STAGES: quest {qid} cond {cond} '{name}': item {item} or a monster of {mobs} is unknown / has no spawn")
						items.append({"id": item, "count": count, "mobs": sorted(mobs), "name": self.items[item]["name"]})
						spots += [p for p in self.spots_for(sorted(mobs), None)[:3] if p not in spots]
						minutes += count / per * ITEM_MIN
					lv = [self.npcs[mm]["level"] for i in items for mm in i["mobs"] if self.npcs[mm].get("level")]
					rec.update({"do": "hunt", "items": items, "spots": spots, "mob_levels": [min(lv), max(lv)] if lv else None})
				elif act[0] == "run":
					rec.update({"do": "run", "run": list(act[1])})
					minutes += STEP_TALK_MIN
				elif act[0] == "market":
					if act[1] not in self.items:
						raise SystemExit(f"STAGES: quest {qid} cond {cond} '{name}': no item {act[1]}")
					rec.update({"do": "market", "buy": [act[1], act[2]]})
					minutes += STEP_TALK_MIN
				elif act[0] == "make":
					made = self.recipes.get(act[1])
					if made is None:
						raise SystemExit(f"STAGES: quest {qid} cond {cond} '{name}': item {act[1]} is not a recipe of Recipes.xml")
					short = [i for i, n in made["needs"] if n > dict(pairs_have).get(i, 0)]
					if short: # The recipe item itself is not a condition: writing it into the recipe book destroys it (handlers/items/Recipes).
						raise SystemExit(f"STAGES: quest {qid} cond {cond} '{name}': 'have' must name the materials {made['needs']} of the recipe {act[1]}")
					rec.update({"do": "make", "recipe": act[1], "makes": made["makes"]})
					minutes += 0.2
				else:
					raise SystemExit(f"STAGES: quest {qid} cond {cond} '{name}': unknown action {act[0]}")
				out.append(rec)
			st["stages"] = out
			self.log.append(f"  quest {qid} cond {cond}: {len(out)} stages by the items in the bag (the script holds the cond)")
		return minutes

	# ------------------------------------------------------------ ADR-0147: things to bring, rewards to choose
	def sold(self, item):
		"""True if a merchant with a spawn sells the item (a usable buylist, not the GM shop's)."""
		if self._sold is None:
			self._sold = set()
			for lst in load(f"{self.kb}/shops.json")["lists"]:
				if lst.get("kind") == "buylist" and lst.get("usable") and not lst.get("custom") and any(self.npcs.get(n, {}).get("spawns") for n in lst.get("npcs", [])):
					self._sold.update(i["id"] for i in lst.get("items", []))
		return item in self._sold

	def bring_stages(self, qid, steps):
		"""A step that asks to bring things -> stages: with all of them - the step itself; a thing short - a merchant (BUY) or the bots' Market."""
		minutes = 0.0
		for st in steps:
			bring = (st.pop("_bring", None) or []) + BRING_MORE.get(qid, {}).get(st["cond"], [])
			if not bring:
				continue
			if st.get("stages"):
				raise SystemExit(f"quest {qid} cond {st['cond']}: a step with STAGES also asks to bring {bring} - write it into STAGES")
			need = {}
			for item, count in bring:
				need[item] = max(need.get(item, 0), count)
			own = {k: v for k, v in st.items() if k not in ("cond", "title", "stages")}
			out = [dict({"name": "everything asked for is in the bag", "have": [[i, n] for i, n in need.items()]}, **own)]
			for item, count in need.items():
				name = self.items[item]["name"]
				if item in CHAIN_ITEMS:
					out.append({"name": f"{name} by quest {CHAIN_ITEMS[item]}", "lack": [[item, count]], "do": "quests", "quests": [CHAIN_ITEMS[item]], "gets": [item, count]})
				elif self.sold(item):
					out.append({"name": f"{name} from a merchant", "lack": [[item, count]], "do": "run", "run": [f"buy {name} | {count}"]})
				else:
					out.append({"name": f"{name} from the Market", "lack": [[item, count]], "do": "market", "buy": [item, count]})
				minutes += STEP_TALK_MIN
			st["stages"] = out
			how = lambda i: f"quest {CHAIN_ITEMS[i]}" if i in CHAIN_ITEMS else "merchant" if self.sold(i) else "Market"
			self.log.append("  quest %d cond %d: brings %s" % (qid, st["cond"], ", ".join("%dx %s (%s)" % (n, self.items[i]["name"], how(i)) for i, n in need.items())))
		return minutes

	def resources(self, qid, steps):
		"""[item, count]: what the stages of the quest buy (a merchant, the Market) or get by another quest, the adena its talks take."""
		need = {57: QUEST_ADENA[qid]} if qid in QUEST_ADENA else {}
		by_name = None
		for st in steps:
			for g in st.get("stages", []):
				if g.get("do") == "quests":
					need[g["gets"][0]] = max(need.get(g["gets"][0], 0), g["gets"][1])
				if g.get("do") == "market":
					need[g["buy"][0]] = max(need.get(g["buy"][0], 0), g["buy"][1])
				for line in g.get("run", []):
					m = re.match(r"buy\s+(.+?)\s*\|\s*(\d+)$", line)
					if m:
						if by_name is None:
							by_name = {i["name"]: i["id"] for i in self.items.values()}
						item = by_name.get(m.group(1))
						if item is None:
							raise SystemExit(f"a stage buys an unknown item: {line}")
						need[item] = max(need.get(item, 0), int(m.group(2)))
		return [[i, n] for i, n in sorted(need.items())]

	@staticmethod
	def reward_choices(src, qitems):
		"""The events of onEvent that end the quest with different items (Q32: cat / racoon / rabbit) - a bot takes one of them, not the first."""
		consts = {k: int(v) for k, v in re.findall(r"\b([A-Z_][A-Z0-9_]*)\s*=\s*(\d+)\s*;", src)}
		m = re.search(r"\bonEvent\s*\([^)]*\)\s*\{", src)
		if not m:
			return []
		body = re.split(r"\n\t@Override|\n\tpublic\s|\n\tprivate\s", src[m.end():])[0]
		parts = re.split(r'((?:case\s+"[^"]+"\s*:\s*)+)', body)
		gives = {}
		for labels, block in zip(parts[1::2], parts[2::2]):
			items = {consts.get(x) for x in re.findall(r"giveItems\(\s*\w+\s*,\s*([A-Z_][A-Z0-9_]*)", block)} - {None} - set(qitems)
			names = re.findall(r'case\s+"([^"]+)"', labels)
			if len(items) == 1 and "exitQuest(" in block and len(names) == 1:
				gives[names[0]] = next(iter(items))
		return sorted(gives) if len(gives) > 1 and len(set(gives.values())) == len(gives) else []

	# ------------------------------------------------------------ ADR-0137: the NPC that appears at a kill
	def meet_steps(self, qid, src, steps):
		"""Q211 cond 7 / 10: onKill of Baraham sets cond 7 and spawns Raldo for 100 s where he has died. Raldo has no spawn, so the plan said
		"ask" and the bots went to the other NPCs. An ask step the kill leads to, with an NPC of addTalkId spawned by the same case = "meet":
		the NPC, the monsters and their places."""
		consts = {k: int(v) for k, v in re.findall(r"\b([A-Z_][A-Z0-9_]*)\s*=\s*(\d+)\s*;", src)}
		talks = {consts.get(n) for a in re.findall(r"addTalkId\(([^)]*)\)", src) for n in re.findall(r"\w+", a)} - {None}
		m = re.search(r"\bonKill\s*\([^)]*\)\s*\{", src)
		if not m:
			return
		body = re.split(r"\n\t@Override|\n\tpublic\s|\n\tprivate\s", src[m.end():])[0]
		parts = re.split(r"((?:case\s+[A-Z_][A-Z0-9_]*\s*:\s*)+)", body)
		for labels, block in zip(parts[1::2], parts[2::2]):
			mobs = sorted({consts.get(x) for x in re.findall(r"case\s+([A-Z0-9_]+)", labels)} - {None})
			npcs = [consts.get(x) for x in re.findall(r"addSpawn\((\w+)\s*,", block)]
			npcs = [n for n in npcs if n in talks and not self.npcs.get(n, {}).get("spawns")]
			conds = {int(c) for c in re.findall(r"setCond\((\d+)", block)}
			spots = self.spots_for(mobs, None) if mobs else []
			for st in steps:
				if st["do"] == "ask" and st["cond"] in conds and npcs and spots:
					lv = [self.npcs[x]["level"] for x in mobs if self.npcs.get(x, {}).get("level")]
					title = st.pop("title", "")
					st.update({"do": "meet", "npc": npcs[0], "npc_name": self.npcs.get(npcs[0], {}).get("name", ""), "mobs": mobs, "spots": spots,
						"mob_levels": [min(lv), max(lv)] if lv else None, "title": title})
					self.log.append(f"  quest {qid} cond {st['cond']}: ask -> meet {st['npc_name']} ({npcs[0]}) where {mobs} died, the script's onKill")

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
					# ADR-0147 (owner 28.12: "the ears quest and the other accessories"; Thread and Suede "can simply be bought on the market"):
					# an item the NPC asks to bring, not a quest item and not hunted - a stage of the step gets it (bring_stages): a merchant or the Market.
					if qid in BRING_QUESTS and it.get("count", 0) > 0:
						step.setdefault("_bring", []).append((it["id"], it["count"]))
					else:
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
						# ADR-0145 (Q217 cond 2: both items named all four spawners - 108 spiders killed for the item of the Lireins): every
						# item gets the monsters that bring its own monster; a script that does not tell - all of them, as before.
						by = self.spawn_cases(self.java_of(q["script"]))
						for i in items:
							own = {sp for m in i["mobs"] for sp in by.get(m, ()) if sp in spawners}
							i["mobs"] = sorted(set(i["mobs"]) | (own or set(spawners)))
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
		self.meet_steps(qid, src, steps)
		self.hand_weapons(qid, src, steps)
		stage_minutes = self.stage_steps(qid, steps)
		stage_minutes += self.bring_stages(qid, steps)
		self.script_fixes(qid, q, src, steps)
		self.kill_steps(qid, src, steps, jsteps)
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
		minutes += stage_minutes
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
		# ADR-0147: what the quest takes besides its own items (the quest lab hands it to its bot), the rewards to choose from, what to put on.
		resources = self.resources(qid, steps)
		if resources:
			rec["resources"] = resources
		if qid in INSIDE:
			rec["inside"] = list(INSIDE[qid])
		choices = self.reward_choices(src, qitems)
		if choices:
			rec["choices"] = choices
		wear = sorted(i["id"] for i in rw.get("items", []) if self.items.get(i["id"], {}).get("bodypart") in WORN_LOOKS)
		if wear:
			rec["wear"] = wear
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
			"note": "steps by cond: talk (npc, xyz) / hunt (items with count and monsters, spots) / kill (monsters, spots; done when the cond changes) / "
					"meet (npc appears where one of the monsters has died); "
					"a step may have equip (the weapon a kill counts with; equip_for - only while one of these monsters is in sight) and stages "
					"(ADR-0145: ways of one cond, the first whose have / lack items [id, count] fit: talk / hunt / run, places - where a roaming NPC may stand); "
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
