"""ADR-0134: a step only a kill moves on must be a hunt / kill step of kb/quest_plan.json, not a talk.

python tools/quest_kill_steps_test/check.py [--plan <quest_plan.json>] [--data <datapack data folder>]
Reads the quest scripts of the core's datapack (L2J_Mobius) and the plan; changes nothing. Last line: QUEST KILL STEPS ALL OK (N).
"""
import argparse
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "kb" / "tools"))
from kb_common import strip_java_comments  # noqa: E402
from kb_quest_plan import Builder  # noqa: E402

# (quest, cond): why the step stays a talk.
KEPT = {
	(213, 16): "four items of four kinds of monsters",
	(229, 9): "Zeruel has no spawn, the script spawns him",
	(416, 9): "Durka Spirit has no spawn, the script spawns it",
}
FIXED = {(215, 10): 27117, (215, 13): 27118, (403, 5): 27038, (416, 14): 27319, (416, 16): 27319}


def main():
	ap = argparse.ArgumentParser()
	ap.add_argument("--plan", default=ROOT / "kb" / "quest_plan.json")
	ap.add_argument("--data", default=ROOT / "L2J_Mobius" / "L2J_Mobius_CT_0_Interlude" / "dist" / "game" / "data")
	a = ap.parse_args()
	plan = {q["id"]: q for q in json.loads(Path(a.plan).read_text(encoding="utf-8"))["quests"]}
	scripts = {p.stem: p for p in Path(a.data, "scripts", "quests").glob("Q*/Q*.java")}
	spawned = {n["id"] for n in json.loads((ROOT / "kb" / "npcs.json").read_text(encoding="utf-8"))["npcs"] if n.get("spawns")}
	checks, failed, seen = 0, [], set()

	def check(ok, text):
		nonlocal checks
		checks += 1
		if not ok:
			failed.append(text)
			print("FAIL", text)

	for qid, q in sorted(plan.items()):
		path = scripts.get(q["script"])
		check(path is not None, f"{qid}: no script {q['script']}")
		if path is None:
			continue
		conds = Builder.kill_conds(Builder, strip_java_comments(path.read_text(encoding="utf-8", errors="replace")))
		for st in q["steps"]:
			if st["cond"] not in conds:
				continue
			key = (qid, st["cond"])
			if key in KEPT:
				seen.add(key)
				continue
			check(st["do"] in ("hunt", "kill"), f"{qid} {q['name']} cond {st['cond']} «{st['title']}»: {st['do']}, but the script waits for a kill of {sorted(conds[st['cond']])}")
	for (qid, cond), mob in FIXED.items():
		st = next(s for s in plan[qid]["steps"] if s["cond"] == cond)
		check(st["do"] == "kill" and st.get("mobs") == [mob] and st.get("spots") and mob in spawned, f"{qid} cond {cond}: kill {mob} at its spawns")
	check(seen == set(KEPT), f"exceptions not met any more: {set(KEPT) - seen}")
	check(checks > 200, f"only {checks} checks")
	print(f"QUEST KILL STEPS FAILED: {len(failed)} of {checks}" if failed else f"QUEST KILL STEPS ALL OK ({checks})")
	return 1 if failed else 0


if __name__ == "__main__":
	sys.exit(main())
