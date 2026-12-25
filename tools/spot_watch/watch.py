"""ADR-0109: the hunting places before and after - who hunts where and how much exp a bot makes, from debug*.log (only read).

  watch.py collect --logs <server/game/log/aibots> --kb <kb> --places <popular_places.json> --out <file.json> [--from "YYYY-MM-DD HH:MM"] [--to ...]
  watch.py compare <before.json> <after.json>

Exp of a kill: exp of the monster (hunting_zones.json has no exp by monster, so zone exp_per_kill is not used) - the "exp" of
kb-independent table given by --stats (npc xml of the datapack), shared equally by the killer's party. It is an estimate, the same for both
hours. "exp" of the STATE line (ADR-0109 build) is exact and is reported too.
"""
import argparse
import collections as C
import glob
import json
import os
import re
from concurrent.futures import ProcessPoolExecutor

STATE = re.compile(r'(\S+ \S+?)\.\d+ STATE\s+(\S+)\s+\| at (-?\d+),(-?\d+),-?\d+ Lv(\d+) (\S+)')
ZONE = re.compile(r'zone #(-?\d+)')
ASSIST = re.compile(r'mode ASSIST\((\w+)\)')
EXP = re.compile(r' exp (\d+) ')
KILL = re.compile(r'(\S+ \S+?)\.\d+ KILL\s+(\S+)\s+\| killed .*?#\d+ Lv(\d+)')
KNAME = re.compile(r'\| killed (.*?)#\d+ Lv(\d+)')
DEATH = re.compile(r'(\S+ \S+?)\.\d+ DEATH\s+(\S+)\s+\| killed by ')


def parse(path):
    """(minute, bot) -> [zone, leader, level, class, exp]; kills; deaths."""
    st, kills, deaths = {}, [], []
    with open(path, encoding='utf-8', errors='replace') as f:
        for l in f:
            k = l[24:30]
            if k == 'STATE ':
                m = STATE.match(l)
                if m:
                    z, a, e = ZONE.search(l), ASSIST.search(l), EXP.search(l)
                    st[(m[1][:16], m[2])] = [int(z[1]) if z else 0, a[1] if a else None, int(m[5]), m[6], int(e[1]) if e else None]
            elif k == 'KILL  ':
                m = KILL.match(l)
                if m:
                    n = KNAME.search(l)
                    kills.append([m[1][:16], m[2], n[1] + '|' + n[2]])
            elif k == 'DEATH ':
                m = DEATH.match(l)
                if m:
                    deaths.append([m[1][:16], m[2]])
    return st, kills, deaths


def monster_exp(stats):
    out = {}
    for p in glob.glob(os.path.join(stats, 'npcs', '*.xml')):
        t = open(p, encoding='utf-8').read()
        for m in re.finditer(r'<npc id="\d+" level="(\d+)"[^>]*?name="([^"]*)".*?</npc>', t, re.S):
            e = re.search(r'<acquire exp="([\d.]+)"', m[0])
            if e:
                out.setdefault(m[2] + '|' + m[1], float(e[1]))
    return out


def collect(a):
    exp = monster_exp(a.stats)
    places = {z: p['name'] for p in json.load(open(a.places, encoding='utf-8'))['places'] for z in p['zones']}
    st, kills, deaths = {}, [], []
    files = sorted(glob.glob(os.path.join(a.logs, 'debug*.log')))
    with ProcessPoolExecutor(4) as pool:
        for s, k, d in pool.map(parse, files):
            st.update(s)
            kills += k
            deaths += d
    ok = lambda t: (not a.since or t >= a.since) and (not a.till or t < a.till)
    st = {k: v for k, v in st.items() if ok(k[0])}
    kills = [k for k in kills if ok(k[0])]
    deaths = [d for d in deaths if ok(d[0])]
    minutes = sorted({k[0] for k in st})
    by_min = C.defaultdict(dict)
    for (t, b), v in st.items():
        by_min[t][b] = v
    bots = {}
    where = {}  # (minute, bot) -> (place, leader)
    for t in minutes:
        now = by_min[t]
        for b, v in now.items():
            u, lead = v, b
            for _ in range(3):
                if u[1] in now:
                    lead = u[1]
                    u = now[lead]
            where[(t, b)] = (places.get(u[0]), lead)
            r = bots.setdefault(b, {'cls': v[3], 'lvl': [v[2], v[2]], 'min': 0, 'place': {}, 'exp': 0.0, 'pexp': {}, 'kills': 0, 'deaths': 0, 'real': [None, None], 'first': {}})
            r['lvl'][1] = v[2]
            r['min'] += 1
            p = places.get(u[0])
            if p:
                r['place'][p] = r['place'].get(p, 0) + 1
                r['first'].setdefault(p, t)
            if v[4] is not None:
                r['real'] = [r['real'][0] if r['real'][0] is not None else [t, v[4]], [t, v[4]]]
    unknown = C.Counter()
    for t, b, mob in kills:
        if (t, b) not in where:
            continue
        place, lead = where[(t, b)]
        party = [m for m in by_min[t] if where[(t, m)][1] == lead]
        e = exp.get(mob)
        if e is None:
            unknown[mob] += 1
            continue
        bots[b]['kills'] += 1
        for m in party:
            r = bots[m]
            r['exp'] += e / len(party)
            if place:
                r['pexp'][place] = r['pexp'].get(place, 0) + e / len(party)
    for t, b in deaths:
        if b in bots:
            bots[b]['deaths'] += 1
    heads = {p: [] for p in set(places.values())}
    for t in minutes:
        c = C.Counter(where[(t, b)][0] for b in by_min[t])
        for p in heads:
            heads[p].append(c[p])
    out = {'from': minutes[0], 'to': minutes[-1], 'minutes': len(minutes), 'kills': len(kills), 'unknown': sum(unknown.values()), 'heads': {p: [round(sum(v) / len(v), 1), max(v), v[-1]] for p, v in heads.items()}, 'bots': bots}
    json.dump(out, open(a.out, 'w', encoding='utf-8'), ensure_ascii=False)
    print('SPOTS', out['from'], '-', out['to'], 'minutes', out['minutes'], 'bots', len(bots), 'kills', len(kills), 'unknown', out['unknown'], 'deaths', len(deaths))
    for p, v in sorted(out['heads'].items()):
        print('  %-24s average %5.1f  most %3d  last %3d' % (p, *v))


def med(v):
    v = sorted(v)
    return v[len(v) // 2] if v else 0


def compare(a):
    x, y = (json.load(open(f, encoding='utf-8')) for f in (a.before, a.after))
    print('place                     bots before -> after   newcomers  exp/h before -> in the place (median)  better')
    for p in sorted(y['heads']):
        rows = []
        for b, r in y['bots'].items():
            q = x['bots'].get(b)
            here = r['place'].get(p, 0)
            if q and here >= a.minutes and q['min'] >= a.minutes and q['place'].get(p, 0) < 5:
                rows.append((q['exp'] * 60 / q['min'], r['pexp'].get(p, 0) * 60 / here))
        print('%-24s %6.1f -> %5.1f   %4d       %8.0f -> %8.0f   %d of %d' % (p, x['heads'].get(p, [0])[0], y['heads'][p][0], len(rows), med([r[0] for r in rows]), med([r[1] for r in rows]), sum(r[1] > r[0] for r in rows), len(rows)))
    for n, d in (('before', x), ('after', y)):
        print(n, 'all bots: exp/h median %.0f, deaths %d in %d min' % (med([r['exp'] * 60 / r['min'] for r in d['bots'].values() if r['min'] >= a.minutes]), sum(r['deaths'] for r in d['bots'].values()), d['minutes']))


def main():
    a = argparse.ArgumentParser()
    s = a.add_subparsers(dest='cmd', required=True)
    c = s.add_parser('collect')
    for o in ('logs', 'stats', 'places', 'out'):
        c.add_argument('--' + o, required=True)
    c.add_argument('--from', dest='since')
    c.add_argument('--to', dest='till')
    d = s.add_parser('compare')
    d.add_argument('before')
    d.add_argument('after')
    d.add_argument('--minutes', type=int, default=20)
    a = a.parse_args()
    collect(a) if a.cmd == 'collect' else compare(a)


if __name__ == '__main__':
    main()
