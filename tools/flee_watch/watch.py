"""ADR-0121: runs from monsters, deaths and HP potions from debug*.log (collect and report only read them).

  watch.py collect --logs <server/game/log/aibots> --out <file.json> [--from "YYYY-MM-DD HH:MM"] [--to ...]
  watch.py report <file.json>            one run
  watch.py report <before.json> <after.json>
  watch.py clean --logs <...> [--hours 48]   deletes debug.N.log written before that (the only command that changes the logs)

collect squeezes a run (2 GB of logs, the server keeps the last 40 files) into one small file; report counts from it:
- a run away: a "PANIC at" line; it ended in death if a monster killed the bot within FLEE_S seconds, before the next run;
- hours: STATE lines, one per 3 s of a bot; "solo hunting" - mode HUNT, no party, out of a peace zone, autoplay on or fighting;
- potions: the "банок HP" counts of the COACH lines, the falls between two of them of one bot (both runs, every way of drinking);
  POTION lines are the potions of ADR-0121 only (none before it).
"--selftest" checks the counting on a made-up log.
"""
import argparse
import collections as C
import glob
import json
import os
import re
import sys
import tempfile
import time
from concurrent.futures import ProcessPoolExecutor
from datetime import datetime

FLEE_S = 60
STEP = 3 / 3600  # hours of one STATE line
STATE = re.compile(r'Lv(\d+) (\S+) HP (-?\d+)/(\d+)')
PANIC = re.compile(r'PANIC at \S+ HP (\d+)/(\d+), (\d+) monster')
KILLED = re.compile(r'killed by (.*?) at -?\d+,')
BAG = re.compile(r'банок HP (\d+)')
POTION = re.compile(r'HP potion (.*?) \((.*?)\): HP (\d+)/(\d+)')


def sec(l):
    return int(datetime.strptime(l[:19], '%Y-%m-%d %H:%M:%S').timestamp())


def parse(job):
    path, lo, hi = job
    flee, dead, bag, drunk = [], [], [], []
    hours, last, bots = C.Counter(), {}, set()
    with open(path, encoding='utf-8', errors='replace') as f:
        for l in f:
            if l[:16] < lo or l[:16] >= hi:
                continue
            k = l[24:32]
            if k == 'STATE   ':
                m = STATE.search(l)
                if not m:
                    continue
                bot = l[33:l.index('|')].strip()
                flags = l.rsplit('|', 1)[-1].split()
                party, hunt = 'party' in flags, '| mode HUNT' in l
                field = 'peace' not in flags and int(m[3]) > 0
                kind = 'solo' if hunt and not party and field and ('auto' in flags or 'combat' in flags) else 'party' if party and field else 'other'
                hours[int(m[1]), kind] += 1
                last[bot] = (int(m[1]), party, hunt)
                bots.add(bot)
            elif k in ('HUNT    ', 'DEATH   ', 'COACH   ', 'POTION  '):
                bot = l[33:l.index('|')].strip()
                lv, party, hunt = last.get(bot, (0, False, True))
                if k == 'HUNT    ':
                    m = PANIC.search(l)
                    if m:
                        flee.append([bot, sec(l), lv, party, round(100 * int(m[1]) / max(1, int(m[2]))), int(m[3])])
                elif k == 'DEATH   ':
                    m = KILLED.search(l)
                    if m:
                        dead.append([bot, sec(l), lv, party, hunt, m[1]])
                elif k == 'COACH   ':
                    m = BAG.search(l)
                    if m:
                        bag.append([bot, sec(l), int(m[1])])
                else:
                    m = POTION.search(l)
                    if m:
                        drunk.append([bot, sec(l), m[1], m[2], round(100 * int(m[3]) / max(1, int(m[4])))])
    return flee, dead, bag, drunk, [[*a, n] for a, n in hours.items()], sorted(bots)


def collect(a):
    lo, hi = a.lo or '0', a.hi or '9'
    files = []
    for p in glob.glob(os.path.join(a.logs, 'debug*.log')):
        try:
            with open(p, encoding='utf-8', errors='replace') as f:
                first = f.readline()[:16]
        except FileNotFoundError:
            continue  # Rotated out meanwhile.
        if first < hi and datetime.fromtimestamp(os.path.getmtime(p)).strftime('%Y-%m-%d %H:%M') >= lo:
            files.append((p, lo, hi))
    out = {k: [] for k in ('flee', 'dead', 'bag', 'drunk')}
    hours, bots = C.Counter(), set()
    with ProcessPoolExecutor(4) as ex:
        for flee, dead, bag, drunk, hh, bb in ex.map(parse, files):
            for k, v in zip(out, (flee, dead, bag, drunk)):
                out[k] += v
            for lv, kind, n in hh:
                hours[lv, kind] += n
            bots |= set(bb)
    for k in out:
        # A file can be read twice when the server rotates the logs during the collection.
        out[k] = sorted({json.dumps(x, ensure_ascii=False): x for x in out[k]}.values(), key=lambda x: x[1])
    out.update(hours=[[lv, kind, n] for (lv, kind), n in sorted(hours.items())], bots=sorted(bots), files=len(files), lo=lo, hi=hi)
    with open(a.out, 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False)
    print(f"files {len(files)}, bots {len(bots)}, runs {len(out['flee'])}, deaths {len(out['dead'])}, bag counts {len(out['bag'])}, POTION {len(out['drunk'])}")


def band(lv):
    return f'{lv // 10 * 10}-{lv // 10 * 10 + 9}'


def count(d):
    bots = set(d['bots'])
    deaths = C.defaultdict(list)
    for x in d['dead']:
        deaths[x[0]].append(x)
    runs = C.defaultdict(list)
    for x in d['flee']:
        runs[x[0]].append(x)
    end = max([x[1] for k in ('flee', 'dead', 'bag', 'drunk') for x in d[k]] or [0])
    mob = lambda x: x[5] not in bots and x[5] != '?'
    n = C.Counter()
    for bot, rr in runs.items():
        for i, r in enumerate(rr):
            if r[1] + FLEE_S > end:
                continue  # Not over yet.
            till = min(r[1] + FLEE_S, rr[i + 1][1] if i + 1 < len(rr) else 1 << 60)
            died = any(r[1] <= x[1] <= till and mob(x) for x in deaths[bot])
            for key in ('all', 'party' if r[3] else 'solo', 'Lv ' + band(r[2]), 'HP ' + ('<30%' if r[4] < 30 else '30-49%' if r[4] < 50 else '50%+')):
                n['run', key] += 1
                n['lost', key] += died
    for x in d['dead']:
        if mob(x):
            n['mob', 'all'] += 1
            if not x[3] and x[4]:
                n['mob', 'solo'] += 1
                n['mob', band(x[2])] += 1
        else:
            n['pvp', 'all'] += 1
    for lv, kind, k in d['hours']:
        n['h', 'all'] += k * STEP
        n['h', kind] += k * STEP
        if kind == 'solo':
            n['h', band(lv)] += k * STEP
    prev, used, span = {}, 0, 0
    for bot, t, c in d['bag']:
        if bot in prev and t > prev[bot][0]:
            t0, c0 = prev[bot]
            if c <= c0:
                used += c0 - c
                span += (t - t0) / 3600
        prev[bot] = (t, c)
    n['used', 'all'], n['span', 'all'] = used, span
    n['drunk', 'all'] = len(d['drunk'])
    for x in d['drunk']:
        n['drunk', x[3]] += 1
    return n


def rate(a, b, unit=''):
    return '-' if not b else (f'{100 * a / b:.0f} %' if unit == '%' else f'{a / b:.2f}')


def report(paths):
    nn = [count(json.load(open(p, encoding='utf-8'))) for p in paths]
    rows = [('bot hours', lambda n: f"{n['h', 'all']:.0f}"), ('runs from monsters', lambda n: str(n['run', 'all']))]
    keys = sorted({k for n in nn for (w, k) in n if w == 'run'}, key=lambda k: (k != 'all', k))
    rows += [(f'  ended in death, {k}', lambda n, k=k: f"{rate(n['lost', k], n['run', k], '%')} ({n['lost', k]}/{n['run', k]})") for k in keys]
    rows += [('deaths from monsters / from players', lambda n: f"{n['mob', 'all']} / {n['pvp', 'all']}"),
             ('deaths an hour of solo hunting', lambda n: f"{rate(n['mob', 'solo'], n['h', 'solo'])} ({n['mob', 'solo']} in {n['h', 'solo']:.0f} h)")]
    bands = sorted({k for n in nn for (w, k) in n if w == 'h' and '-' in k})
    rows += [(f'  Lv {k}', lambda n, k=k: f"{rate(n['mob', k], n['h', k])} ({n['mob', k]} in {n['h', k]:.0f} h)") for k in bands]
    rows += [('HP potions an hour of a bot (COACH counts)', lambda n: f"{rate(n['used', 'all'], n['span', 'all'])} ({n['used', 'all']} in {n['span', 'all']:.0f} h)"),
             ('  of them ADR-0121, an hour of a bot', lambda n: f"{rate(n['drunk', 'all'], n['h', 'all'])} ({n['drunk', 'all']})")]
    rows += [(f'    {k}', lambda n, k=k: str(n['drunk', k])) for k in sorted({k for n in nn for (w, k) in n if w == 'drunk' and k != 'all'})]
    for name, f in rows:
        print(f'{name:<46}' + ''.join(f'{f(n):>26}' for n in nn))


def clean(logs, hours):
    """The server keeps MaxFiles files (debug.ini), not hours: what is older than the hours goes here. debug.log itself is never touched."""
    old = [f for f in glob.glob(os.path.join(logs, 'debug.*.log')) if re.fullmatch(r'debug\.\d+\.log', os.path.basename(f)) and time.time() - os.path.getmtime(f) > hours * 3600]
    for f in old:
        os.remove(f)
    print(f'clean: older than {hours} h - {len(old)} file(s) deleted')
    return len(old)


def selftest():
    t = '2026-12-25 10:{:02d}:{:02d}.000 {:<8} {:<16} | {}\n'
    st = 'at 1,2,3 Lv{} ROGUE HP {}/100 MP 1/1 adena 1 exp 1 load 0% | mode HUNT | zone none | AI IDLE target none | {}'
    ls = [t.format(0, 0, 'STATE', 'Aa', st.format(41, 90, 'auto combat')), t.format(0, 0, 'STATE', 'Bb', st.format(25, 90, 'auto party')),
          t.format(0, 1, 'HUNT', 'Aa', 'PANIC at 1,2,3: HP 40/100, 2 monster(s) on me - RUNS AWAY first'), t.format(0, 1, 'COACH', 'Aa', 'failure, банок HP 30, x'),
          t.format(0, 9, 'POTION', 'Aa', 'HP potion Healing Potion (escape): HP 30/100, limit 60%, left 29'),
          t.format(0, 20, 'DEATH', 'Aa', 'killed by Wolf at 1,2,3, mode HUNT'), t.format(0, 20, 'COACH', 'Aa', 'failure, банок HP 27, x'),
          t.format(1, 0, 'HUNT', 'Bb', 'PANIC at 1,2,3: HP 20/100, 2 monster(s) on me - RUNS AWAY first'), t.format(1, 5, 'DEATH', 'Bb', 'killed by Aa at 1,2,3, mode HUNT'),
          t.format(9, 0, 'HUNT', 'Aa', 'PANIC at 1,2,3: HP 60/100, 3 monster(s) on me - RUNS AWAY first'), t.format(9, 1, 'STATE', 'Aa', st.format(41, 0, 'combat')),
          t.format(20, 0, 'DEATH', 'Bb', 'rested in town at 1,2,3'), t.format(20, 0, 'COACH', 'Bb', 'failure, банок HP 5, x')]
    with tempfile.TemporaryDirectory() as d:
        with open(os.path.join(d, 'debug.log'), 'w', encoding='utf-8') as f:
            f.writelines(ls)
        out = os.path.join(d, 'o.json')
        collect(argparse.Namespace(logs=d, out=out, lo=None, hi=None))
        n = count(json.load(open(out, encoding='utf-8')))
        for name, age in (('debug.log', 60), ('debug.1.log', 47), ('debug.2.log', 49), ('debug.old.log', 60), ('raid.log', 60)):
            p = os.path.join(d, name)
            open(p, 'a').close()
            os.utime(p, (time.time() - age * 3600,) * 2)
        n['clean'] = clean(d, 48)
        n['left'] = len(glob.glob(os.path.join(d, '*.log')))
    want = {('run', 'all'): 3, ('lost', 'all'): 1, ('lost', 'party'): 0, ('mob', 'solo'): 1, ('pvp', 'all'): 1, ('used', 'all'): 3, ('drunk', 'escape'): 1, ('h', 'solo'): STEP, ('h', 'party'): STEP, 'clean': 1, 'left': 4}
    bad = {k: n[k] for k, v in want.items() if abs(n[k] - v) > 1e-9}
    print(f'FLEE WATCH SELFTEST FAILED {bad}' if bad else f'FLEE WATCH SELFTEST ALL OK ({len(want)})')
    return 1 if bad else 0


if __name__ == '__main__':
    if '--selftest' in sys.argv:
        sys.exit(selftest())
    p = argparse.ArgumentParser()
    s = p.add_subparsers(dest='cmd', required=True)
    c = s.add_parser('collect')
    c.add_argument('--logs', required=True)
    c.add_argument('--out', required=True)
    c.add_argument('--from', dest='lo')
    c.add_argument('--to', dest='hi')
    r = s.add_parser('report')
    r.add_argument('files', nargs='+')
    k = s.add_parser('clean')
    k.add_argument('--logs', required=True)
    k.add_argument('--hours', type=float, default=48)
    a = p.parse_args()
    collect(a) if a.cmd == 'collect' else clean(a.logs, a.hours) if a.cmd == 'clean' else report(a.files)
