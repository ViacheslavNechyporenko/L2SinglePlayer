#!/usr/bin/env python3
"""Who levels faster with whom (ADR-0114): reads party_stats.jsonl of the server (AiPartyStats), only reads.

    python tools/party_mix_test/report.py [--file <party_stats.jsonl>] [--log <debug.log> ...] [--selftest] [--min-bots 5] [--min-segments 8] [--min-hours 3]

The hours of one make-up are compared with the hours of the others under the same terms: the profession, a band of 3 levels, the grade of the weapon
and of the armour, the monsters (x1 - x4 HP), the experience rate. "+20 %" - so much more experience an hour than the average of these terms.
A make-up with fewer bots, segments or hours than asked is shown with "few data" - no conclusion.
The last line: "PARTY REPORT DONE segments=N hours=H mixes=M" (exit code 0) or "PARTY REPORT: no data" (1).
"""
import argparse
import json
import os
import re
import sys
from collections import defaultdict
from datetime import datetime

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SE = {42, 43, 112}
MIX = re.compile(r"N(\d+) F(\d+) H(\d+) C(\d+) B(\d+)")


def read(path):
    out, bad = [], 0
    for p in (path + ".1", path):
        if not os.path.exists(p):
            continue
        with open(p, encoding="utf-8") as f:
            for line in f:
                try:
                    s = json.loads(line)
                    if s["format"] == 1 and s["huntMs"] > 0 and MIX.fullmatch(s["mix"]):
                        out.append(s)
                    else:
                        bad += 1
                except (ValueError, KeyError, TypeError):
                    bad += 1
    return out, bad


def terms(s):
    return (s["cls"], s["lvl"] // 3, s["weapon"], s["armor"], s["hp"], s["rate"])


def compare(segs):
    """mix, hp -> [hours, segments, bots, weighted ratio, its weight, kills, deaths, rest]."""
    base = defaultdict(lambda: defaultdict(lambda: [0.0, 0.0]))
    for s in segs:
        b = base[terms(s)][s["mix"]]
        b[0] += s["exp"]
        b[1] += s["huntMs"] / 3.6e6
    rows = defaultdict(lambda: [0.0, 0, set(), 0.0, 0.0, 0, 0, 0.0])
    for s in segs:
        h = s["huntMs"] / 3.6e6
        r = rows[(s["mix"], s["hp"])]
        r[0] += h
        r[1] += 1
        r[2].add(s["bot"])
        r[5] += s["kills"]
        r[6] += s["deaths"]
        r[7] += s["restMs"] / 3.6e6
        rates = [e / x for e, x in base[terms(s)].values() if x > 0]
        mean = sum(rates) / len(rates)
        if len(rates) > 1 and mean > 0:  # Another make-up under the same terms: something to compare with.
            r[3] += h * (s["exp"] / h) / mean
            r[4] += h
    return rows


def words(mix):
    n, f, h, c, b = map(int, MIX.fullmatch(mix).groups())
    if n + f + h + c + b == 1:
        return "один"
    parts = [(n, "маг"), (f, "физ"), (h, "хил"), (c, "заливка"), (b, "баффер")]
    return " + ".join(f"{k} {w}" for k, w in parts if k)


LINE = re.compile(r"^(\S+ \S+?)[.,]\d+ GROUP\s+(\S+)\s+\| (.*)$")


def exits(paths):
    """How many of the joins ended within two minutes, by the GROUP lines of the debug logs."""
    events = []
    for path in paths:
        with open(path, encoding="utf-8", errors="replace") as f:
            for line in f:
                m = LINE.match(line.rstrip()) if " GROUP " in line[:40] else None
                if m:
                    events.append((datetime.strptime(m[1], "%Y-%m-%d %H:%M:%S"), m[2], m[3]))
    events.sort(key=lambda e: e[0])
    since, total, quick = {}, 0, 0
    for at, bot, text in events:
        if text.startswith("вступил в группу к "):
            since[bot] = at
        elif text.startswith(("вышел из группы", "группа распалась")) and bot in since:
            total += 1
            quick += (at - since.pop(bot)).total_seconds() <= 120
    return total, quick


def selftest():
    def seg(bot, mix, size, exp, **more):
        return dict(dict(format=1, bot=bot, mix=mix, size=size, cls=11, lvl=35, weapon=3, armor=1, hp=1, rate=10.0, huntMs=3600000, restMs=0, exp=exp, kills=60, deaths=0), **more)
    pair, solo = "N2 F0 H0 C1 B0", "N1 F0 H0 C0 B0"
    rows = compare([seg("a", pair, 3, 300), seg("b", pair, 3, 300), seg("c", solo, 1, 100), seg("d", solo, 1, 9000, weapon=5), seg("e", solo, 1, 1, rate=1.0)])
    a, b = rows[(pair, 1)], rows[(solo, 1)]
    ok = [abs(a[3] / a[4] - 1.5) < 1e-9, abs(b[3] / b[4] - 0.5) < 1e-9, b[4] == 1, b[0] == 3, len(a[2]) == 2, words(pair) == "2 маг + 1 заливка", words(solo) == "один"]
    print(f"PARTY REPORT SELFTEST {'ALL OK' if all(ok) else 'FAILED ' + str(ok)} ({len(ok)})")
    return 0 if all(ok) else 1


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    a = argparse.ArgumentParser()
    a.add_argument("--file", default=os.path.join(ROOT, "server", "game", "data", "aibots", "party_stats.jsonl"))
    a.add_argument("--log", nargs="*", help="debug.log and its older parts")
    a.add_argument("--selftest", action="store_true")
    a.add_argument("--min-bots", type=int, default=5)
    a.add_argument("--min-segments", type=int, default=8)
    a.add_argument("--min-hours", type=float, default=3)
    o = a.parse_args()
    if o.selftest:
        return selftest()
    segs, bad = read(o.file)
    if not segs:
        print(f"PARTY REPORT: no data ({o.file}, broken lines {bad})")
        return 1
    adult = [s for s in segs if s["lvl"] >= 20]
    print(f"{len(segs)} segments, {len({s['bot'] for s in segs})} bots, broken lines {bad}; from level 20 - {len(adult)}\n")
    print(f"{'состав':<34}{'мобы':>5}{'часы':>8}{'ботов':>7}{'опыт/ч к среднему':>20}{'убийств/ч':>11}{'смертей/ч':>11}{'отдых':>7}")
    for (mix, hp), r in sorted(compare(adult).items(), key=lambda e: -e[1][0]):
        few = len(r[2]) < o.min_bots or r[1] < o.min_segments or r[0] < o.min_hours
        ratio = "не с чем сравнить" if r[4] < 0.5 else f"{100 * (r[3] / r[4] - 1):+.0f} %"
        print(f"{words(mix):<34}{'x' + str(hp):>5}{r[0]:>8.1f}{len(r[2]):>7}{ratio:>20}{r[5] / r[0]:>11.0f}{r[6] / r[0]:>11.2f}{100 * r[7] / r[0]:>6.0f}%{'  мало данных' if few else ''}")

    def share(name, of, what, goal):
        whole = sum(s["huntMs"] / s["size"] for s in adult if of(s))
        part = sum(s["huntMs"] / s["size"] for s in adult if of(s) and what(s))
        print(f"  {name}: {'нет данных' if not whole else f'{100 * part / whole:.0f} %'} ({goal})")
    mix = {s["mix"]: tuple(map(int, MIX.fullmatch(s["mix"]).groups())) for s in adult}
    print("\nЦели (доля времени пати, от 20 уровня):")
    share("2+ мага без заливки", lambda s: mix[s["mix"]][0] >= 2, lambda s: mix[s["mix"]][3] == 0, "24.12 было 69 %, цель < 20 %")
    share("маги вместе с физами", lambda s: s["size"] > 1, lambda s: mix[s["mix"]][0] and mix[s["mix"]][1], "24.12 было 52 %, цель < 10 %")
    share("ШЕ качается одна", lambda s: s["cls"] in SE, lambda s: s["size"] == 1, "цель 0, кроме квеста на профессию")
    if o.log:
        total, quick = exits(o.log)
        print(f"  вышли из пати за 2 минуты: {'нет данных' if not total else f'{100 * quick / total:.0f} %'} из {total} (24.12 было 70 %, цель < 20 %)")
    print(f"\nPARTY REPORT DONE segments={len(segs)} hours={sum(s['huntMs'] for s in segs) / 3.6e6:.1f} mixes={len(mix)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
