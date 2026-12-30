"""
audit.py - offline quest audit (STATUS E9 (3), ADR-0059): every quest of the datapack against kb/quest_plan.json, kb/npcs.json and the
quest scripts in kb/source/datapack.zip. The audit only reports: it never changes the KB, the plan or the scripts.

Checks per quest (codes in the report):
  NOT_IN_PLAN:<reason>   the quest is not in quest_plan.json; the reason is asked from kb_quest_plan.Builder.build_quest (verdict SKIP)
  NPC_MISSING / NPC_NO_SPAWN / NPC_FAR_FROM_SPAWN    start NPC and the NPC of every step (far = step point over 1 500 from every spawn)
  MOB_MISSING / MOB_NO_SPAWN / MOB_TOO_HIGH / MOB_DANGEROUS    monsters of hunt / kill steps against the quest level
  ITEM_NO_SOURCE         a step item that neither an addKillId monster (give call in the script) nor an NPC hand-out gives
  KILL_ID_MISMATCH       plan monster outside addKillId / addAttackId of the script, or a script kill id the plan never hunts
  SCRIPT_SPAWN           NPC / monster without a regular spawn that the script spawns itself (addSpawn) - warning
  COND_MISMATCH          race / class / level of the script against races / classes / min / max of the plan
  PREREQ:<what>          the script reads another quest's state or an item another quest gives (274 - necklace of 271)
  LOW_CAPACITY:<n>       spawns of a hunt / kill step under 6 - several bots will not fit there
  UNREACHABLE:<cond>     a failed pair of the quest in tools/reach_test/out/reach_report.json (REACH_FAR - a way over 60 000, warning)
  UNPARSED:<what>        what the regular expressions could not read reliably - a warning, never a silent pass
Errors: NPC_MISSING, NPC_NO_SPAWN, MOB_MISSING, MOB_NO_SPAWN, ITEM_NO_SOURCE, UNREACHABLE -> FAIL; any other finding -> WARN; none -> OK.

Usage: python audit.py [--kb DIR] [--datapack ZIP] [--reach JSON] [--out JSON] [--selftest] [--dump QUEST_ID]
Last line: "QUEST AUDIT DONE quests=N ok=N warn=N fail=N skip=N" (exit 0) or "QUEST AUDIT FAILED: <reason>" (exit 1);
self-test: "QUEST AUDIT SELFTEST ALL OK (N)" or "QUEST AUDIT SELFTEST FAILED (n of N)".
"""

import argparse
import bisect
import copy
import json
import math
import os
import re
import sys
import zipfile
from collections import Counter, defaultdict
from datetime import datetime, timezone

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "kb", "tools"))
from kb_common import CLASS_BY_ID, PLAYER_CLASS, split_args, find_calls  # noqa: E402
from kb_quests import QuestParser  # noqa: E402
import kb_quest_plan  # noqa: E402

NEAR_SPAWN = 1500          # a step point farther than this from every spawn of its NPC is NPC_FAR_FROM_SPAWN
LEVEL_SLACK = 5            # a monster over the quest cap by more than this is MOB_TOO_HIGH
NO_MAX_SPAN = 12           # cap = min + this when the plan has no max
DANGER_OVER_MIN = 3        # every monster aggressive and min + this or higher is MOB_DANGEROUS
LOW_CAP = 6                # spawns of a hunt / kill step under this is LOW_CAPACITY
ADENA = 57
ERRORS = {"NPC_MISSING", "NPC_NO_SPAWN", "MOB_MISSING", "MOB_NO_SPAWN", "ITEM_NO_SOURCE", "UNREACHABLE"}
WORST = [162, 330, 407, 408, 164, 412, 401, 402, 403, 158, 102, 276, 161, 38, 106, 103]
GIVE_CALLS = ("giveItems", "giveItemRandomly", "rewardItems")
CHECK_CALLS = ("hasQuestItems", "hasAtLeastOneQuestItem", "getQuestItemsCount", "hasItem")
ID_CALLS = ("addStartNpc", "addTalkId", "addKillId", "addAttackId", "registerQuestItems")
KILL_SIDE = {"onKill", "onAttack", "onSkillSee", "onSpellFinished", "onAggroRangeEnter"}
NPC_SIDE = {"onTalk", "onEvent", "onAdvEvent", "onFirstTalk"}
KNOWN_CONDS = {"addCondMinLevel", "addCondMaxLevel", "addCondLevel", "addCondRace", "addCondNotRace", "addCondClassId", "addCondClassIds",
			"addCondCompletedQuest", "addCondStartedQuest"}
METHOD_HEAD = re.compile(r"(?:public|private|protected)\s+[^;=(){}]*?\b(\w+)\s*\([^;{}]*\)\s*(?:throws\s+[\w.,\s]+)?\{")


def dist2(a, b):
	return math.hypot(a[0] - b[0], a[1] - b[1])


def load_json(path):
	with open(path, encoding="utf-8") as f:
		return json.load(f)


# ---------------------------------------------------------------- script facts (regular expressions over the Java text)

def item_ids(p, expr):
	"""Item / NPC ids an argument stands for; empty set = unreadable."""
	e = expr.strip()
	m = re.fullmatch(r"[^?]+\?\s*([\w.\[\]()]+)\s*:\s*([\w.\[\]()]+)", e, re.S)
	if m:
		return item_ids(p, m.group(1)) | item_ids(p, m.group(2))
	v = p.item_refs(e)
	if v:
		return {int(x) for x in v}
	if e in p.holders:
		return {p.holders[e][0]}
	m = re.fullmatch(r"(\w+)\.getId\(\)", e)
	if m and m.group(1) in p.holders:
		return {p.holders[m.group(1)][0]}
	if e in p.arrays:
		return set(p.arrays[e])
	m = re.fullmatch(r"(\w+)\s*\[.*\]", e, re.S)
	if m and m.group(1) in p.arrays:
		return set(p.arrays[m.group(1)])
	return set()


def parse_script(qdir, java_files):
	"""Facts of one quest script. java_files: [(name, text)]."""
	p = QuestParser(qdir, java_files, [])
	p.collect_constants()
	src = p.src
	f = {"dir": qdir, "unparsed": [], "saga": "extends AbstractSagaQuest" in src}
	heads = [(m.start(), m.group(1)) for m in METHOD_HEAD.finditer(src)]
	head_pos = [h[0] for h in heads]

	def side_of(pos):
		i = bisect.bisect_right(head_pos, pos) - 1
		name = heads[i][1] if i >= 0 else ""
		return "kill" if name in KILL_SIDE else ("npc" if name in NPC_SIDE else "any")

	# Registered ids. Loop variables are read here: "for (int id = A; id <= B; id++) addKillId(id)", "for (int id : MOBS)",
	# "for (int id : MAP.keySet())", "for (int[] row : TABLE) addKillId(row[1])", "for (int i = 0; ...) addKillId(TABLE[i][0])".
	ranges, each = {}, {}
	for m in re.finditer(r"for\s*\(\s*int\s+(\w+)\s*=\s*(\w+)\s*;\s*\1\s*(<=?)\s*(\w+)\s*;", src):
		a, b = p.eval_num(m.group(2)), p.eval_num(m.group(4))
		if isinstance(a, int) and isinstance(b, int):
			ranges[m.group(1)] = set(range(a, b + 1 if m.group(3) == "<=" else b))
	for m in re.finditer(r"for\s*\(\s*(?:final\s+)?(?:int\s*\[\]|int|Integer|\w+)\s+(\w+)\s*:\s*([\w.()]+)\s*\)", src):
		each[m.group(1)] = m.group(2)

	def loop_ids(expr):
		e = expr.strip()
		if e in ranges:
			return ranges[e]
		if e in each:
			it = each[e]
			if it in p.arrays:
				return set(p.arrays[it])
			km = re.fullmatch(r"(\w+)\.keySet\(\)", it)
			if km and km.group(1) in p.maps:
				return set(p.maps[km.group(1)])
		cm = re.fullmatch(r"(\w+)\s*\[\s*(\d+)\s*\]", e)
		if cm and cm.group(1) in each and each[cm.group(1)] in p.arrays2d:
			col = int(cm.group(2))
			return {r[col] for r in p.arrays2d[each[cm.group(1)]] if col < len(r) and r[col] is not None}
		cm = re.fullmatch(r"(\w+)\s*\[\s*\w+\s*\]\s*\[\s*(\d+)\s*\]", e)
		if cm and cm.group(1) in p.arrays2d:
			col = int(cm.group(2))
			return {r[col] for r in p.arrays2d[cm.group(1)] if col < len(r) and r[col] is not None}
		cm = re.fullmatch(r"(\w+)\s*\[\s*\w+\s*\]", e)
		if cm and cm.group(1) in p.arrays:
			return set(p.arrays[cm.group(1)])
		return set()
	ids = {}
	if f["saga"]:
		npcs = p.arrays.get("_npc", [])
		ids = {"addStartNpc": set(npcs[:1]), "addTalkId": set(npcs), "addKillId": set(p.arrays.get("_mob", [])), "addAttackId": set(),
			"registerQuestItems": {i for i in p.arrays.get("_items", []) if i}}
		f["unparsed"].append("saga: ids from AbstractSagaQuest arrays, conditions in the base class")
	else:
		for call in ID_CALLS:
			got = set()
			for _pos, args in find_calls(src, call):
				for arg in split_args(args):
					before = len(p.unresolved)
					vals = p.resolve_ints(arg, call)
					if len(p.unresolved) > before:
						lv = loop_ids(arg)
						if lv:
							del p.unresolved[before:]
							vals = list(vals) + sorted(lv)
					got.update(vals)
			ids[call] = got
	unres = sorted(set(p.unresolved))
	f["unparsed"] += unres
	f["kill_unparsed"] = any(u.startswith(("addKillId(", "addAttackId(")) for u in unres)
	f["start"] = sorted(ids["addStartNpc"])
	f["talk"] = sorted(ids["addTalkId"])
	f["kill"] = sorted(ids["addKillId"])
	f["attack"] = sorted(ids["addAttackId"])
	f["qitems"] = sorted(ids["registerQuestItems"])

	# Give calls by the side of the script they stand in (kill events / NPC dialog / helper methods).
	gives = {"kill": set(), "npc": set(), "any": set()}
	opaque = {"kill": False, "npc": False, "any": False}
	for call in GIVE_CALLS:
		for pos, args in find_calls(src, call):
			a = split_args(args)
			idx = 2 if call == "giveItemRandomly" and len(a) >= 7 else 1
			got = item_ids(p, a[1]) if len(a) == 2 else (item_ids(p, a[idx]) if len(a) > idx else set())
			side = side_of(pos)
			if got:
				gives[side] |= got
			else:
				opaque[side] = True
	f["gives_kill"] = sorted(gives["kill"])
	f["gives_npc"] = sorted(gives["npc"])
	f["gives_any"] = sorted(gives["kill"] | gives["npc"] | gives["any"])
	f["opaque_kill"] = opaque["kill"] or opaque["any"]
	f["opaque_npc"] = opaque["npc"]

	checked = set()
	for call in CHECK_CALLS:
		for _pos, args in find_calls(src, call):
			for e in split_args(args)[1:]:
				checked |= item_ids(p, e)
	f["checked"] = sorted(checked)

	spawned, spawn_unparsed = set(), []
	for _pos, args in find_calls(src, "addSpawn"):
		a = split_args(args)
		got = item_ids(p, a[0]) if a else set()
		if not got and len(a) > 1:
			got = item_ids(p, a[1])
		if got:
			spawned |= got
		else:
			spawn_unparsed.append(a[0][:40] if a else "?")
	f["spawned"] = sorted(spawned)
	f["spawn_unparsed"] = sorted(set(spawn_unparsed))

	# Other quests read by the script (getQuestState / addCondCompletedQuest / class references).
	own = re.match(r"Q(\d+)_", qdir)
	own_id = int(own.group(1)) if own else -1
	body = re.sub(r"(?m)^\s*import\s+[^;]+;", "", src)
	refs = {}
	for m in re.finditer(r"\bQ(\d{5})_\w+", body):
		oid = int(m.group(1))
		if oid == own_id:
			continue
		win = body[max(0, m.start() - 200):m.end() + 250]
		refs[oid] = refs.get(oid, False) or bool(re.search(r"isCompleted\(\)|addCondCompletedQuest", win))
	f["quest_refs"] = sorted([k, v] for k, v in refs.items())

	# Conditions: level, race, class.
	mins, maxs = set(), set()
	for nm in ("MIN_LEVEL", "MIN_LVL"):
		if isinstance(p.consts.get(nm), int):
			mins.add(p.consts[nm])
	for nm in ("MAX_LEVEL", "MAX_LVL"):
		if isinstance(p.consts.get(nm), int):
			maxs.add(p.consts[nm])
	for m in re.finditer(r"addCondMinLevel\(\s*(\w+)", src):
		v = p.eval_num(m.group(1))
		if isinstance(v, int):
			mins.add(v)
	for m in re.finditer(r"addCondMaxLevel\(\s*(\w+)", src):
		v = p.eval_num(m.group(1))
		if isinstance(v, int):
			maxs.add(v)
	for m in re.finditer(r"addCondLevel\(\s*(\w+)\s*,\s*(\w+)", src):
		a, b = p.eval_num(m.group(1)), p.eval_num(m.group(2))
		if isinstance(a, int):
			mins.add(a)
		if isinstance(b, int):
			maxs.add(b)
	if not mins and not maxs:
		talk = p.method_body("onTalk")
		c = re.search(r"case\s+State\.CREATED\s*:(.*?)(case\s+State\.|default\s*:|$)", talk, re.S)
		zone = c.group(1) if c else talk
		for m in re.finditer(r"getLevel\(\)\s*(<=|>=|<|>)\s*(\w+)", zone):
			v = p.eval_num(m.group(2))
			if not isinstance(v, int):
				f["unparsed"].append("level(%s %s)" % (m.group(1), m.group(2)))
				continue
			if m.group(1) in ("<", ">="):
				mins.add(v)
			else:
				maxs.add(v)
	f["min"] = min(mins) if len(mins) == 1 else None
	f["max"] = max(maxs) if len(maxs) == 1 else None
	if len(mins) > 1:
		f["unparsed"].append("min_level%s" % sorted(mins))
	if len(maxs) > 1:
		f["unparsed"].append("max_level%s" % sorted(maxs))
	races = set(re.findall(r"getRace\(\)\s*!=\s*Race\.(\w+)", src)) | set(re.findall(r"addCondRace\(\s*Race\.(\w+)", src))
	not_races = set(re.findall(r"addCondNotRace\(\s*Race\.(\w+)", src))
	race_eq = set(re.findall(r"getRace\(\)\s*==\s*Race\.(\w+)", src))
	f["races"] = sorted(races)
	f["not_races"] = sorted(not_races)
	if race_eq and not races:
		f["unparsed"].append("race_eq_check:%s" % ",".join(sorted(race_eq)))
	cls = set()
	for nm in re.findall(r"getPlayerClass\(\)\s*!=\s*PlayerClass\.(\w+)", src) + re.findall(r"addCondClassIds?\(\s*PlayerClass\.(\w+)", src):
		if nm in PLAYER_CLASS:
			cls.add(PLAYER_CLASS[nm][0])
		else:
			f["unparsed"].append("class(%s)" % nm)
	for v in re.findall(r"getPlayerClass\(\)\.getId\(\)\s*!=\s*(0[xX][0-9a-fA-F]+|\d+)", src):
		cls.add(int(v, 16) if v.lower().startswith("0x") else int(v))
	f["classes"] = sorted(cls)
	if re.search(r"isMageClass\(\)|getPlayerClass\(\)\.isMage\(\)", src):
		f["mage_check"] = True
	for m in re.finditer(r"\b(addCond\w+)\s*\(", src):
		if m.group(1) not in KNOWN_CONDS:
			f["unparsed"].append("condition %s" % m.group(1))
	f["unparsed"] = sorted(set(f["unparsed"]))
	return f


# ---------------------------------------------------------------- context

class Ctx:
	"""Everything the audit of one quest needs; the self-test builds its own."""

	def __init__(self, npcs, items, plan, kbq, facts, skip_reason, reach, datapack_ids, minions=None):
		self.minions = minions or {}  # minion id -> [(leader id, count)] from <minions> of the NPC templates
		self.dropped = set()          # items some monster drops or spoils (npcs.json)
		for n in npcs.values():
			for d in n.get("drop", []) + n.get("spoil", []):
				self.dropped.add(d["id"])
		self.npcs = npcs
		self.items = items
		self.plan = plan
		self.kbq = kbq
		self.facts = facts
		self.skip_reason = skip_reason
		self.reach = reach
		self.datapack_ids = datapack_ids
		self.reward_by_item = defaultdict(set)
		for qid, q in kbq.items():
			for it in (q.get("rewards") or {}).get("items", []):
				self.reward_by_item[it["id"]].add(qid)
		for qid, f in facts.items():
			if f:
				for iid in f["gives_npc"]:
					if iid not in f["qitems"]:
						self.reward_by_item[iid].add(qid)


def npc_label(ctx, nid):
	n = ctx.npcs.get(nid)
	return "%s (%d)" % (n["name"], nid) if n else str(nid)


def item_label(ctx, iid):
	it = ctx.items.get(iid)
	return "%s (%d)" % (it["name"], iid) if it else str(iid)


def spawn_total(n):
	return sum(s.get("count", 1) for s in (n or {}).get("spawns", []))


def minion_total(ctx, nid):
	"""Spawns of a monster that comes as a minion of spawned leaders (leader spawns x minion count)."""
	return sum(spawn_total(ctx.npcs.get(lead)) * cnt for lead, cnt in ctx.minions.get(nid, []))


def all_spawns(ctx, nid):
	return spawn_total(ctx.npcs.get(nid)) + minion_total(ctx, nid)


def audit_quest(qid, ctx):
	findings = []

	def add(code, step, what, detail=""):
		findings.append({"code": code, "step": step, "what": what, "detail": detail, "sev": "error" if code in ERRORS else "warn"})

	plan = ctx.plan.get(qid)
	f = ctx.facts.get(qid)
	kq = ctx.kbq.get(qid) or {}
	name = (plan or {}).get("name") or kq.get("name") or (f or {}).get("dir") or str(qid)
	if f is None:
		add("UNPARSED", None, "script", "no script directory Q%05d_* in the datapack" % qid)
	else:
		for u in f["unparsed"]:
			add("UNPARSED", None, u, "the regular expressions cannot read it reliably")
	spawned = set((f or {}).get("spawned", []))
	spawn_unparsed = bool((f or {}).get("spawn_unparsed"))

	def no_spawn(nid, step, error_code, role):
		if nid in spawned:
			add("SCRIPT_SPAWN", step, npc_label(ctx, nid), "%s has no regular spawn; the script spawns it (addSpawn)" % role)
		elif plan_step_spawned(step):
			add("SCRIPT_SPAWN", step, npc_label(ctx, nid), "%s has no regular spawn; the plan marks the step quest_spawned" % role)
		elif spawn_unparsed:
			add("UNPARSED", step, "addSpawn", "%s %s has no regular spawn; the script has addSpawn(%s) the audit cannot read"
				% (role, npc_label(ctx, nid), ", ".join(f["spawn_unparsed"])))
		else:
			add(error_code, step, npc_label(ctx, nid), "%s has no spawn in npcs.json and the script does not spawn it" % role)

	def plan_step_spawned(step):
		if not plan or step is None:
			return False
		return any(st.get("cond") == step and st.get("quest_spawned") for st in plan["steps"])

	def check_npc(nid, step, xyz, role):
		n = ctx.npcs.get(nid)
		if not n:
			add("NPC_MISSING", step, str(nid), "%s is not in npcs.json" % role)
		elif not n.get("spawns"):
			no_spawn(nid, step, "NPC_NO_SPAWN", role)
		elif xyz:
			d = min(dist2(xyz, (s["x"], s["y"])) for s in n["spawns"])
			if d > NEAR_SPAWN:
				add("NPC_FAR_FROM_SPAWN", step, npc_label(ctx, nid), "%s: plan point %s is %d from the nearest spawn (limit %d)" % (role, xyz[:3], d, NEAR_SPAWN))

	# 1. In the plan or not.
	if plan is None:
		code, why = ctx.skip_reason(qid)
		add("NOT_IN_PLAN", None, code, why)
		if f and f["start"]:
			# Skipped quest: one finding only when no start NPC of the script exists with a spawn (several start NPCs are alternatives).
			if not any(ctx.npcs.get(nid, {}).get("spawns") or nid in spawned for nid in f["start"]):
				missing = [nid for nid in f["start"] if nid not in ctx.npcs]
				if len(missing) == len(f["start"]):
					add("NPC_MISSING", None, ", ".join(map(str, missing)), "no start NPC of the script is in npcs.json")
				else:
					add("NPC_NO_SPAWN", None, ", ".join(npc_label(ctx, nid) for nid in f["start"]), "no start NPC of the script has a spawn or an addSpawn")
	# 7. Prerequisites (both kinds of quests).
	if f:
		for oid, completed in f["quest_refs"]:
			oname = (ctx.kbq.get(oid) or {}).get("name") or (ctx.plan.get(oid) or {}).get("name") or "?"
			add("PREREQ", None, "quest %d %s" % (oid, oname), "the script checks that quest is completed" if completed else "the script reads that quest's state (not proven to be completed-only)")
		own = set(f["qitems"]) | set(f["gives_any"]) | {ADENA}
		for iid in f["checked"]:
			if iid in own:
				continue
			src_q = sorted(ctx.reward_by_item.get(iid, set()) - {qid})
			it = ctx.items.get(iid) or {}
			if not it.get("quest") and iid in ctx.dropped:
				continue  # a material / thing monsters drop or spoil: not tied to another quest
			if src_q:
				add("PREREQ", None, "item %s" % item_label(ctx, iid), "given by quest %s" % ", ".join(map(str, src_q)))
			elif it.get("quest"):
				add("PREREQ", None, "item %s" % item_label(ctx, iid), "a quest item of another script; no quest in quests.json gives it")
	if plan is None:
		return finish(qid, name, kq.get("min_level"), kq.get("max_level"), findings, False, "NOT_EVALUATED")

	qmin, qmax = plan.get("min") or 1, plan.get("max")
	cap = qmax if qmax else qmin + NO_MAX_SPAN
	# 6. Conditions of the script against the plan.
	if f:
		if f["min"] is not None and f["min"] != qmin:
			add("COND_MISMATCH", None, "min level", "script %d, plan %d" % (f["min"], qmin))
		if f["max"] is not None and f["max"] != qmax:
			add("COND_MISMATCH", None, "max level", "script %d, plan %s" % (f["max"], qmax))
		prace = set(plan.get("races") or [])
		if f["races"] and set(f["races"]) != prace:
			add("COND_MISMATCH", None, "race", "script only %s, plan %s" % (",".join(f["races"]), ",".join(sorted(prace)) or "every race"))
		bad = set(f["not_races"]) & prace if prace else set(f["not_races"])
		if bad:
			add("COND_MISMATCH", None, "race", "script excludes %s, plan %s" % (",".join(sorted(bad)), ",".join(sorted(prace)) or "every race"))
		pcls = set(plan.get("classes") or [])
		if f["classes"] and set(f["classes"]) != pcls:
			add("COND_MISMATCH", None, "class", "script only %s, plan %s" % (",".join(CLASS_BY_ID.get(c, (str(c),))[0] for c in f["classes"]),
				",".join(CLASS_BY_ID.get(c, (str(c),))[0] for c in sorted(pcls)) or "every class"))
		if f.get("mage_check") and not pcls:
			add("UNPARSED", None, "mage_or_fighter_check", "the script tests isMageClass; the plan allows every class")
	# 2. NPCs.
	st0 = plan.get("start") or {}
	check_npc(st0.get("npc"), None, st0.get("xyz"), "start NPC")
	plan_mobs = set()
	for st in plan.get("steps", []):
		cond = st.get("cond")
		if st.get("npc") and st.get("do") != "meet":  # ADR-0137: that NPC is spawned by the script at the kill.
			check_npc(st["npc"], cond, st.get("xyz") if st.get("do") == "talk" else None, "step NPC")
		mobs = set()
		if st.get("do") == "hunt":
			for it in st.get("items", []):
				mobs |= set(it.get("mobs", []))
		elif st.get("do") in ("kill", "meet"):
			mobs |= set(st.get("mobs", []))
		mobs |= set(st.get("spawned_by", []))
		plan_mobs |= mobs
		if not mobs:
			continue
		# 3. Monsters.
		spawned_mobs = [m for m in mobs if all_spawns(ctx, m) > 0]
		for m in sorted(mobs):
			n = ctx.npcs.get(m)
			if not n:
				add("MOB_MISSING", cond, str(m), "monster is not in npcs.json")
			elif not n.get("spawns") and minion_total(ctx, m) == 0:
				role = "monster (%d other monster(s) of the step have spawns)" % len(spawned_mobs) if spawned_mobs else "monster (no monster of the step has a spawn)"
				no_spawn(m, cond, "MOB_NO_SPAWN", role)
		known = [ctx.npcs[m] for m in sorted(mobs) if m in ctx.npcs and isinstance(ctx.npcs[m].get("level"), int)]
		high = [n for n in known if n["level"] > cap + LEVEL_SLACK]
		if high:
			add("MOB_TOO_HIGH", cond, ", ".join("%s Lv%d" % (npc_label(ctx, n["id"]), n["level"]) for n in high),
				"cap %d (%s) + %d" % (cap, "max" if qmax else "min+%d" % NO_MAX_SPAN, LEVEL_SLACK))
		if known and all(n.get("aggro") is True and n["level"] >= qmin + DANGER_OVER_MIN for n in known):
			add("MOB_DANGEROUS", cond, ", ".join("%s Lv%d" % (npc_label(ctx, n["id"]), n["level"]) for n in known),
				"every monster of the step is aggressive and at least min %d + %d" % (qmin, DANGER_OVER_MIN))
		# 8. Capacity.
		total = sum(all_spawns(ctx, m) for m in mobs)
		if total < LOW_CAP:
			add("LOW_CAPACITY", cond, str(total), "spawns of the step monsters %s (limit %d)" % (sorted(mobs), LOW_CAP))
		# 4. Item sources and kill ids.
		if f:
			kills = set(f["kill"]) | set(f["attack"])
			extra = sorted(mobs - kills)
			if extra and not f["kill_unparsed"]:
				add("KILL_ID_MISMATCH", cond, "plan monster not in addKillId", ", ".join(npc_label(ctx, m) for m in extra))
			for it in (st.get("items", []) if st.get("do") == "hunt" else []):
				iid = it["id"]
				imobs = set(it.get("mobs", []))
				info = ctx.items.get(iid) or {}
				quest_item = bool(info.get("quest")) or iid in set(plan.get("quest_items", [])) or iid in set(f["qitems"])
				by_kill = iid in set(f["gives_any"]) - set(f["gives_npc"]) or iid in set(f["gives_kill"])
				if quest_item:
					if (by_kill and imobs & kills) or iid in set(f["gives_npc"]):
						continue
					# The KB's own script reading (build_kb / kb_quests: collect.from_npcs) ties the item to addKillId monsters of the step.
					kb_from = set(next((c.get("from_npcs") or [] for c in kq.get("collect", []) if c.get("item") == iid), []))
					if kb_from & imobs & kills:
						continue
					if f["kill_unparsed"] or (iid not in set(f["gives_any"]) and f["opaque_kill"] and imobs & kills):
						add("UNPARSED", cond, "item source %s" % item_label(ctx, iid), "no give call names it; the script has give calls the audit cannot read")
					else:
						why = "given in onKill but no step monster is in addKillId" if by_kill else "no give call of the script names it"
						add("ITEM_NO_SOURCE", cond, item_label(ctx, iid), why)
				else:
					drops = any(iid in {d["id"] for d in (ctx.npcs.get(m) or {}).get("drop", []) + (ctx.npcs.get(m) or {}).get("spoil", [])} for m in imobs)
					if not drops and iid not in set(f["gives_any"]):
						add("ITEM_NO_SOURCE", cond, item_label(ctx, iid), "not a quest item; no step monster drops or spoils it and the script does not give it")
	if f and not f["kill_unparsed"]:
		missing = sorted((set(f["kill"]) | set(f["attack"])) - plan_mobs)
		if missing:
			add("KILL_ID_MISMATCH", None, "script kill id not in the plan", ", ".join(npc_label(ctx, m) for m in missing))
	# 9. Reachability.
	if ctx.reach is None:
		reach = "NOT_EVALUATED"
	else:
		fails = ctx.reach["fails"].get(qid, [])
		for r in fails:
			add("UNREACHABLE", r.get("cond"), "cond %s" % r.get("cond"), "%s, %s -> %s, d %s (reach_report)" % (r.get("reason"), r.get("from"), r.get("to"), r.get("d")))
		for r in ctx.reach["far"].get(qid, []):
			add("REACH_FAR", r.get("cond"), "cond %s" % r.get("cond"), "way cost %s over 60 000 (reach_report over60k)" % r.get("cost"))
		reach = "FAIL" if fails else "OK"
	return finish(qid, name, qmin, qmax, findings, True, reach)


def finish(qid, name, qmin, qmax, findings, in_plan, reach):
	if not in_plan:
		verdict = "SKIP"
	elif any(x["code"] in ERRORS for x in findings):
		verdict = "FAIL"
	elif findings:
		verdict = "WARN"
	else:
		verdict = "OK"
	return {"id": qid, "name": name, "inPlan": in_plan, "verdict": verdict, "min": qmin, "max": qmax, "reach": reach, "findings": findings}


# ---------------------------------------------------------------- loading the real data

class RealData:
	def __init__(self, kb, datapack, reach_path):
		for nm in ("quest_plan.json", "quests.json", "quest_journal.json", "npcs.json", "items.json"):
			if not os.path.isfile(os.path.join(kb, nm)):
				raise RuntimeError("missing %s" % os.path.join(kb, nm))
		if not os.path.isfile(datapack):
			raise RuntimeError("missing %s" % datapack)
		self.plan = {q["id"]: q for q in load_json(os.path.join(kb, "quest_plan.json"))["quests"]}
		self.kbq = {q["id"]: q for q in load_json(os.path.join(kb, "quests.json"))["quests"]}
		self.journal = {q["id"]: q for q in load_json(os.path.join(kb, "quest_journal.json"))["quests"]}
		self.npcs = {n["id"]: n for n in load_json(os.path.join(kb, "npcs.json"))["npcs"]}
		self.items = {i["id"]: i for i in load_json(os.path.join(kb, "items.json"))["items"]}
		zf = zipfile.ZipFile(datapack)
		names = zf.namelist()
		root = ""
		for n in names:
			m = re.match(r"(.*?)scripts/quests/", n)
			if m:
				root = m.group(1)
				break
		dirs = defaultdict(list)
		for n in names:
			m = re.match(re.escape(root) + r"scripts/quests/(Q(\d+)_[^/]+)/[^/]+\.java$", n)
			if m:
				dirs[(int(m.group(2)), m.group(1))].append(n)
		self.dirs = {}
		self.facts = {}
		for (qid, d), files in sorted(dirs.items()):
			self.dirs[qid] = d
			self.facts[qid] = parse_script(d, [(fn, zf.read(fn).decode("utf-8", "replace")) for fn in sorted(files)])
		self.datapack_ids = set(self.dirs)
		# Minions of the NPC templates (stats/npcs/*.xml: <npc id="LEADER"> ... <minions><npc id="M" count="N" .../></minions>):
		# a monster that spawns only with its leader has no own spawn in npcs.json.
		self.minions = defaultdict(list)
		for n in names:
			if n.startswith(root + "stats/npcs/") and n.endswith(".xml"):
				text = re.sub(r"<!--.*?-->", "", zf.read(n).decode("utf-8", "replace"), flags=re.S)
				for blk in re.finditer(r"<npc\s+id=\"(\d+)\"[^>]*(?<!/)>(.*?)</npc>", text, re.S):
					for mm in re.finditer(r"<minions[^>]*>(.*?)</minions>", blk.group(2), re.S):
						for tag in re.finditer(r"<npc\s+([^>]*?)/?>", mm.group(1)):
							mid = re.search(r"\bid=\"(\d+)\"", tag.group(1))
							cnt = re.search(r"\bcount=\"(\d+)\"", tag.group(1))
							if mid:
								self.minions[int(mid.group(1))].append((int(blk.group(1)), int(cnt.group(1)) if cnt else 1))
		self.reach_name = "NOT_EVALUATED"
		self.reach = None
		if reach_path and os.path.isfile(reach_path):
			rr = load_json(reach_path)
			fails, far = defaultdict(list), defaultdict(list)
			for r in rr.get("fails", []):
				if r.get("kind") == "QUEST":
					fails[r["id"]].append(r)
			for r in rr.get("over60k", []):
				if r.get("kind") == "QUEST":
					far[r["id"]].append(r)
			self.reach = {"fails": fails, "far": far}
			self.reach_name = os.path.basename(reach_path)
		self._builder = None
		self._kb = kb
		self._datapack = datapack

	def skip_reason(self, qid):
		if qid not in self.kbq:
			return "NO_KB_RECORD", "no record in kb/quests.json (build_kb did not read the script)"
		j = self.journal.get(qid)
		if not j:
			return "NO_JOURNAL", "no entry in kb/quest_journal.json (client questname-e)"
		if not j.get("on_server"):
			return "NOT_ON_SERVER", "the client journal marks it not on the server"
		try:
			if self._builder is None:
				self._builder = kb_quest_plan.Builder(self._kb, self._datapack)
			rec, why = self._builder.build_quest(qid)
		except Exception as e:  # the generator itself failed on this quest - say it, do not guess
			return "GENERATOR_ERROR", "kb_quest_plan.Builder.build_quest raised %s: %s" % (type(e).__name__, e)
		if rec is not None:
			return "PLAN_STALE", "kb_quest_plan would include it now - quest_plan.json is older than the KB / generator"
		if why.startswith("mini-game"):
			m = kb_quest_plan.SKIP_SCRIPTS.search(self.kbq[qid]["script"].rsplit("/", 1)[-1])
			return "MINIGAME_OR_KIND", "%s (script name matches %s)" % (why, m.group(0) if m else "?")
		if why.startswith("not for bots"):
			return "NOT_FOR_BOTS", why
		if why.startswith("start NPC"):
			return "START_NO_SPAWN", why
		return "PLAN_PROBLEMS", why

	def ctx(self, npcs=None):
		return Ctx(npcs if npcs is not None else self.npcs, self.items, self.plan, self.kbq, self.facts, self.skip_reason, self.reach, self.datapack_ids,
				self.minions)


def run_all(ctx, ids):
	return [audit_quest(qid, ctx) for qid in ids]


def summarize(results):
	cnt = Counter(r["verdict"] for r in results)
	by = Counter(x["code"] for r in results for x in r["findings"])
	skip = Counter(x["what"] for r in results for x in r["findings"] if x["code"] == "NOT_IN_PLAN")
	return {"quests": len(results), "ok": cnt["OK"], "warn": cnt["WARN"], "fail": cnt["FAIL"], "skip": cnt["SKIP"],
			"byFinding": dict(sorted(by.items())), "skipReasons": dict(sorted(skip.items()))}


def write_report(path, data, results, summary):
	head = {"format": 1, "made": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
			"source": {"plan_quests": len(data.plan), "datapack_quests": len(data.datapack_ids), "reach": data.reach_name},
			"summary": summary}
	os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
	tmp = path + ".tmp"
	with open(tmp, "w", encoding="utf-8", newline="\n") as fo:
		fo.write("{\n")
		for k in ("format", "made", "source", "summary"):
			fo.write('"%s": %s,\n' % (k, json.dumps(head[k], ensure_ascii=False)))
		fo.write('"quests": [\n')
		fo.write(",\n".join(json.dumps(r, ensure_ascii=False, separators=(",", ":")) for r in results))
		fo.write("\n]\n}\n")
	json.loads(open(tmp, encoding="utf-8").read())  # the report must parse before it replaces the old one
	os.replace(tmp, path)


def short(r, limit=6):
	parts = []
	for x in r["findings"]:
		s = x["code"] + ":" + str(x["what"])
		if x["step"] is not None:
			s += "@" + str(x["step"])
		parts.append(s)
	more = len(parts) - limit
	return "; ".join(parts[:limit]) + (" (+%d more)" % more if more > 0 else "")


def main_run(a):
	data = RealData(a.kb, a.datapack, a.reach)
	ids = sorted(set(data.datapack_ids) | set(data.kbq) | set(data.plan))
	ctx = data.ctx()
	results = run_all(ctx, ids)
	summary = summarize(results)
	write_report(a.out, data, results, summary)
	print("plan quests %d, datapack quest scripts %d, kb quests %d, audited %d; reach: %s" % (len(data.plan), len(data.datapack_ids), len(data.kbq), len(ids), data.reach_name))
	print("byFinding: " + ", ".join("%s=%d" % kv for kv in summary["byFinding"].items()))
	print("skipReasons: " + ", ".join("%s=%d" % kv for kv in summary["skipReasons"].items()))
	print("worst quests of STATUS E9:")
	by_id = {r["id"]: r for r in results}
	for qid in WORST:
		r = by_id.get(qid)
		if not r:
			print("  %4d  (not in datapack / kb)" % qid)
			continue
		print("  %4d  %-4s %-40s %s" % (qid, r["verdict"], r["name"][:40], short(r, 8)))
	print("report: %s" % os.path.abspath(a.out))
	print("QUEST AUDIT DONE quests=%d ok=%d warn=%d fail=%d skip=%d" % (summary["quests"], summary["ok"], summary["warn"], summary["fail"], summary["skip"]))
	return 0


def main_dump(a):
	data = RealData(a.kb, a.datapack, a.reach)
	qid = int(a.dump)
	print(json.dumps(data.facts.get(qid), ensure_ascii=False, indent=1))
	r = audit_quest(qid, data.ctx())
	print(json.dumps(r, ensure_ascii=False, indent=1))
	print("QUEST AUDIT DONE quests=1 ok=%d warn=%d fail=%d skip=%d" % tuple(int(r["verdict"] == v) for v in ("OK", "WARN", "FAIL", "SKIP")))
	return 0


# ---------------------------------------------------------------- self-test

MINI_SCRIPT = """
package quests.%(dir)s;
public class %(dir)s extends Quest
{
	private static final int STARTER = %(start)d;
	private static final int MOB = %(mob)d;
	private static final int ITEM = %(item)d;
	private static final int MIN_LEVEL = %(min)d;
	public %(dir)s()
	{
		super(%(id)d);
		addStartNpc(STARTER);
		addTalkId(STARTER);
		addKillId(MOB);
		registerQuestItems(ITEM);
	}
	@Override
	public String onTalk(Npc npc, Player player)
	{
		%(talk)s
		return null;
	}
	@Override
	public String onKill(Npc npc, Player player, boolean isSummon)
	{
		giveItemRandomly(player, npc, ITEM, 1, 10, 0.5, true);
		%(kill)s
		return null;
	}
}
"""


def mini_facts(qid, start, mob, item, minl=1, talk="", kill=""):
	d = "Q%05d_Mini%d" % (qid, qid)
	return parse_script(d, [(d + ".java", MINI_SCRIPT % {"dir": d, "id": qid, "start": start, "mob": mob, "item": item, "min": minl, "talk": talk, "kill": kill})])


def mini_plan(qid, start, mob, item, minl=1, maxl=None, races=None, cond_kind="hunt"):
	step = {"cond": 1, "do": "hunt", "items": [{"id": item, "count": 5, "mobs": [mob], "name": "x"}], "spots": []}
	if cond_kind == "kill":
		step = {"cond": 1, "do": "kill", "mobs": [mob], "spots": []}
	return {"id": qid, "name": "Mini %d" % qid, "min": minl, "max": maxl, "classes": [], "races": races or [],
			"start": {"npc": start, "xyz": [0, 0, 0]}, "steps": [step, {"cond": 2, "do": "talk", "npc": start, "xyz": [0, 0, 0]}], "quest_items": [item]}


def selftest(a):
	checks, failed = [0], []

	def check(cond, label):
		checks[0] += 1
		if not cond:
			failed.append(label)
			print("  FAIL " + label)

	def codes(r):
		return {x["code"] for x in r["findings"]}

	def sp(x, cnt):
		return [{"x": x, "y": 0, "z": 0, "count": cnt}]
	npcs = {
		100: {"id": 100, "name": "Starter", "type": "Folk", "spawns": sp(0, 1)},
		101: {"id": 101, "name": "Ghost", "type": "Folk", "spawns": []},
		200: {"id": 200, "name": "Wolf", "type": "Monster", "level": 10, "aggro": False, "spawns": sp(500, 3)},
		201: {"id": 201, "name": "Bear", "type": "Monster", "level": 12, "aggro": False, "spawns": sp(900, 10)},
		202: {"id": 202, "name": "Dragon", "type": "Monster", "level": 60, "aggro": True, "spawns": sp(900, 10)},
		203: {"id": 203, "name": "Spirit", "type": "Monster", "level": 11, "aggro": False, "spawns": []},
	}
	items = {5001: {"id": 5001, "name": "Fang", "quest": True}, 5002: {"id": 5002, "name": "Claw", "quest": True},
			6001: {"id": 6001, "name": "Necklace", "quest": False}}
	plan, facts, kbq = {}, {}, {}
	# 9001: start NPC without a spawn, 3 wolf spawns -> FAIL NPC_NO_SPAWN + LOW_CAPACITY
	plan[9001] = mini_plan(9001, 101, 200, 5001)
	facts[9001] = mini_facts(9001, 101, 200, 5001)
	# 9002: the plan hunts Claw from bears, the script gives Fang for wolves -> ITEM_NO_SOURCE + KILL_ID_MISMATCH
	plan[9002] = mini_plan(9002, 100, 201, 5002)
	facts[9002] = mini_facts(9002, 100, 200, 5001)
	# 9003: prerequisite - reads quest 9004 and checks the necklace quest 9004 gives -> PREREQ (both)
	plan[9003] = mini_plan(9003, 100, 201, 5001)
	facts[9003] = mini_facts(9003, 100, 201, 5001, talk="final QuestState qs4 = player.getQuestState(Q09004_Mini9004.class.getSimpleName()); "
		"if ((qs4 == null) || !qs4.isCompleted() || !hasQuestItems(player, 6001)) { return null; }")
	kbq[9004] = {"id": 9004, "name": "Mini 9004", "rewards": {"items": [{"id": 6001, "count": 1}]}}
	# 9005: not in the plan -> SKIP
	facts[9005] = mini_facts(9005, 100, 201, 5001)
	# 9006: clean quest -> OK (positive control)
	plan[9006] = mini_plan(9006, 100, 201, 5001)
	facts[9006] = mini_facts(9006, 100, 201, 5001)
	# 9007: dragon Lv60 aggressive for a Lv1-10 quest -> MOB_TOO_HIGH + MOB_DANGEROUS (warnings only)
	plan[9007] = mini_plan(9007, 100, 202, 5001, 1, 10)
	facts[9007] = mini_facts(9007, 100, 202, 5001)
	# 9008: monster only from the script (addSpawn) -> SCRIPT_SPAWN, not MOB_NO_SPAWN; capacity 0
	plan[9008] = mini_plan(9008, 100, 203, 5001)
	facts[9008] = mini_facts(9008, 100, 203, 5001, kill="addSpawn(MOB, npc, true, 60000);")
	# 9009: script MIN_LEVEL 20 and orcs only, the plan 15 and every race -> COND_MISMATCH
	plan[9009] = mini_plan(9009, 100, 201, 5001, 15)
	facts[9009] = mini_facts(9009, 100, 201, 5001, 20, talk="if (player.getRace() != Race.ORC) { return null; }")
	# 9010: a failed reach pair -> UNREACHABLE (FAIL)
	plan[9010] = mini_plan(9010, 100, 201, 5001)
	facts[9010] = mini_facts(9010, 100, 201, 5001)
	# 9011: monster of the plan does not exist -> MOB_MISSING; start point far from the spawn -> NPC_FAR_FROM_SPAWN
	plan[9011] = mini_plan(9011, 100, 299, 5001)
	plan[9011]["start"]["xyz"] = [5000, 0, 0]
	facts[9011] = mini_facts(9011, 100, 299, 5001)
	# 9012: a monster without own spawns that comes as a minion (2 per leader) of the bear (10 spawns) -> no MOB_NO_SPAWN, capacity 20
	npcs[204] = {"id": 204, "name": "Cub", "type": "Monster", "level": 11, "aggro": False, "spawns": []}
	plan[9012] = mini_plan(9012, 100, 204, 5001)
	facts[9012] = mini_facts(9012, 100, 204, 5001)
	# 9013: not in the plan, its only start NPC has no spawn -> one NPC_NO_SPAWN, still SKIP
	facts[9013] = mini_facts(9013, 101, 201, 5001)
	for q in plan.values():
		kbq.setdefault(q["id"], {"id": q["id"], "name": q["name"], "rewards": {"items": []}})
	reach = {"fails": {9010: [{"cond": 1, "reason": "NO_GRAPH_WAY", "from": {}, "to": {}, "d": 1}]}, "far": {}}
	ctx = Ctx(npcs, items, plan, kbq, facts, lambda q: ("NOT_FOR_BOTS", "self-test reason"), reach, set(facts), {204: [(201, 2)]})
	loop_src = ("public class Q09020_Loop extends Quest {\n\tprivate static final int[][] DROPS = {{20001, 5001}, {20002, 5001}};\n"
		"\tprivate static final int[] MOBS = {20003, 20004};\n\tpublic Q09020_Loop() {\n\t\tsuper(9020);\n"
		"\t\tfor (int[] row : DROPS) { addKillId(row[0]); }\n\t\tfor (int id : MOBS) { addAttackId(id); }\n"
		"\t\tfor (int npcId = 30001; npcId <= 30003; npcId++) { addTalkId(npcId); }\n\t\taddStartNpc(someLocal);\n\t}\n}\n")
	lf = parse_script("Q09020_Loop", [("Q09020_Loop.java", loop_src)])
	check(lf["kill"] == [20001, 20002] and lf["attack"] == [20003, 20004] and lf["talk"] == [30001, 30002, 30003], "parser: loop variables of addKillId / addAttackId / addTalkId")
	check(lf["kill_unparsed"] is False and any(u.startswith("addStartNpc(someLocal") for u in lf["unparsed"]), "parser: an unreadable argument is UNPARSED, not dropped")
	r = {qid: audit_quest(qid, ctx) for qid in sorted(set(plan) | set(facts))}
	check(facts[9001]["kill"] == [200] and facts[9001]["start"] == [101] and facts[9001]["qitems"] == [5001], "parser: addKillId / addStartNpc / registerQuestItems")
	check(5001 in facts[9001]["gives_kill"], "parser: giveItemRandomly in onKill is a kill-side give")
	check(facts[9001]["min"] == 1 and facts[9009]["min"] == 20 and facts[9009]["races"] == ["ORC"], "parser: MIN_LEVEL and race")
	check(facts[9008]["spawned"] == [203], "parser: addSpawn(MOB, ...)")
	check(r[9001]["verdict"] == "FAIL" and "NPC_NO_SPAWN" in codes(r[9001]), "9001 start NPC without spawn -> FAIL NPC_NO_SPAWN")
	check(any(x["code"] == "LOW_CAPACITY" and x["what"] == "3" for x in r[9001]["findings"]), "9001 three spawns -> LOW_CAPACITY:3")
	check(r[9002]["verdict"] == "FAIL" and "ITEM_NO_SOURCE" in codes(r[9002]), "9002 item without a source -> FAIL ITEM_NO_SOURCE")
	check(sum(1 for x in r[9002]["findings"] if x["code"] == "KILL_ID_MISMATCH") == 2, "9002 addKillId mismatch both ways")
	pre = [x["what"] for x in r[9003]["findings"] if x["code"] == "PREREQ"]
	check(any(w.startswith("quest 9004") for w in pre) and any("6001" in w for w in pre), "9003 PREREQ quest 9004 and item 6001")
	check(r[9003]["verdict"] == "WARN", "9003 prerequisites are warnings")
	check(r[9005]["verdict"] == "SKIP" and not r[9005]["inPlan"] and any(x["code"] == "NOT_IN_PLAN" and x["what"] == "NOT_FOR_BOTS" for x in r[9005]["findings"]),
		"9005 not in plan -> SKIP NOT_IN_PLAN:NOT_FOR_BOTS")
	check(r[9006]["verdict"] == "OK" and r[9006]["reach"] == "OK", "9006 clean quest -> OK")
	check(r[9007]["verdict"] == "WARN" and {"MOB_TOO_HIGH", "MOB_DANGEROUS"} <= codes(r[9007]), "9007 MOB_TOO_HIGH + MOB_DANGEROUS")
	check("SCRIPT_SPAWN" in codes(r[9008]) and "MOB_NO_SPAWN" not in codes(r[9008]) and r[9008]["verdict"] == "WARN", "9008 SCRIPT_SPAWN is a warning")
	check(sum(1 for x in r[9009]["findings"] if x["code"] == "COND_MISMATCH") == 2, "9009 COND_MISMATCH min level and race")
	check(r[9010]["verdict"] == "FAIL" and r[9010]["reach"] == "FAIL" and "UNREACHABLE" in codes(r[9010]), "9010 UNREACHABLE -> FAIL")
	check(r[9011]["verdict"] == "FAIL" and {"MOB_MISSING", "NPC_FAR_FROM_SPAWN"} <= codes(r[9011]), "9011 MOB_MISSING + NPC_FAR_FROM_SPAWN")
	check(r[9012]["verdict"] == "OK" and not ({"MOB_NO_SPAWN", "LOW_CAPACITY"} & codes(r[9012])), "9012 minion of a spawned leader -> spawns counted, OK")
	check(r[9013]["verdict"] == "SKIP" and sum(1 for x in r[9013]["findings"] if x["code"] == "NPC_NO_SPAWN") == 1, "9013 skipped quest without a start spawn -> one NPC_NO_SPAWN, SKIP")
	ctx_nr = Ctx(npcs, items, plan, kbq, facts, lambda q: ("X", "x"), None, set(facts))
	check(audit_quest(9010, ctx_nr)["reach"] == "NOT_EVALUATED" and audit_quest(9010, ctx_nr)["verdict"] == "OK", "no reach report -> NOT_EVALUATED, not an error")
	# Spoilage on the real data: remove the spawns of a real NPC / monster in a copy and the verdict must turn.
	try:
		data = RealData(a.kb, a.datapack, a.reach)
	except Exception as e:
		check(False, "real data loads (%s)" % e)
		data = None
	if data is not None:
		rctx = data.ctx()
		ids = sorted(data.plan)
		base = {qid: audit_quest(qid, rctx) for qid in ids}
		check(len(base) == len(data.plan) and len(base) > 0, "real plan audited (%d quests)" % len(base))
		cand = [qid for qid in ids if base[qid]["verdict"] in ("OK", "WARN") and data.npcs.get(data.plan[qid]["start"]["npc"], {}).get("spawns")
				and data.plan[qid]["start"]["npc"] not in set((data.facts.get(qid) or {}).get("spawned", []))
				and not (data.facts.get(qid) or {}).get("spawn_unparsed")]
		check(bool(cand), "a real quest without errors exists for the spoilage")
		if cand:
			qid = cand[0]
			nid = data.plan[qid]["start"]["npc"]
			spoiled = dict(data.npcs)
			spoiled[nid] = copy.deepcopy(data.npcs[nid])
			spoiled[nid]["spawns"] = []
			r2 = audit_quest(qid, data.ctx(spoiled))
			check(r2["verdict"] == "FAIL" and any(x["code"] == "NPC_NO_SPAWN" and str(nid) in x["what"] for x in r2["findings"]),
				"spoiled start NPC %d of quest %d: %s -> %s NPC_NO_SPAWN" % (nid, qid, base[qid]["verdict"], r2["verdict"]))
			check(data.npcs[nid]["spawns"], "the spoilage did not touch the loaded data")
		mcand = []
		for qid in ids:
			if base[qid]["verdict"] not in ("OK", "WARN"):
				continue
			fq = data.facts.get(qid) or {}
			if fq.get("spawn_unparsed"):
				continue
			for st in data.plan[qid]["steps"]:
				if st.get("do") == "hunt" and not st.get("quest_spawned"):
					for it in st["items"]:
						for m in it["mobs"]:
							if data.npcs.get(m, {}).get("spawns") and m not in set(fq.get("spawned", [])) and m not in data.minions:
								mcand.append((qid, m))
		check(bool(mcand), "a real hunt monster exists for the spoilage")
		if mcand:
			qid, m = mcand[0]
			spoiled = dict(data.npcs)
			spoiled[m] = copy.deepcopy(data.npcs[m])
			spoiled[m]["spawns"] = []
			r3 = audit_quest(qid, data.ctx(spoiled))
			check(r3["verdict"] == "FAIL" and any(x["code"] == "MOB_NO_SPAWN" and str(m) in x["what"] for x in r3["findings"]),
				"spoiled monster %d of quest %d: %s -> %s MOB_NO_SPAWN" % (m, qid, base[qid]["verdict"], r3["verdict"]))
		# The real 274 must show the necklace of 271 (STATUS E9 example) if the script checks it.
		if 274 in data.plan and 274 in data.facts:
			r274 = base[274]
			check(any(x["code"] == "PREREQ" and "271" in x["detail"] for x in r274["findings"]), "real 274: PREREQ item given by quest 271")
	if failed:
		print("QUEST AUDIT SELFTEST FAILED (%d of %d)" % (len(failed), checks[0]))
		return 1
	print("QUEST AUDIT SELFTEST ALL OK (%d)" % checks[0])
	return 0


def main():
	try:
		sys.stdout.reconfigure(encoding="utf-8", errors="replace")
	except Exception:
		pass
	ap = argparse.ArgumentParser()
	ap.add_argument("--kb", default=os.path.join(ROOT, "kb"))
	ap.add_argument("--datapack", default=os.path.join(ROOT, "kb", "source", "datapack.zip"))
	ap.add_argument("--reach", default=os.path.join(ROOT, "tools", "reach_test", "out", "reach_report.json"))
	ap.add_argument("--out", default=os.path.join(HERE, "out", "quest_audit.json"))
	ap.add_argument("--selftest", action="store_true")
	ap.add_argument("--dump", default=None)
	a = ap.parse_args()
	try:
		if a.selftest:
			return selftest(a)
		if a.dump:
			return main_dump(a)
		return main_run(a)
	except Exception as e:
		import traceback
		traceback.print_exc(file=sys.stdout)
		print(("QUEST AUDIT SELFTEST FAILED: " if a.selftest else "QUEST AUDIT FAILED: ") + "%s: %s" % (type(e).__name__, e))
		return 1


if __name__ == "__main__":
	sys.exit(main())
