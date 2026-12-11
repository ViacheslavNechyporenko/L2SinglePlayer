"""Check of the Core 08.12 sections of kb/class_gear.json (owner's table -> kb/tools/kb_class_gear.py + kb_class_gear_table.py).

Usage (from anywhere): python tools/class_gear_table_test/check.py [--root <project>] [--base HEAD] [--json <class_gear.json>]
Reads kb/class_gear.json, kb/items.json, kb/gear.json, kb/tools/class_gear_table.txt, kb/source/datapack.zip (the set list; when the zip
is missing that check is reported NOT EVALUATED) and `git show <base>:kb/class_gear.json` (read only) for the keys that must not change.
Prints every failure and "ALL OK, N" / "FAIL, k of N"; exit code 0 / 1. Line ends of the inputs do not matter."""
import argparse, hashlib, json, os, re, subprocess, sys, zipfile, xml.etree.ElementTree as ET

GRADES = ['NONE', 'D', 'C', 'B', 'A', 'S']
SLOTS = ['chest', 'legs', 'head', 'gloves', 'feet']
TYPES = {'HEAVY', 'LIGHT', 'MAGIC'}
NEW_KEYS = ['sets', 'piece_type', 'class_plan', 'jewels_common', 'epic_order']


class Check:
    def __init__(self):
        self.n, self.bad = 0, []

    def ok(self, cond, what):
        self.n += 1
        if not cond:
            self.bad.append(what)
        return cond


def load(path):
    with open(path, encoding='utf-8-sig') as f:
        return json.loads(f.read())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--root', default=os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
    ap.add_argument('--base', default='HEAD')
    ap.add_argument('--json', default='', help='class_gear.json to check (default <root>/kb/class_gear.json)')
    a = ap.parse_args()
    kb = os.path.join(a.root, 'kb')
    c = Check()
    d = load(a.json or os.path.join(kb, 'class_gear.json'))
    items = {x['id']: x for x in load(os.path.join(kb, 'items.json'))['items']}
    gear = {x['id']: x for x in load(os.path.join(kb, 'gear.json'))['items']}
    by_name = {}
    for i, x in items.items():
        by_name.setdefault(x['name'], []).append(i)

    def iid(name):
        ids = by_name.get(name) or []
        c.ok(len(ids) == 1, 'items.json: exactly one "%s" (found %s)' % (name, ids))
        return ids[0] if ids else -1

    def known(i, where):
        c.ok(i in items or i in gear, '%s: id %s neither in items.json nor in gear.json' % (where, i))

    # 1. New keys present; the table hash is the one of the table on disk.
    for k in NEW_KEYS:
        c.ok(k in d, 'key "%s" missing' % k)
    if not all(k in d for k in NEW_KEYS):
        return report(c)
    meta = d['_meta']
    c.ok(isinstance(meta.get('table_problems'), list), '_meta.table_problems is not a list')
    t = meta.get('table') or {}
    c.ok(t.get('file') == 'kb/tools/class_gear_table.txt', '_meta.table.file = %r' % t.get('file'))
    with open(os.path.join(a.root, 'kb', 'tools', 'class_gear_table.txt'), encoding='utf-8-sig') as f:
        text = f.read().replace('\r\n', '\n').replace('\r', '\n')
    c.ok(t.get('sha') == hashlib.sha256(text.encode('utf-8')).hexdigest(), '_meta.table.sha differs from the table on disk')

    # 2. Old keys unchanged (base commit, read only).
    try:
        old = json.loads(subprocess.run(['git', '-C', a.root, 'show', '%s:kb/class_gear.json' % a.base], capture_output=True, check=True).stdout.decode('utf-8'))
    except (subprocess.CalledProcessError, OSError, ValueError) as e:
        old = None
        c.ok(False, 'git show %s:kb/class_gear.json failed: %s' % (a.base, e))
    if old is not None:
        for k, v in old.items():
            if k == '_meta':
                now = {x: y for x, y in d['_meta'].items() if x not in ('table', 'table_problems')}
                c.ok(now == v, 'old key _meta changed (besides table / table_problems)')
            else:
                c.ok(d.get(k) == v, 'old key "%s" changed' % k)
        c.ok(set(d) == set(old) | set(NEW_KEYS), 'unexpected top keys: %s' % sorted(set(d) - set(old) - set(NEW_KEYS)))

    # 3. Sets: every datapack set, parts / shield known, grade and type from the chest.
    sets = d['sets']
    zp = os.path.join(kb, 'source', 'datapack.zip')
    if os.path.isfile(zp):
        z = zipfile.ZipFile(zp)
        ids = set()
        for n in z.namelist():
            if re.match(r'^(.*/)?stats/armorsets/[^/]+\.xml$', n):
                ids |= {s.get('id') for s in ET.fromstring(z.read(n)).findall('set')}
        c.ok(ids and set(sets) == ids, 'sets: %d in json, %d in the datapack, differ %s' % (len(sets), len(ids), sorted(set(sets) ^ ids)))
    else:
        print('NOT EVALUATED: sets = every datapack set (no kb/source/datapack.zip)')
    for sid, s in sets.items():
        c.ok(s.get('grade') in GRADES and s.get('type') in TYPES, 'set %s: grade / type %s %s' % (sid, s.get('grade'), s.get('type')))
        c.ok('chest' in s['parts'] and set(s['parts']) <= set(SLOTS), 'set %s: parts %s' % (sid, s['parts']))
        for slot, pid in s['parts'].items():
            known(pid, 'set %s %s' % (sid, slot))
        if s['shield']:
            known(s['shield'], 'set %s shield' % sid)
        ch = gear.get(s['parts'].get('chest'))
        if ch:
            c.ok(ch['grade'] == s['grade'] and ch['atype'] == s['type'], 'set %s: grade / type not those of chest %s' % (sid, ch['id']))
    karmian = [s for s in sets.values() if s['parts'].get('chest') == 439]
    c.ok(len(karmian) == 1 and karmian[0]['parts'] == {'chest': 439, 'legs': 471, 'gloves': 2454} and karmian[0]['type'] == 'MAGIC'
         and karmian[0]['grade'] == 'C', 'Karmian set: %s' % karmian)

    # 4. piece_type: Blue Wolf pieces typed, the shared helmet and Full Plate Helmet free, only typed slots, shared parts never typed.
    pt = d['piece_type']
    for kind, t in (('Heavy Armor', 'HEAVY'), ('Light Armor', 'LIGHT'), ('Robe', 'MAGIC')):
        for piece in ('Gloves', 'Boots'):
            i = iid('Blue Wolf %s - %s' % (piece, kind))
            c.ok(pt.get(str(i)) == t, 'piece_type Blue Wolf %s - %s (%s) = %s, want %s' % (piece, kind, i, pt.get(str(i)), t))
    for name in ('Blue Wolf Helmet', 'Full Plate Helmet'):
        i = iid(name)
        c.ok(str(i) not in pt, 'piece_type has %s (%s)' % (name, i))
    slot_of, types_of = {}, {}
    for s in sets.values():
        for slot, pid in s['parts'].items():
            slot_of[pid] = slot
            types_of.setdefault(pid, set()).add(s['type'])
    # Families, computed here independently of the generator: same grade and a shared part or the same first word of the chest name.
    parent = {k: k for k in sets}

    def find(x):
        while parent[x] != x:
            x = parent[x]
        return x

    def first_word(s):
        return items.get(s['parts'].get('chest'), {}).get('name', '').split(' ')[0].lower()

    keys = sorted(sets, key=int)
    for ia, ka in enumerate(keys):
        for kb_ in keys[ia + 1:]:
            sa_, sb_ = sets[ka], sets[kb_]
            if sa_['grade'] == sb_['grade'] and (set(sa_['parts'].values()) & set(sb_['parts'].values()) or first_word(sa_) == first_word(sb_)):
                parent[find(ka)] = find(kb_)
    i2450 = iid('Mithril Gloves')
    c.ok(i2450 == 2450 and '2450' not in pt, 'piece_type has Mithril Gloves 2450 (the heavy Mithril set has no gloves)')
    for k, v in pt.items():
        i = int(k)
        c.ok(v in TYPES, 'piece_type %s = %s' % (k, v))
        c.ok(slot_of.get(i) in ('gloves', 'feet', 'head', 'legs'), 'piece_type %s: not a gloves / feet / head / legs part of a set' % k)
        c.ok(types_of.get(i) == {v}, 'piece_type %s = %s but its sets are %s' % (k, v, types_of.get(i)))
        roots = {find(sid) for sid, s in sets.items() if i in s['parts'].values()}
        slot = slot_of.get(i)
        rival = [sid for sid, s in sets.items() if find(sid) in roots and s['type'] != v and s['parts'].get(slot) not in (None, i)]
        c.ok(bool(rival), 'piece_type %s = %s: no set of another type in its family with its own %s' % (k, v, slot))

    # 5. class_plan: the 31 professions, 6 grades, pre NONE / D, ids known, set entries match "sets".
    plan = d['class_plan']
    profs = meta['professions']
    c.ok(len(plan) == 31 and set(plan) == set(profs), 'class_plan: %d classes, differ from _meta.professions %s' % (len(plan), sorted(set(plan) ^ set(profs))))

    def check_grade(cid, part, g, v):
        where = '%s %s %s %s' % (cid, plan[cid]['name'], part, g)
        c.ok(isinstance(v, dict) and isinstance(v.get('armor'), list) and isinstance(v.get('weapons'), list), '%s: no armor / weapons lists' % where)
        for e in v.get('armor', []):
            if e['set']:
                s = sets.get(str(e['set']))
                if c.ok(s is not None, '%s: "%s" set %s not in sets' % (where, e['name'], e['set'])):
                    c.ok(e['parts'] == [s['parts'][x] for x in SLOTS if x in s['parts']], '%s: "%s" parts %s != sets %s' % (where, e['name'], e['parts'], s['parts']))
                    c.ok(e['type'] == s['type'] and e['grade'] == s['grade'], '%s: "%s" type / grade %s %s != set %s %s' % (where, e['name'], e['type'], e['grade'], s['type'], s['grade']))
            else:
                c.ok(bool(e['parts']) or (e['off'] and e['type'] == ''), '%s: "%s" no set, no parts and not an off placeholder' % (where, e['name']))
                if e['parts']:
                    c.ok(e['type'] in TYPES and e['grade'] in GRADES, '%s: "%s" type / grade %s %s' % (where, e['name'], e['type'], e['grade']))
            c.ok(isinstance(e['off'], bool), '%s: "%s" off is not a bool' % (where, e['name']))
            for i in e['parts']:
                known(i, where)
        for w in v.get('weapons', []):
            c.ok(bool(w['ids']), '%s: weapon variant without ids' % where)
            for i in w['ids']:
                known(i, where)
                c.ok(' - ' not in items.get(i, {}).get('name', ''), '%s: weapon id %s is an SA version' % (where, i))

    for cid, p in plan.items():
        c.ok(p['name'] == profs.get(cid), '%s: name %s' % (cid, p['name']))
        c.ok(sorted(p['grades']) == sorted(GRADES), '%s: grades %s' % (cid, sorted(p['grades'])))
        c.ok(sorted(p['pre']) == ['D', 'NONE'], '%s: pre %s' % (cid, sorted(p['pre'])))
        for g, v in p['grades'].items():
            check_grade(cid, 'grades', g, v)
        for g, v in p['pre'].items():
            check_grade(cid, 'pre', g, v)
        c.ok(isinstance(p['sa'], list) and all(isinstance(x, str) for x in p['sa']), '%s: sa %s' % (cid, p['sa']))
        c.ok(isinstance(p['ls'], list) and p['ls'] and all(set(x) == {'name', 'skill'} for x in p['ls']), '%s: ls %s' % (cid, p['ls']))

    # 6. Table semantics on known rows.
    def armor_names(cid, part, g):
        return [e['name'] for e in plan[cid][part][g]['armor']]

    def by_cls(name):
        return next((k for k, v in profs.items() if v == name), None)

    nec = by_cls('Necromancer')
    off = [e for e in plan[nec]['grades']['C']['armor'] if e['name'] == 'Light/Heavy']
    c.ok(len(off) == 1 and off[0]['off'] and off[0]['set'] == 0 and off[0]['parts'] == [], 'Necromancer C: Light/Heavy placeholder %s' % off)
    dc = [e for e in plan[nec]['grades']['S']['armor'] if e['name'] == 'Dark Crystal Robe Set']
    c.ok(len(dc) == 1 and dc[0]['grade'] == 'A' and not dc[0]['off'], 'Necromancer S: Dark Crystal Robe Set %s' % dc)
    bish = [e for e in plan[by_cls('Bishop')]['grades']['C']['armor'] if e['name'] == 'Plated Leather Set']
    c.ok(len(bish) == 1 and bish[0]['off'] and bish[0]['type'] == 'LIGHT', 'Bishop C: Plated Leather Set (нежелательно) %s' % bish)
    hawk, th = by_cls('Hawkeye'), by_cls('Treasure Hunter')
    c.ok(armor_names(hawk, 'pre', 'D') == ['Manticore Skin Set', 'Clan Oath Light Set'], 'Hawkeye pre D armor %s' % armor_names(hawk, 'pre', 'D'))
    c.ok(armor_names(th, 'pre', 'D') == ['Reinforced Leather Set', 'Clan Oath Light Set'], 'Treasure Hunter pre D armor %s' % armor_names(th, 'pre', 'D'))
    bow, dagger = iid('Light Crossbow'), iid('Mithril Dagger')
    hw = [i for w in plan[hawk]['pre']['D']['weapons'] for i in w['ids']]
    tw = [i for w in plan[th]['pre']['D']['weapons'] for i in w['ids']]
    c.ok(bow in hw and dagger not in hw and dagger in tw and bow not in tw, 'Rogue pre D weapons: Hawkeye %s, Treasure Hunter %s' % (hw, tw))
    sk, bd = by_cls('Shillien Knight'), by_cls('Bladedancer')
    dual, sor = iid('Bastard Sword*Elven Sword'), iid('Sword of Revolution')
    skw = [w['ids'] for w in plan[sk]['pre']['D']['weapons']]
    bdw = [w['ids'] for w in plan[bd]['pre']['D']['weapons']]
    c.ok(not any(dual in x for x in skw) and any(sor in x for x in skw), 'Shillien Knight pre D weapons %s' % skw)
    c.ok(bdw and dual in bdw[0] and any(sor in x for x in bdw), 'Bladedancer pre D weapons %s' % bdw)
    wl = by_cls('Warlord')
    c.ok(iid('Glaive') in plan[wl]['pre']['D']['weapons'][0]['ids'], 'Warlord pre D weapons start with Glaive %s' % plan[wl]['pre']['D']['weapons'])
    homu = [w for w in plan[nec]['grades']['C']['weapons'] if iid("Homunkulus's Sword") in w['ids']]
    c.ok(homu and homu[0]['sa'] == ['Acumen'], "Necromancer C: Homunkulus's Sword [Acumen] %s" % homu)

    # 7. Section 00.
    jc = d['jewels_common']
    c.ok(sorted(jc) == sorted(GRADES), 'jewels_common grades %s' % sorted(jc))
    for g, v in jc.items():
        c.ok(bool(v) and all(v), 'jewels_common %s: empty variant' % g)
        for x in v:
            for i in x:
                known(i, 'jewels_common %s' % g)
                c.ok(items.get(i, {}).get('bodypart') in ('neck', 'rear;lear', 'rfinger;lfinger'), 'jewels_common %s: %s is not a jewel' % (g, i))
    c.ok(jc.get('S', [[]])[0] == [iid('Tateossian Necklace'), iid('Tateossian Earring'), iid('Tateossian Ring')], 'jewels_common S first %s' % jc.get('S'))
    want = ['Necklace of Valakas', 'Earring of Antharas', 'Ring of Baium']
    c.ok(d['epic_order'][:3] == [iid(x) for x in want] and len(d['epic_order']) == 8, 'epic_order %s' % d['epic_order'])

    # 8. No armor problem in the table.
    armor_problems = [p for p in meta['table_problems'] if 'armor "' in p or p.startswith('set ')]
    c.ok(not armor_problems, 'table_problems about armor: %s' % armor_problems)
    return report(c)


def report(c):
    for b in c.bad:
        print('FAIL: ' + b)
    if c.bad:
        print('FAIL, %d of %d' % (len(c.bad), c.n))
        return 1
    print('ALL OK, %d' % c.n)
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (KeyError, IndexError, TypeError, AttributeError) as e:
        print('FAIL: the file does not have the expected structure (%s: %s)' % (type(e).__name__, e))
        sys.exit(1)
