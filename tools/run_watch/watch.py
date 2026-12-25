"""ADR-0120: two server runs side by side - idle time, exp and the known troubles of the bots, per bot-hour (logs are only read).

  watch.py collect --logs <server/game/log> --out <file.json> --from "YYYY-MM-DD HH:MM" [--to "YYYY-MM-DD HH:MM"]
  watch.py compare <before.json> <after.json>

A STATE line is written every tick (3 s), an IDLE line every 15 s of standing. The debug log keeps 40 files of 50 MB (3-4 hours):
collect the old run before the new one pushes it out.
"""
import argparse
import collections as C
import glob
import json
import os
import re
from concurrent.futures import ProcessPoolExecutor

HEAD = re.compile(r'(\S+ \S+?)\.\d+ (\S+)\s+(\S+)\s+\| (.*)')
AT = re.compile(r'at (-?\d+),(-?\d+),(-?\d+) Lv(\d+)')
EXP = re.compile(r' exp (\d+) ')
IDLE = re.compile(r'stands idle (\d+) s at (\S+), mode (\w+).*?, intention (\w+), autoplay (\w+), last order: (.*?) -> ')
NOMON = re.compile(r'reachable wander point around (-?\d+),(-?\d+)')
TROUBLES = {
    'group left by the watchdog': re.compile(r'WATCHDOG GROUP'),
    'watchdog: re-plan': re.compile(r'WATCHDOG 1:'),
    'watchdog: escape': re.compile(r'WATCHDOG 2:'),
    'walk order, movement disabled': re.compile(r'MOVEMENT DISABLED'),
    'no monster, nowhere to wander': re.compile(r'no reachable wander point'),
    '... walks on to the spot': re.compile(r' - on to the spot '),
    'spot EMPTY': re.compile(r' EMPTY for this bot'),
    'escape scroll not read (journey)': re.compile(r'leg FAILED: не смог прочитать'),
    'journey leg FAILED': re.compile(r'JOURNEY leg FAILED'),
    'teleporter on another floor': re.compile(r'стоит на другом этаже'),
    'Mozella -> Cruma Tower': re.compile(r'teleport Mozella'),
    'gear: nobody sells it here': re.compile(r'GEAR_SHOP: nobody in reach'),
    'pet: cannot summon': re.compile(r'cannot summon'),
    'red name stuck to Heine': re.compile(r'^идёт в Heine к страже.*stands at'),
    'flee: nowhere to run': re.compile(r'FLEE from .*nowhere to run'),
    'NO WAY': re.compile(r'NO WAY'),
    'negative MP': re.compile(r' MP -\d'),
}


def work(job):
    path, frm, to = job
    n, bots, idle, idle_bots, exp, seen = C.Counter(), C.defaultdict(set), C.Counter(), C.defaultdict(set), {}, set()
    first = last = None
    with open(path, encoding='utf-8', errors='replace') as f:
        for l in f:
            t = l[:16]
            if t < frm or t >= to:
                continue
            m = HEAD.match(l)
            if not m:
                continue
            when, cat, bot, x = m.groups()
            first, last = first or when, when
            if cat == 'STATE':
                n['state'] += 1
                a, e = AT.match(x), EXP.search(x)
                if a:
                    px, py, pz = int(a[1]), int(a[2]), int(a[3])
                    if 14000 < px < 22000 and 105000 < py < 122000 and pz < -6000:
                        n['cruma'] += 1
                        bots['cruma'].add(bot)
                if a and e:
                    v = exp.setdefault(bot, [when, int(e[1]), when, int(e[1]), int(a[4]), 0])
                    v[5] += max(0, int(e[1]) - v[3])
                    v[2], v[3] = when, int(e[1])
                if ' MP -' in x:
                    n['negative MP'] += 1
                    bots['negative MP'].add(bot)
                continue
            if cat == 'IDLE':
                q = IDLE.match(x)
                if q:
                    s, _, mode, ai, auto, order = q.groups()
                    n['idle'] += 1
                    if int(s) >= 300:
                        n['idle long'] += 1
                        bots['idle long'].add(bot)
                    k = mode + ' | autoplay ' + auto + ' | ' + re.sub(r'\(.*|«.*|\d+', '', re.sub(r'(игроком|к мобу|за) .*', r'\1', order))[:45]
                    idle[k] += 1
                    idle_bots[k].add(bot)
                continue
            if cat == 'KILL':
                n['kills'] += x.startswith('killed ')
                continue
            if cat == 'DEATH':
                n['deaths'] += x.startswith('killed by ')
                continue
            for k, p in TROUBLES.items():
                if p.search(x):
                    n[k] += 1
                    bots[k].add(bot)
                    q = NOMON.search(x) if k.startswith('no monster') else None
                    if q and abs(int(q[1]) - 81232) < 4000 and abs(int(q[2]) - 126548) < 4000:
                        n["... Breka's Stronghold"] += 1
                        bots["... Breka's Stronghold"].add(bot)
    return n, {k: sorted(v) for k, v in bots.items()}, idle, {k: sorted(v) for k, v in idle_bots.items()}, exp, first, last


def collect(a):
    to = a.to or '9999'
    files = glob.glob(os.path.join(a.logs, 'aibots', 'debug*.log'))
    n, bots, idle, idle_bots, exps = C.Counter(), C.defaultdict(set), C.Counter(), C.defaultdict(set), []
    first, last = '9999', ''
    with ProcessPoolExecutor(a.jobs) as p:
        for c, b, i, ib, e, f, l in p.map(work, [(f, a.frm, to) for f in files]):
            if f is None:
                continue
            n += c
            idle += i
            for k, v in b.items():
                bots[k] |= set(v)
            for k, v in ib.items():
                idle_bots[k] |= set(v)
            exps.append((f, e))
            first, last = min(first, f), max(last, l)
    gained, prev, level = C.Counter(), {}, {}
    for _, e in sorted(exps, key=lambda q: q[0]):
        for bot, v in e.items():
            gained[bot] += v[5] + (max(0, v[1] - prev[bot]) if bot in prev else 0)
            prev[bot] = v[3]
            level.setdefault(bot, v[4])
    fest = C.Counter()
    eco = ''
    for f in glob.glob(os.path.join(a.logs, 'java*.log')):
        with open(f, encoding='utf-8', errors='replace') as h:
            for l in h:
                t = l[:16].replace('.', '-')
                if 'AiFestival: ' in l and a.frm <= t < to:
                    x = l.split('AiFestival: ')[1]
                    d = re.search(r'dissolved: (.*)', x)
                    k = 'dissolved: ' + re.sub(r'\(.*', '', d[1]).strip() if d else 'formed' if 'team formed' in x else 'signed up' if 'signed up' in x else None
                    if k:
                        fest[k] += 1
    r = {'from': first, 'to': last, 'n': n, 'bots': {k: len(v) for k, v in bots.items()}, 'idle': idle.most_common(25),
         'idle_bots': {k: len(v) for k, v in idle_bots.items()}, 'gained': gained, 'level': level, 'festival': fest}
    with open(a.out, 'w', encoding='utf-8') as h:
        json.dump(r, h, ensure_ascii=False)
    print('collected %s - %s: %d files, %.0f bot-hours, %d bots' % (first, last, len(files), n['state'] * 3 / 3600, len(level)))


def compare(a):
    x, y = (json.load(open(f, encoding='utf-8')) for f in (a.before, a.after))
    hx, hy = (max(1e-9, q['n'].get('state', 0) * 3 / 3600) for q in (x, y))
    print('before %s - %s, %.0f bot-hours | after %s - %s, %.0f bot-hours' % (x['from'], x['to'], hx, y['from'], y['to'], hy))

    def line(name, u, v, bu='', bv=''):
        print('%-36s %9.2f %9.2f  %6s   bots %s -> %s' % (name, u, v, '%+.0f%%' % ((v - u) * 100 / u) if u else '-', bu, bv))
    print('%-36s %9s %9s' % ('per 100 bot-hours', 'before', 'after'))
    for k, w in (('idle', 15 / 36), ('idle long', 15 / 36), ('cruma', 3 / 36)):
        line({'cruma': 'hours inside the Cruma Tower'}.get(k, k + ', hours'), x['n'].get(k, 0) * w / hx, y['n'].get(k, 0) * w / hy, x['bots'].get(k, ''), y['bots'].get(k, ''))
    for k in ['kills', 'deaths'] + [k for t in TROUBLES for k in ([t, "... Breka's Stronghold"] if t.startswith('no monster') else [t])]:
        line(k, x['n'].get(k, 0) * 100 / hx, y['n'].get(k, 0) * 100 / hy, x['bots'].get(k, 0), y['bots'].get(k, 0))
    print('exp per bot-hour by the level at the start (total exp of the band / its bots / hours of the window)')
    for lo in range(1, 80, 5):
        c = []
        for q, h in ((x, hx), (y, hy)):
            who = [b for b, v in q['level'].items() if lo <= v < lo + 5]
            c.append((sum(q['gained'].get(b, 0) for b in who) / len(who) / (h / len(q['level'])) if who else 0, len(who)))
        if c[0][1] or c[1][1]:
            line('  Lv %d-%d' % (lo, lo + 4), c[0][0], c[1][0], c[0][1], c[1][1])
    print('festival before', x['festival'], '| after', y['festival'])
    for t, q, h in (('before', x, hx), ('after', y, hy)):
        print('idle ' + t + ' (hours per 100 bot-hours, bots):')
        for k, v in q['idle'][:12]:
            print('   %5.2f %4d  %s' % (v * 15 / 36 / h, q['idle_bots'][k], k))


p = argparse.ArgumentParser()
s = p.add_subparsers(dest='cmd', required=True)
c = s.add_parser('collect')
c.add_argument('--logs', required=True)
c.add_argument('--out', required=True)
c.add_argument('--from', dest='frm', required=True)
c.add_argument('--to')
c.add_argument('--jobs', type=int, default=3)
c = s.add_parser('compare')
c.add_argument('before')
c.add_argument('after')
if __name__ == '__main__':
    a = p.parse_args()
    collect(a) if a.cmd == 'collect' else compare(a)
