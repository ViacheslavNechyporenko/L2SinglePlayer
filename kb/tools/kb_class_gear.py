"""Class gear plan for L2_Bot_Build (Core 07.11, user: "mages buy magic gear, fighters fighter gear, by class and profession;
set weapons, armor and jewels for each of the 31 professions for <20, 20+, 40+, 52+, 76+").

Input (kb dir): items.json (stats, bodypart, desc), gear.json (what the bots can wear and buy), armor_sets.json (set parts, bonus).
Output:
  class_gear.json - roles (weapon kinds, stat the weapon is judged by, armor type, shield, preferred sets per grade), the role of every
                    class id (base, 1st, 2nd, 3rd profession), and the resolved plan: per role and grade the weapon ids (best first),
                    the set part ids of the 1st and 2nd preferred set, the jewel ids (best M.Def first).
  gear.json       - rewritten in place without items a player cannot wear (pet weapons / armor "Only for wolves / hatchlings /
                    striders", "Monster Only", "For NPC") and with the stats the bots judge gear by (patk, matk, pdef, mdef, spd).
The role table below is hand-written (Interlude guides: nukers - casting speed robes Devotion -> Knowledge -> Karmian -> Avadon ->
Dark Crystal -> Major Arcana; healers / buffers / summoners - MP robes Divine -> Blue Wolf -> Majestic; tanks - HP heavy
Brigandine -> Full Plate / Composite -> Doom / Avadon -> Dark Crystal -> Imperial Crusader; melee - Brigandine -> Full Plate ->
Blue Wolf -> Majestic / Nightmare -> Imperial; daggers - Reinforced -> Plated -> Doom light -> Dark Crystal light -> Draconic;
archers - Manticore -> Plated -> Zubei light -> Majestic light -> Draconic). Set names must exist in armor_sets.json; a set or
single piece the KB does not know is reported and skipped.
Core 07.11d (user: "Shadow weapons - the bots could take them for the coupon, fitting their class"): with --datapack, the items
the exchange coupons buy (multisells whose only ingredient is an "... Exchange Coupon": Miss Queen's Apprentice Adventurer's / Traveler's
weapons, the Shadow weapons of the weapon merchants) are added to gear.json with "coupon" (the coupon id) and "temp" (minutes of wear of
a Shadow item, 0 = for good); class_gear.json gets "coupons" (coupon -> merchant NPCs, products), "class_change_coupons" (tier ->
[coupon, count], what the village masters give at a class change) and "coupon_givers" (Miss Queen: script, event, coupon, class tier,
levels). Coupon items never enter the role plans (they cannot be bought).
Core 08.12 (owner's table kb/tools/class_gear_table.txt, parser kb_class_gear_table.py): with --datapack, class_gear.json also gets "sets"
(every armor set of the datapack), "piece_type" (pieces of one armor type inside a family of mixed types), "class_plan" (per 2nd
profession: armor and weapon variants per grade, the 1st profession plan, best SA and LS), "jewels_common", "epic_order" and
_meta.table / _meta.table_problems. The keys above are not changed by it. An armor name of the sections 01-31 that is not recognized
stops the run (exit 1, nothing written). --datapack may be the zip or the dist/game/data folder of the server tree.
Usage: python kb_class_gear.py --kb kb --out kb [--datapack kb/source/datapack.zip] [--table kb/tools/class_gear_table.txt]"""
import argparse, json, os, re, sys, zipfile, xml.etree.ElementTree as ET

sys.dont_write_bytecode = True  # no kb/tools/__pycache__ from the import below
import kb_class_gear_table

GRADES = ['NONE', 'D', 'C', 'B', 'A', 'S']
TIERS = [('<20', 'NONE', 1), ('20+', 'D', 20), ('40+', 'C', 40), ('52+', 'B', 52), ('61+', 'A', 61), ('76+', 'S', 76)]

# Role -> weapon kinds (best first), the stat a weapon is judged by, body armor type, shield, preferred sets per grade (1st, 2nd).
ROLES = {
    'TANK': dict(weapons=['SWORD1H', 'BLUNT1H'], stat='patk', armor='HEAVY', shield=True, sets={
        'NONE': ['Wooden Breastplate'], 'D': ['Brigandine Tunic', 'Mithril Breastplate'], 'C': ['Full Plate Armor', 'Composite Armor'],
        'B': ['Doom Plate Armor', 'Avadon Breastplate'], 'A': ['Dark Crystal Breastplate', 'Tallum Plate Armor'], 'S': ['Imperial Crusader Breastplate']}),
    'WARRIOR': dict(weapons=['SWORD2H', 'BLUNT2H', 'POLE'], stat='patk', armor='HEAVY', shield=False, sets={
        'NONE': ['Wooden Breastplate'], 'D': ['Brigandine Tunic', 'Mithril Breastplate'], 'C': ['Full Plate Armor', 'Composite Armor'],
        'B': ['Blue Wolf Breastplate', 'Zubei\'s Breastplate'], 'A': ['Majestic Plate Armor', 'Armor of Nightmare'], 'S': ['Imperial Crusader Breastplate']}),
    'DUELIST': dict(weapons=['DUAL', 'SWORD2H', 'SWORD1H'], stat='patk', armor='HEAVY', shield=False, sets={
        'NONE': ['Wooden Breastplate'], 'D': ['Brigandine Tunic', 'Mithril Breastplate'], 'C': ['Full Plate Armor', 'Composite Armor'],
        'B': ['Blue Wolf Breastplate', 'Zubei\'s Breastplate'], 'A': ['Majestic Plate Armor', 'Armor of Nightmare'], 'S': ['Imperial Crusader Breastplate']}),
    'POLEARM': dict(weapons=['POLE', 'SWORD2H'], stat='patk', armor='HEAVY', shield=False, sets={
        'NONE': ['Wooden Breastplate'], 'D': ['Brigandine Tunic', 'Mithril Breastplate'], 'C': ['Full Plate Armor', 'Composite Armor'],
        'B': ['Blue Wolf Breastplate', 'Zubei\'s Breastplate'], 'A': ['Majestic Plate Armor', 'Tallum Plate Armor'], 'S': ['Imperial Crusader Breastplate']}),
    'DESTROYER': dict(weapons=['BLUNT2H', 'SWORD2H'], stat='patk', armor='HEAVY', shield=False, sets={
        'NONE': ['Wooden Breastplate'], 'D': ['Brigandine Tunic', 'Mithril Breastplate'], 'C': ['Full Plate Armor', 'Composite Armor'],
        'B': ['Blue Wolf Breastplate', 'Doom Plate Armor'], 'A': ['Majestic Plate Armor', 'Armor of Nightmare'], 'S': ['Imperial Crusader Breastplate']}),
    'DAGGER': dict(weapons=['DAGGER'], stat='patk', armor='LIGHT', shield=False, sets={
        'NONE': [], 'D': ['Reinforced Leather Shirt', 'Manticore Skin Shirt'], 'C': ['Plated Leather', 'Mithril Shirt'],
        'B': ['Leather Armor of Doom', 'Zubei\'s Leather Shirt'], 'A': ['Dark Crystal Leather Armor', 'Leather Armor of Nightmare'], 'S': ['Draconic Leather Armor']}),
    'ARCHER': dict(weapons=['BOW'], stat='patk', armor='LIGHT', shield=False, sets={
        'NONE': [], 'D': ['Manticore Skin Shirt', 'Reinforced Leather Shirt'], 'C': ['Plated Leather', 'Mithril Shirt'],
        'B': ['Zubei\'s Leather Shirt', 'Leather Armor of Doom'], 'A': ['Majestic Leather Armor', 'Dark Crystal Leather Armor'], 'S': ['Draconic Leather Armor']}),
    'FIST': dict(weapons=['FIST'], stat='patk', armor='LIGHT', shield=False, sets={
        'NONE': [], 'D': ['Reinforced Leather Shirt', 'Manticore Skin Shirt'], 'C': ['Plated Leather', 'Theca Leather Armor'],
        'B': ['Leather Armor of Doom', 'Zubei\'s Leather Shirt'], 'A': ['Dark Crystal Leather Armor', 'Majestic Leather Armor'], 'S': ['Draconic Leather Armor']}),
    'DWARF_LIGHT': dict(weapons=['BLUNT1H', 'SWORD1H', 'DAGGER'], stat='patk', armor='LIGHT', shield=False, sets={
        'NONE': [], 'D': ['Reinforced Leather Shirt', 'Manticore Skin Shirt'], 'C': ['Plated Leather', 'Theca Leather Armor'],
        'B': ['Leather Armor of Doom', 'Zubei\'s Leather Shirt'], 'A': ['Dark Crystal Leather Armor', 'Tallum Leather Armor'], 'S': ['Draconic Leather Armor']}),
    'DWARF_HEAVY': dict(weapons=['BLUNT1H', 'SWORD1H'], stat='patk', armor='HEAVY', shield=True, sets={
        'NONE': ['Wooden Breastplate'], 'D': ['Brigandine Tunic', 'Mithril Breastplate'], 'C': ['Full Plate Armor', 'Composite Armor'],
        'B': ['Doom Plate Armor', 'Blue Wolf Breastplate'], 'A': ['Dark Crystal Breastplate', 'Majestic Plate Armor'], 'S': ['Imperial Crusader Breastplate']}),
    'NUKER': dict(weapons=['MAGIC'], stat='matk', armor='MAGIC', shield=False, sets={
        'NONE': ['Tunic of Devotion'], 'D': ['Tunic of Knowledge', 'Mithril Tunic'], 'C': ['Karmian Tunic', 'Demon\'s Tunic'],
        'B': ['Avadon Robe', 'Tunic of Zubei'], 'A': ['Dark Crystal Robe', 'Robe of Nightmare'], 'S': ['Major Arcana Robe']}),
    'SUMMONER': dict(weapons=['MAGIC'], stat='matk', armor='MAGIC', shield=False, sets={
        'NONE': ['Tunic of Devotion'], 'D': ['Mithril Tunic', 'Tunic of Knowledge'], 'C': ['Karmian Tunic', 'Divine Tunic'],
        'B': ['Blue Wolf Tunic', 'Avadon Robe'], 'A': ['Majestic Robe', 'Dark Crystal Robe'], 'S': ['Major Arcana Robe']}),
    'HEALER': dict(weapons=['MAGIC'], stat='matk', armor='MAGIC', shield=False, sets={
        'NONE': ['Tunic of Devotion'], 'D': ['Mithril Tunic', 'Tunic of Knowledge'], 'C': ['Divine Tunic', 'Karmian Tunic'],
        'B': ['Blue Wolf Tunic', 'Avadon Robe'], 'A': ['Tallum Tunic', 'Majestic Robe'], 'S': ['Major Arcana Robe']}),
    # Core 26.11b (user 26.11: "the Bishop - Tallum, I think; check the guides"): healers build the Tallum Tunic in A (WIT+2 INT-2, Casting Spd.
    # +15%, M. Def. +8%) - the KB guides list every robe set of the grade, the order here is the choice.
    'BUFFER': dict(weapons=['MAGIC'], stat='matk', armor='MAGIC', shield=False, sets={
        'NONE': ['Tunic of Devotion'], 'D': ['Mithril Tunic', 'Tunic of Knowledge'], 'C': ['Divine Tunic', 'Karmian Tunic'],
        'B': ['Blue Wolf Tunic', 'Tunic of Doom'], 'A': ['Majestic Robe', 'Tallum Tunic'], 'S': ['Major Arcana Robe']}),
}

# 2nd professions (31) -> role; the 3rd profession and the classes before it take the role of their 2nd profession.
SECOND = {
    2: ('Gladiator', 'DUELIST'), 3: ('Warlord', 'POLEARM'), 5: ('Paladin', 'TANK'), 6: ('Dark Avenger', 'TANK'),
    8: ('Treasure Hunter', 'DAGGER'), 9: ('Hawkeye', 'ARCHER'), 12: ('Sorcerer', 'NUKER'), 13: ('Necromancer', 'NUKER'),
    14: ('Warlock', 'SUMMONER'), 16: ('Bishop', 'HEALER'), 17: ('Prophet', 'BUFFER'), 20: ('Temple Knight', 'TANK'),
    21: ('Swordsinger', 'TANK'), 23: ('Plains Walker', 'DAGGER'), 24: ('Silver Ranger', 'ARCHER'), 27: ('Spellsinger', 'NUKER'),
    28: ('Elemental Summoner', 'SUMMONER'), 30: ('Elven Elder', 'HEALER'), 33: ('Shillien Knight', 'TANK'), 34: ('Bladedancer', 'DUELIST'),
    36: ('Abyss Walker', 'DAGGER'), 37: ('Phantom Ranger', 'ARCHER'), 40: ('Spellhowler', 'NUKER'), 41: ('Phantom Summoner', 'SUMMONER'),
    43: ('Shillien Elder', 'HEALER'), 46: ('Destroyer', 'DESTROYER'), 48: ('Tyrant', 'FIST'), 51: ('Overlord', 'BUFFER'),
    52: ('Warcryer', 'BUFFER'), 55: ('Bounty Hunter', 'DWARF_LIGHT'), 57: ('Warsmith', 'DWARF_HEAVY'),
}
THIRD = {88: 2, 89: 3, 90: 5, 91: 6, 92: 9, 93: 8, 94: 12, 95: 13, 96: 14, 97: 16, 98: 17, 99: 20, 100: 21, 101: 23, 102: 24, 103: 27,
         104: 28, 105: 30, 106: 33, 107: 34, 108: 36, 109: 37, 110: 40, 111: 41, 112: 43, 113: 46, 114: 48, 115: 51, 116: 52, 117: 55, 118: 57}
# Base and 1st classes: the role until the calling (AiCareer target) or the class chain says more.
BEFORE = {0: 'WARRIOR', 1: 'WARRIOR', 4: 'TANK', 7: 'DAGGER', 10: 'NUKER', 11: 'NUKER', 15: 'HEALER', 18: 'TANK', 19: 'TANK', 22: 'DAGGER',
          25: 'NUKER', 26: 'NUKER', 29: 'HEALER', 31: 'DUELIST', 32: 'TANK', 35: 'DAGGER', 38: 'NUKER', 39: 'NUKER', 42: 'HEALER',
          44: 'DESTROYER', 45: 'DESTROYER', 47: 'FIST', 49: 'BUFFER', 50: 'BUFFER', 53: 'DWARF_HEAVY', 54: 'DWARF_LIGHT', 56: 'DWARF_HEAVY'}
PET = re.compile(r'only for (wolves|hatchlings?|striders?|pets?|baby pets?)|exclusively used by (a |the )?(hatchling|wolf|strider|pet)|for (wolves|hatchlings|striders)', re.I)
JUNK = re.compile(r'^(Test |_|\s*$)|^Sealed ', re.I)
BAD_NAME = re.compile(r'^(Monster Only|For NPC)|Canine$|^Wolf\'s |^Hatchling\'s |Panzer Coat$', re.I)


def kind_of(d):
    """Weapon kind like gen_economy.py (d = the datapack item's <set> values + type)."""
    if d.get('type') != 'Weapon':
        return ''
    if d.get('is_magic_weapon') == 'true':
        return 'MAGIC'
    wt = d.get('weapon_type', '')
    two = d.get('bodypart') == 'lrhand'
    if wt in ('SWORD', 'BLUNT'):
        return wt + ('2H' if two else '1H')
    return {'DAGGER': 'DAGGER', 'BOW': 'BOW', 'POLE': 'POLE', 'DUALFIST': 'FIST', 'DUAL': 'DUAL', 'ETC': 'MAGIC'}.get(wt, wt)


ARMOR_SLOT = {'chest': 'chest', 'onepiece': 'chest', 'fullarmor': 'chest', 'legs': 'legs', 'head': 'head', 'gloves': 'gloves', 'feet': 'feet',
              'lhand': 'shield', 'neck': 'neck', 'rear;lear': 'ear', 'rfinger;lfinger': 'finger'}


def coupon_data(zpath, items):
    """Coupon exchanges, products, class change coupons and Miss Queen's coupon events from the datapack zip."""
    z = kb_class_gear_table.open_datapack(zpath)
    names = z.namelist()
    root = next((n[:n.index('multisell/')] for n in names if '/multisell/' in n or n.startswith('multisell/')), '')
    coupons = {i for i, d in items.items() if 'Exchange Coupon' in (d.get('name') or '') and d.get('type') == 'EtcItem'}
    exchanges = {}  # coupon -> dict(npcs, lists, products)
    for n in names:
        if not n.startswith(root + 'multisell/') or not n.endswith('.xml'):
            continue
        try:
            r = ET.fromstring(z.read(n))
        except ET.ParseError:
            continue
        npcs = [int(x.text) for x in r.iter('npc') if (x.text or '').strip().isdigit()]
        for it in r.iter('item'):
            ing = it.findall('ingredient')
            prod = it.findall('production')
            if len(ing) != 1 or len(prod) != 1 or int(ing[0].get('id')) not in coupons:
                continue
            e = exchanges.setdefault(int(ing[0].get('id')), dict(npcs=set(), lists=set(), products=[]))
            e['npcs'].update(npcs)
            e['lists'].add(int(os.path.basename(n)[:-4]) if os.path.basename(n)[:-4].isdigit() else 0)
            pid = int(prod[0].get('id'))
            if pid not in e['products']:
                e['products'].append(pid)
    want = {p for e in exchanges.values() for p in e['products']}
    sets = {}
    for n in names:
        if n.startswith(root + 'stats/items/') and n.endswith('.xml'):
            for it in ET.fromstring(z.read(n)).findall('item'):
                i = int(it.get('id'))
                if i in want:
                    d = {x.get('name'): x.get('val') for x in it.findall('set')}
                    d['type'] = it.get('type')
                    d['name'] = it.get('name')
                    sets[i] = d
    # Class change: the village masters give Shadow coupons (scripts/village_master/*Change1|2: giveItems(player, CONST, 15)).
    change = {}
    for n in names:
        m = re.search(r'scripts/village_master/[^/]*Change([12])/[^/]*\.java$', n)
        if not m:
            continue
        src = z.read(n).decode('utf-8', 'replace')
        consts = {k: int(v) for k, v in re.findall(r'\bint\s+(\w+)\s*=\s*(\d+)\s*;', src)}
        for c, cnt in re.findall(r'giveItems\(player,\s*(\w+),\s*(\d+)\)', src):
            cid = consts.get(c, int(c) if c.isdigit() else 0)
            if cid in coupons:
                change[m.group(1)] = [cid, int(cnt)]
    # Coupon givers (custom/MissQueen): event "x" -> giveItems(player, CONST, n) under "getPlayerClass().level() == T" and "getLevel() >= A ... <= B".
    givers = []
    for n in names:
        if not n.endswith('.java') or 'scripts/custom/' not in n:
            continue
        src = z.read(n).decode('utf-8', 'replace')
        consts = {k: int(v) for k, v in re.findall(r'\bint\s+(\w+)\s*=\s*(\d+)\s*;', src)}
        npc = re.search(r'addStartNpc\((\w+)\)', src)
        npc_id = consts.get(npc.group(1)) if npc else None
        for m in re.finditer(r'event\.equals\("(\w+)"\)\)\s*\{(.*?)(?=\n\t\telse if \(event|\n\t\treturn htmltext)', src, re.S):
            body = m.group(2)
            g = re.search(r'giveItems\(player,\s*(\w+),\s*(\d+)\)', body)
            if not g or consts.get(g.group(1)) not in coupons:
                continue
            tier = re.search(r'getPlayerClass\(\)\.level\(\)\s*==\s*(\d+)', body)
            lo = re.search(r'getLevel\(\)\s*>=\s*(\d+)', body)
            hi = re.search(r'getLevel\(\)\s*<=\s*(\d+)', body)
            var = re.search(r'getInt\("(\w+)"\)', body)
            givers.append(dict(npc=npc_id, script=n.rsplit('/', 2)[-2], event=m.group(1), coupon=consts[g.group(1)], count=int(g.group(2)),
                               tier=int(tier.group(1)) if tier else -1, min=int(lo.group(1)) if lo else 1, max=int(hi.group(1)) if hi else 99,
                               var=var.group(1) if var else ''))
    return exchanges, sets, change, givers


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--kb', required=True)
    ap.add_argument('--out', required=True)
    ap.add_argument('--npc-ids', default='', help='json list of item ids with for_npc=true (datapack), optional')
    ap.add_argument('--datapack', default='', help='kb/source/datapack.zip or dist/game/data: coupon weapons (Core 07.11d), the table sections (Core 08.12)')
    ap.add_argument('--table', default=os.path.join(os.path.dirname(os.path.abspath(__file__)), 'class_gear_table.txt'),
                    help="the owner's class gear table (Core 08.12)")
    a = ap.parse_args()
    npc_ids = set(json.load(open(a.npc_ids))) if a.npc_ids else set()
    items = json.load(open(os.path.join(a.kb, 'items.json'), encoding='utf-8'))['items']
    items = {int(k): v for k, v in items.items()} if isinstance(items, dict) else {v['id']: v for v in items}
    gear_root = json.load(open(os.path.join(a.kb, 'gear.json'), encoding='utf-8'))
    sets = json.load(open(os.path.join(a.kb, 'armor_sets.json'), encoding='utf-8'))['sets']

    # 1. gear.json: no pet / monster items, stats for judging.
    kept, dropped = [], []
    for g in gear_root['items']:
        d = items.get(g['id'], {})
        if PET.search(d.get('desc', '') or '') or BAD_NAME.search(g['name']) or g.get('pet') or g['id'] in npc_ids:
            dropped.append(g['name'])
            continue
        st = d.get('stats') or {}
        g['patk'] = int(st.get('pAtk', 0))
        g['matk'] = int(st.get('mAtk', 0))
        g['pdef'] = int(st.get('pDef', 0))
        g['mdef'] = int(st.get('mDef', 0))
        g['spd'] = int(st.get('pAtkSpd', 0))
        kept.append(g)
    # 1b. Core 07.11d: what the exchange coupons buy (not sold anywhere, so not in gen_economy's gear).
    coupons, change, givers = {}, {}, []
    if a.datapack:
        exchanges, sets_xml, change, givers = coupon_data(a.datapack, items)
        known = {g['id'] for g in kept}
        added = 0
        for cid, e in sorted(exchanges.items()):
            coupons[str(cid)] = dict(name=items.get(cid, {}).get('name', str(cid)), npcs=sorted(e['npcs']), lists=sorted(e['lists']), products=e['products'])
            for pid in e['products']:
                d = sets_xml.get(pid)
                if d is None:
                    continue
                slot = 'weapon' if d['type'] == 'Weapon' else ARMOR_SLOT.get(d.get('bodypart'))
                if slot is None:
                    continue
                st = items.get(pid, {}).get('stats') or {}
                g = dict(id=pid, name=d['name'], grade=d.get('crystal_type', 'NONE') if d.get('crystal_type', 'NONE') in GRADES else 'NONE', slot=slot,
                         full=d.get('bodypart') in ('onepiece', 'fullarmor'), kind=kind_of(d), atype=d.get('armor_type', '') if d['type'] == 'Armor' else '',
                         price=0, gm=False, craft=[], sealed=False, top=False, coupon=cid, temp=int(d.get('duration') or 0),
                         patk=int(st.get('pAtk', 0)), matk=int(st.get('mAtk', 0)), pdef=int(st.get('pDef', 0)), mdef=int(st.get('mDef', 0)), spd=int(st.get('pAtkSpd', 0)))
                if pid in known:
                    kept = [x for x in kept if x['id'] != pid]
                kept.append(g)
                added += 1
        print('coupons: %d coupon(s), %d product(s) in gear.json, class change %s, givers %s' % (len(coupons), added, change, [(x['event'], x['coupon']) for x in givers]))
    gear_root['items'] = kept
    # 1c. Core 08.12: the owner's table (before anything is written: an unknown armor name stops the run).
    table, table_problems, table_meta = None, [], None
    if not a.datapack:
        print('WARNING: no --datapack: class_gear.json is written without the table sections (sets, piece_type, class_plan, jewels_common, epic_order)')
    elif not os.path.isfile(a.table):
        print('WARNING: no table %s: class_gear.json is written without the table sections' % a.table)
    else:
        text = kb_class_gear_table.table_text(a.table)
        professions = {str(k): v[0] for k, v in SECOND.items()}
        sa_path = os.path.join(a.kb, 'special_abilities.json')
        sa_bases = {b['weapon'] for b in json.load(open(sa_path, encoding='utf-8'))['bestow']} if os.path.isfile(sa_path) else set()
        if not sa_bases:
            print('WARNING: no %s: same-name weapons are not told apart by their SA bases' % sa_path)
        try:
            table, table_problems, report = kb_class_gear_table.build(text, items, {g['id']: g for g in kept},
                                                                      kb_class_gear_table.open_datapack(a.datapack), professions, sa_bases)
        except kb_class_gear_table.TableError as e:
            print('TABLE FAILED (%s):' % a.table)
            for line in str(e).split('\n'):
                print('  ' + line)
            sys.exit(1)
        root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        rel = os.path.relpath(os.path.abspath(a.table), root).replace('\\', '/')
        table_meta = dict(file=rel, sha=kb_class_gear_table.table_sha(text))
        print('table %s: %d classes, %d sets, %d typed pieces, %d problem(s)' % (rel, len(table['class_plan']), len(table['sets']),
                                                                               len(table['piece_type']), len(table_problems)))
        for f in report['families']:
            print('  family: ' + '; '.join('%d %s %s %s' % x for x in f))
        for k, v in sorted(report['aliases'].items()):
            print('  alias: %s -> %s' % (k, v))
        for x in report['expanded']:
            print('  expanded: ' + x)
        for x in report['filled']:
            print('  grade from the 1st profession: ' + x)
        for p in table_problems:
            print('  problem: ' + p)
    gear_root.setdefault('_meta', {})['class_gear'] = 'pet / monster items removed by kb_class_gear.py: %d' % len(dropped)
    json.dump(gear_root, open(os.path.join(a.out, 'gear.json'), 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))
    print('gear.json: %d items kept, %d pet / monster items removed' % (len(kept), len(dropped)))

    by_id = {g['id']: g for g in kept}
    set_by_name = {s['name']: s for s in sets}
    # Full Plate Armor (one piece) is not a 3-part set in the KB: its set = the armor + helmet (+ shield for tanks).
    extra_sets = {'Full Plate Armor': ['Full Plate Armor', 'Full Plate Helmet'], 'Composite Armor': ['Composite Armor', 'Composite Helmet']}
    gear_by_name = {}
    for g in kept:
        gear_by_name.setdefault(g['name'], g)

    def set_parts(name):
        if name in extra_sets:
            return [gear_by_name[n]['id'] for n in extra_sets[name] if n in gear_by_name]
        s = set_by_name.get(name)
        if s is None:
            return None
        return [p['id'] for p in s['parts'] if p['id'] in by_id]

    problems = []
    plan = {}
    for role, r in ROLES.items():
        plan[role] = {}
        for gi, grade in enumerate(GRADES):
            # Weapons: the role's kinds, best stat first (then attack speed, then price); two-handers never for a shield role.
            weapons = [g for g in kept if g['slot'] == 'weapon' and g['grade'] == grade and g['kind'] in r['weapons'] and not g.get('sealed') and not g.get('coupon')
                       and ' - ' not in g['name'] and not JUNK.search(g['name']) and (r['stat'] != 'patk' or g['patk'] >= g['matk']) and not (r['shield'] and items.get(g['id'], {}).get('bodypart') == 'lrhand')]
            weapons.sort(key=lambda g: (r['weapons'].index(g['kind']), -g[r['stat']], -g['spd'], -g['price']))
            sets_ids = []
            for name in r['sets'].get(grade, []):
                parts = set_parts(name)
                if not parts:
                    problems.append('%s %s: set "%s" not in the KB' % (role, grade, name))
                    continue
                sets_ids.append(dict(name=name, parts=parts))
            jewels = {}
            for slot in ('neck', 'ear', 'finger'):
                lst = [g for g in kept if g['slot'] == slot and g['grade'] == grade and not g.get('sealed') and not JUNK.search(g['name']) and not g.get('coupon')]
                lst.sort(key=lambda g: (-g['mdef'], -g['price']))
                jewels[slot] = [g['id'] for g in lst[:3]]
            shields = []
            if r['shield']:
                lst = [g for g in kept if g['slot'] == 'shield' and g['grade'] == grade and not g.get('sealed') and not JUNK.search(g['name']) and not g.get('coupon')]
                lst.sort(key=lambda g: (-g['pdef'], -g['price']))
                shields = [g['id'] for g in lst[:3]]
            plan[role][grade] = dict(weapons=[g['id'] for g in weapons[:5]], sets=sets_ids, jewels=jewels, shields=shields)
            if not weapons:
                problems.append('%s %s: no weapon of kinds %s' % (role, grade, r['weapons']))

    classes = {}
    for cid, role in BEFORE.items():
        classes[str(cid)] = role
    for cid, (_, role) in SECOND.items():
        classes[str(cid)] = role
    for cid, second in THIRD.items():
        classes[str(cid)] = SECOND[second][1]
    out = dict(_meta=dict(generator='kb/tools/kb_class_gear.py', tiers=[dict(name=n, grade=g, level=l) for n, g, l in TIERS],
                          professions={str(k): v[0] for k, v in SECOND.items()}, problems=problems),
               roles={k: dict(weapons=v['weapons'], stat=v['stat'], armor=v['armor'], shield=v['shield'], sets=v['sets']) for k, v in ROLES.items()},
               classes=classes, plan=plan, coupons=coupons, class_change_coupons=change, coupon_givers=givers)
    if table is not None:
        out['_meta']['table'] = table_meta
        out['_meta']['table_problems'] = table_problems
        out.update(table)
    json.dump(out, open(os.path.join(a.out, 'class_gear.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('class_gear.json: %d roles, %d classes, %d problem(s)' % (len(ROLES), len(classes), len(problems)))
    for p in problems:
        print('  ' + p)
    # Human-readable table: profession, tier -> weapon / set / jewels.
    names = {g['id']: g['name'] for g in kept}
    with open(os.path.join(a.out, 'class_gear.txt'), 'w', encoding='utf-8') as f:
        for cid, (pname, role) in sorted(SECOND.items()):
            f.write('%s (%d) - %s\n' % (pname, cid, role))
            for tname, grade, lvl in TIERS:
                pg = plan[role][grade]
                w = names.get(pg['weapons'][0], '-') if pg['weapons'] else '-'
                s = pg['sets'][0]['name'] if pg['sets'] else '-'
                j = ', '.join(names[pg['jewels'][k][0]] for k in ('neck', 'ear', 'finger') if pg['jewels'][k])
                f.write('  %-4s %s: weapon %s; armor %s; jewels %s%s\n' % (tname, grade, w, s, j,
                        ('; shield ' + names[pg['shields'][0]]) if pg['shields'] else ''))
    print('class_gear.txt written')


if __name__ == '__main__':
    main()
