"""The tier of every D-S piece of gear - Low / Mid / Top (ADR-0101, owner quiz 23.12) -> kb/gear_tier.json.

Owner 23.12: "the bots break into crystals only what counts as Low of its grade; the top weapons, armor and jewels - and the good,
potentially dear ones - go to the Market". A search of the sites 23.12 gave no reliable Low / Mid / Top lists of Interlude, so the
sources are the project's own:
  Top   - named in any line of the class table: kb/class_gear.json "plan" of the grade (weapons, sets[].parts, jewels.*, shields), its
          "class_plan" (the owner's table by class: armor[].parts, weapons[].ids) and "jewels_common"; gear.json "top": true; the top
          sets of a grade gear.json does not mark (the rule of AiData.loadTopSets: the 2 dearest sets of each kind). A set named by the
          table is protected whole - every piece of its armor_sets.json set, its shield and the pieces of the grade named like it.
  Low   - the lowest price steps of its group (grade x weapon / armor and shield by slot / jewel by slot neck|ear|finger): the DISTINCT
          reference prices of the group's base pieces sorted (equal prices are one step), the lowest third of the steps (n // 3);
          a group of fewer than 3 steps has no Low by price.
  Mid   - the rest.
A weapon with a special ability has the tier of its base weapon (kb/special_abilities.json bestow; else the name before " - ").
A Sealed piece is never Low (the tier of its unsealed piece, at least Mid). A coupon / Shadow piece (no price, not for sale) is Mid.
Hand corrections: kb/tools/gear_tier_overrides.txt ("<id or exact name> = Low|Mid|Top", # comments) - applied to the base pieces
before their variants take the tier (why "override").
On the server the owner's config data/aibots/crystals.json ("never", "always_low", the grades) goes over this file (AiCrystal).

Usage: python kb/tools/gen_gear_tier.py [--kb kb] [--out kb] [--overrides kb/tools/gear_tier_overrides.txt]
"""
import argparse
import json
import os
import sys

GRADES = ['NONE', 'D', 'C', 'B', 'A', 'S']
TIER_GRADES = ['D', 'C', 'B', 'A', 'S']
JEWEL_SLOTS = ('neck', 'ear', 'finger')
TIERS = ('Low', 'Mid', 'Top')
TOP_SETS_PER_KIND = 2  # AiData.TOP_SETS_PER_KIND


def load(path):
    with open(path, encoding='utf-8') as f:
        return json.load(f)


def group_of(g):
    """The price group of a piece: weapon / armor:<slot> (the shield too) / jewel:<slot>."""
    if g['slot'] == 'weapon':
        return 'weapon'
    if g['slot'] in JEWEL_SLOTS:
        return 'jewel:' + g['slot']
    return 'armor:' + g['slot']


def read_overrides(path, by_name):
    """id -> tier of the hand corrections; bad lines are reported and skipped."""
    out = {}
    problems = []
    if not path or not os.path.exists(path):
        return out, problems
    with open(path, encoding='utf-8') as f:
        for n, raw in enumerate(f, 1):
            line = raw.split('#', 1)[0].strip()
            if not line:
                continue
            if '=' not in line:
                problems.append('line %d: no "=" - %s' % (n, raw.strip()))
                continue
            key, tier = [p.strip() for p in line.rsplit('=', 1)]
            tier = tier.capitalize()
            if tier not in TIERS:
                problems.append('line %d: the tier is Low, Mid or Top - %s' % (n, raw.strip()))
                continue
            if key.isdigit():
                out[int(key)] = tier
            elif key in by_name:
                out[by_name[key]] = tier
            else:
                problems.append('line %d: no item "%s" in gear.json' % (n, key))
    return out, problems


def table_ids(cg):
    """grade -> item ids the class table names (plan, class_plan, jewels_common)."""
    named = {gr: set() for gr in GRADES}
    named_sets = {gr: set() for gr in GRADES}  # parts of the named sets (completed whole later)
    for role, grades in (cg.get('plan') or {}).items():
        for gr, pl in (grades or {}).items():
            if gr not in named or not isinstance(pl, dict):
                continue
            named[gr].update(int(i) for i in pl.get('weapons') or [])
            named[gr].update(int(i) for i in pl.get('shields') or [])
            for lst in (pl.get('jewels') or {}).values():
                named[gr].update(int(i) for i in lst or [])
            for s in pl.get('sets') or []:
                parts = [int(i) for i in s.get('parts') or []]
                named[gr].update(parts)
                named_sets[gr].update(parts)
    for cls, entry in (cg.get('class_plan') or {}).items():
        for gr, pl in ((entry or {}).get('grades') or {}).items():
            if gr not in named or not isinstance(pl, dict):
                continue
            for a in pl.get('armor') or []:
                parts = [int(i) for i in a.get('parts') or []]
                named[gr].update(parts)
                named_sets[gr].update(parts)
            for w in pl.get('weapons') or []:
                named[gr].update(int(i) for i in w.get('ids') or [])
    for gr, groups in (cg.get('jewels_common') or {}).items():
        if gr in named:
            for lst in groups or []:
                named[gr].update(int(i) for i in lst or [])
    return named, named_sets


def set_pieces(armor_sets, gear):
    """armor_sets.json set -> (grade, kind, prefix, piece ids): its parts, its shield and the pieces of the grade named like it."""
    out = []
    for s in armor_sets.get('sets') or []:
        grade = s.get('grade') or 'NONE'
        name = s.get('name') or ''
        cut = name.rfind(' ')
        prefix = name[:cut] if cut > 0 else name
        ids = set()
        for key in ('parts', 'shield'):
            v = s.get(key) or []
            for part in (v if isinstance(v, list) else [v]):
                if isinstance(part, dict) and 'id' in part:
                    ids.add(int(part['id']))
        for g in gear.values():
            if g['grade'] == grade and g['slot'] not in ('weapon',) + JEWEL_SLOTS and g['name'].startswith(prefix + ' '):
                ids.add(g['id'])
        kind = s.get('kind') or ''
        if not kind or kind == 'null':
            names = ' '.join(gear[i]['name'] for i in ids if i in gear)
            kind = 'robe' if any(w in names.split() for w in ('Tunic', 'Robe', 'Stockings')) else 'light' if 'Leather' in names else 'heavy'
        out.append((grade, kind, prefix, ids))
    return out


def top_sets(sets, gear, marked_grades):
    """AiData.loadTopSets: for a grade (C+) gear.json does not mark, the 2 dearest sets of each kind are top."""
    by = {}
    for grade, kind, prefix, ids in sets:
        if GRADES.index(grade) < 2 or grade in marked_grades:
            continue
        by.setdefault(grade, {}).setdefault(kind, {}).setdefault(prefix, set()).update(ids)
    out = set()
    for grade, kinds in by.items():
        for kind, prefixes in kinds.items():
            ranked = sorted(prefixes.items(), key=lambda kv: -sum(gear[i]['price'] for i in kv[1] if i in gear))
            for prefix, ids in ranked[:TOP_SETS_PER_KIND]:
                out.update(ids)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--kb', default='kb')
    ap.add_argument('--out', default='kb')
    ap.add_argument('--overrides', default=os.path.join('kb', 'tools', 'gear_tier_overrides.txt'))
    a = ap.parse_args()
    items = load(os.path.join(a.kb, 'gear.json'))['items']
    gear = {g['id']: g for g in items}
    by_name = {g['name']: g['id'] for g in items}
    cg = load(os.path.join(a.kb, 'class_gear.json'))
    sa = load(os.path.join(a.kb, 'special_abilities.json'))
    armor_sets = load(os.path.join(a.kb, 'armor_sets.json'))

    # The base of a variant: a weapon with a special ability -> its weapon; a Sealed piece -> its unsealed pieces.
    base = {}
    for b in sa.get('bestow') or []:
        if b.get('product') in gear and b.get('weapon') in gear:
            base[b['product']] = b['weapon']
    for g in items:
        if g['id'] in base or g['slot'] != 'weapon' or ' - ' not in g['name']:
            continue
        b = by_name.get(g['name'].split(' - ', 1)[0])
        if b is not None and b != g['id'] and gear[b]['grade'] == g['grade'] and gear[b]['slot'] == 'weapon':
            base[g['id']] = b
    unsealed = {}
    for u in sa.get('unseal') or []:
        if u.get('sealed') in gear and u.get('to') in gear:
            unsealed.setdefault(u['sealed'], set()).add(u['to'])
    for g in items:
        if g['sealed'] and g['id'] not in unsealed:
            b = by_name.get(g['name'].replace('Sealed ', '', 1))
            if b is not None:
                unsealed[g['id']] = {b}

    named, named_sets = table_ids(cg)
    sets = set_pieces(armor_sets, gear)
    whole = {gr: set() for gr in GRADES}  # every piece of a set the table names
    for grade, kind, prefix, ids in sets:
        if ids & named_sets.get(grade, set()):
            whole[grade].update(ids)
    marked = set(g['id'] for g in items if g.get('top'))
    marked_grades = set(gear[i]['grade'] for i in marked)
    topset = top_sets(sets, gear, marked_grades)

    tier = {}
    why = {}
    plain = [g for g in items if g['grade'] in TIER_GRADES and g['id'] not in base and not g['sealed'] and not g.get('coupon') and not g.get('temp')]
    for g in plain:
        i, gr = g['id'], g['grade']
        if i in named[gr] or i in whole[gr]:
            tier[i], why[i] = 'Top', 'table'
        elif i in marked or i in topset:
            tier[i], why[i] = 'Top', 'top'
    groups = {}
    for g in plain:
        groups.setdefault((g['grade'], group_of(g)), []).append(g)
    steps_of = {}
    for key, members in groups.items():
        steps = sorted(set(g['price'] for g in members if g['price'] > 0))
        k = len(steps) // 3
        cut = steps[k - 1] if k >= 1 else None
        steps_of[key] = {'steps': len(steps), 'low_up_to': cut}
        for g in members:
            if g['id'] in tier:
                continue
            if cut is not None and 0 < g['price'] <= cut:
                tier[g['id']], why[g['id']] = 'Low', 'price'
            else:
                tier[g['id']], why[g['id']] = 'Mid', 'price'
    overrides, problems = read_overrides(a.overrides, by_name)
    for i, t in overrides.items():
        if i in gear and gear[i]['grade'] in TIER_GRADES:
            tier[i], why[i] = t, 'override'
        else:
            problems.append('override %d: not a D-S piece of gear.json' % i)
    for g in items:
        i = g['id']
        if g['grade'] not in TIER_GRADES or i in tier:
            continue
        if i in base:
            t = tier.get(base[i], 'Mid')
            tier[i], why[i] = t, why.get(base[i], 'price')
        elif g['sealed']:
            ts = [tier.get(u, 'Mid') for u in unsealed.get(i, ())]
            t = max(ts, key=TIERS.index) if ts else 'Mid'
            tier[i], why[i] = ('Mid' if t == 'Low' else t), 'sealed'
        else:
            tier[i], why[i] = 'Mid', 'coupon'
        if i in overrides:
            tier[i], why[i] = overrides[i], 'override'

    out_items = {}
    counts = {gr: {t: 0 for t in TIERS} for gr in TIER_GRADES}
    for i in sorted(tier):
        g = gear[i]
        rec = {'name': g['name'], 'grade': g['grade'], 'group': group_of(g), 'tier': tier[i], 'why': why[i]}
        if i in base:
            rec['base'] = base[i]
        out_items[str(i)] = rec
        counts[g['grade']][tier[i]] += 1
    meta = {
        'generator': 'kb/tools/gen_gear_tier.py',
        'adr': 'ADR-0101',
        'sources': ['kb/class_gear.json (plan, class_plan, jewels_common) - the class table', 'kb/gear.json top and reference prices',
                    'kb/armor_sets.json (whole sets, the top sets of AiData.loadTopSets)', 'kb/special_abilities.json (bestow, unseal)',
                    'kb/tools/gear_tier_overrides.txt (hand corrections)'],
        'rule': 'Top - the class table / top; Low - the lowest third of the distinct price steps of the group; Mid - the rest',
        'counts': counts,
        'groups': {'%s %s' % k: v for k, v in sorted(steps_of.items())},
        'problems': problems,
    }
    os.makedirs(a.out, exist_ok=True)
    path = os.path.join(a.out, 'gear_tier.json')
    with open(path, 'w', encoding='utf-8', newline='\n') as f:
        json.dump({'format': 1, '_meta': meta, 'items': out_items}, f, ensure_ascii=False, indent=1, sort_keys=False)
        f.write('\n')
    for gr in TIER_GRADES:
        c = counts[gr]
        print('%s: Low %d, Mid %d, Top %d' % (gr, c['Low'], c['Mid'], c['Top']))
    for p in problems:
        print('PROBLEM ' + p)
    print('GEAR TIER DONE items=%d -> %s' % (len(out_items), path))
    return 0


if __name__ == '__main__':
    sys.exit(main())
