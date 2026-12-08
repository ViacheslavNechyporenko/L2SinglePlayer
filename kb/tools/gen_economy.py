"""L2_Bot_Build economy data generator (stdlib only). Source: the server datapack (kb/source/datapack.zip unpacked).
Writes into kb/ (deployed to server\\game\\data\\aibots\\kb by setup\\09/10):
  crafting.json - Giran crafter NPCs 50110-50121, their pages and every Recipes.xml entry they perform
                  (ingredients exactly as the datapack: B/A/S recipes consume the recipe item itself), fee, success rate;
  gear.json     - every weapon/armor/jewel: grade, slot, weapon kind / armor type, reference price, GM shop flag, recipes;
  travel.json   - town gatekeepers and their NORMAL teleports between towns (fee), for multi-hop travel;
  supplies.json - consumables bots buy (potions, SOE, shots, arrows): price and the merchant NPC ids that sell them.
Usage: python gen_economy.py <datapack_dir> <kb_dir>"""
import glob, json, os, sys, xml.etree.ElementTree as ET

dp, kb = sys.argv[1], sys.argv[2]
GRADES = ['NONE', 'D', 'C', 'B', 'A', 'S']

# ------------------------------------------------------------------ items
items = {}
for f in glob.glob(dp + '/stats/items/*.xml'):
    for it in ET.parse(f).getroot().findall('item'):
        d = {s.get('name'): s.get('val') for s in it.findall('set')}
        d['type'] = it.get('type')
        d['name'] = it.get('name')
        items[int(it.get('id'))] = d

def price(i):
    try:
        return int(items[i].get('price') or 0)
    except KeyError:
        return 0

def name(i):
    return items[i]['name'] if i in items else str(i)

JEWEL = {'neck': 'neck', 'rear;lear': 'ear', 'rfinger;lfinger': 'finger'}
def slot_of(d):
    b = d.get('bodypart')
    if d['type'] == 'Weapon':
        return 'weapon'
    if b in JEWEL:
        return JEWEL[b]
    return {'chest': 'chest', 'onepiece': 'chest', 'fullarmor': 'chest', 'legs': 'legs', 'head': 'head', 'gloves': 'gloves',
            'feet': 'feet', 'lhand': 'shield'}.get(b)

def kind_of(d):
    if d['type'] != 'Weapon':
        return ''
    if d.get('is_magic_weapon') == 'true':
        return 'MAGIC'
    wt = d.get('weapon_type', '')
    two = d.get('bodypart') == 'lrhand'
    if wt in ('SWORD', 'BLUNT'):
        return wt + ('2H' if two else '1H')
    return {'DAGGER': 'DAGGER', 'BOW': 'BOW', 'POLE': 'POLE', 'DUALFIST': 'FIST', 'DUAL': 'DUAL', 'ETC': 'MAGIC'}.get(wt, wt)

# ------------------------------------------------------------------ recipes
recipes = []
seen = set()
for r in ET.parse(dp + '/Recipes.xml').getroot().findall('item'):
    p = r.find('production')
    prod, cnt = int(p.get('id')), int(p.get('count'))
    ing = [[int(i.get('id')), int(i.get('count'))] for i in r.findall('ingredient')]
    sig = (prod, cnt, tuple(map(tuple, sorted(ing))), int(r.get('successRate')))
    if sig in seen:
        continue  # identical duplicate in Recipes.xml
    seen.add(sig)
    recipes.append(dict(id=int(r.get('id')), recipeItem=int(r.get('recipeId')), rate=int(r.get('successRate')), prod=prod, cnt=cnt, ing=ing))

# Fee: share of the product's reference price, falling with grade (anchors from the user: S weapon ~15kk, S armor part ~2kk, D part ~200k).
FEE_SHARE = {'NONE': 0.5, 'D': 0.8, 'C': 0.6, 'B': 0.45, 'A': 0.35, 'S': 0.31}
# 15.11 (user: "make the Giran craft prices 3 times lower"): every fee / 3 (players pay it, bots BotCraftFeePercent of it).
FEE_DIVISOR = 3
def nice(v):
    if v < 1000:
        return max(100, int(round(v, -1)))
    s = len(str(int(v))) - 2
    return int(round(v / 10 ** s) * 10 ** s)

def fee_of(r, cat):
    d = items[r['prod']]
    value = price(r['prod']) * r['cnt']
    if cat in ('res', 'cons'):
        return nice(value * 0.10 / FEE_DIVISOR)
    return nice(value * FEE_SHARE[d.get('crystal_type', 'NONE')] / FEE_DIVISOR)

def category(r):
    d = items.get(r['prod'])
    if d is None:
        return None
    if d['type'] == 'EtcItem':
        et = d.get('etcitem_type')
        n = d['name']
        if et == 'MATERIAL':
            return 'res'
        if et in ('ARROW', 'ELIXIR') or n.startswith(('Soulshot', 'Spiritshot', 'Blessed Spiritshot', 'Compressed Package', 'Greater Compressed')):
            return 'cons'
        if et == 'POTION' and not n.startswith(('Facelifting', 'Dye Potion', 'Hair Style')):
            return 'cons'
        return None
    if d.get('bodypart') in ('hair', 'hairall', 'hair2'):
        return None
    g = d.get('crystal_type', 'NONE')
    if g == 'NONE':
        return None  # No-grade gear: GM shop.
    return ('weap' if d['type'] == 'Weapon' else 'arm') + g

ARMOR_PAGES = [('Heavy armor', lambda d: slot_of(d) in ('chest', 'legs') and d.get('armor_type') == 'HEAVY'),
               ('Light armor', lambda d: slot_of(d) in ('chest', 'legs') and d.get('armor_type') == 'LIGHT'),
               ('Robes', lambda d: slot_of(d) in ('chest', 'legs') and d.get('armor_type') == 'MAGIC'),
               ('Helmets', lambda d: slot_of(d) == 'head'), ('Gloves', lambda d: slot_of(d) == 'gloves'),
               ('Boots', lambda d: slot_of(d) == 'feet'), ('Shields', lambda d: slot_of(d) == 'shield'),
               ('Jewelry', lambda d: slot_of(d) in ('neck', 'ear', 'finger'))]
WEAPON_PAGES = [('Swords', lambda d: kind_of(d) in ('SWORD1H', 'SWORD2H', 'DUAL')), ('Blunts', lambda d: kind_of(d) in ('BLUNT1H', 'BLUNT2H')),
                ('Daggers', lambda d: kind_of(d) == 'DAGGER'), ('Bows', lambda d: kind_of(d) == 'BOW'),
                ('Polearms', lambda d: kind_of(d) == 'POLE'), ('Fists', lambda d: kind_of(d) == 'FIST'),
                ('Magic weapons', lambda d: kind_of(d) == 'MAGIC')]
RES_PAGES = [('Basic materials', lambda d: price_of_d(d) < 10000), ('Advanced materials', lambda d: price_of_d(d) >= 10000)]
def price_of_d(d):
    return int(d.get('price') or 0)
CONS_PAGES = [('Soulshots', lambda d: d['name'].startswith('Soulshot') or 'of Soulshots' in d['name']),
              ('Spiritshots', lambda d: 'Spiritshot' in d['name']),
              ('Arrows', lambda d: d.get('etcitem_type') == 'ARROW'),
              ('Potions and elixirs', lambda d: d.get('etcitem_type') in ('POTION', 'ELIXIR'))]

CRAFTERS = [  # npc id, name, title, category, pages
    (50110, 'Grent', 'Resource Crafter', 'res', RES_PAGES),
    (50111, 'Lunna', 'Supply Crafter', 'cons', CONS_PAGES),
]
names_a = ['Tarvo', 'Brakk', 'Duldin', 'Hemmar', 'Olgrin']
names_w = ['Rugar', 'Fenwick', 'Molten', 'Kardo', 'Vexa']
for n, g in enumerate(['D', 'C', 'B', 'A', 'S']):
    CRAFTERS.append((50112 + n, names_a[n], g + '-grade Armorsmith', 'arm' + g, ARMOR_PAGES))
for n, g in enumerate(['D', 'C', 'B', 'A', 'S']):
    CRAFTERS.append((50117 + n, names_w[n], g + '-grade Weaponsmith', 'weap' + g, WEAPON_PAGES))

out_recipes = {}
crafters = []
for npc, nm, title, cat, pages in CRAFTERS:
    mine = [r for r in recipes if category(r) == cat]
    pg = []
    for ptitle, pred in pages:
        lst = sorted([r for r in mine if pred(items[r['prod']])], key=lambda r: (price(r['prod']), name(r['prod']), r['rate']))
        if not lst:
            continue
        pg.append(dict(title=ptitle, recipes=[r['id'] for r in lst]))
        for r in lst:
            d = items[r['prod']]
            out_recipes[str(r['id'])] = dict(prod=r['prod'], cnt=r['cnt'], name=d['name'], grade=d.get('crystal_type', 'NONE'),
                                             rate=r['rate'], recipeItem=r['recipeItem'], ing=r['ing'], fee=fee_of(r, cat),
                                             ingNames=[name(i) for i, _ in r['ing']])
    placed = sum(len(p['recipes']) for p in pg)
    crafters.append(dict(npc=npc, name=nm, title=title, category=cat, pages=pg))
    print('%-22s %3d recipes in %d pages' % (title, placed, len(pg)))

# ------------------------------------------------------------------ gear
gmshop = set()
for f in glob.glob(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'src', 'datapack', 'multisell', 'custom', '91*.xml')):
    for p in ET.parse(f).getroot().iter('production'):
        gmshop.add(int(p.get('id')))
crafted_by = {}
for k, r in out_recipes.items():
    crafted_by.setdefault(r['prod'], []).append(int(k))
gear = []
for i, d in items.items():
    if d['type'] not in ('Weapon', 'Armor'):
        continue
    s = slot_of(d)
    if s is None or d.get('bodypart') in ('hair', 'hairall', 'hair2'):
        continue
    if d.get('for_npc') == 'true':
        continue  # Core 07.11: pet / monster items ("Only for wolves", "Monster Only") - a player cannot wear them.
    g = d.get('crystal_type', 'NONE')
    if g not in GRADES or price(i) <= 0:
        continue
    gear.append(dict(id=i, name=d['name'], grade=g, slot=s, full=d.get('bodypart') in ('onepiece', 'fullarmor'),
                     kind=kind_of(d), atype=d.get('armor_type', '') if d['type'] == 'Armor' else '', price=price(i),
                     gm=i in gmshop, craft=crafted_by.get(i, []), sealed=d['name'].startswith('Sealed ')))
# Top gear: within (grade, slot, weapon kind / armor type) the 2 most expensive items, grade B and higher.
groups = {}
for g in gear:
    g['top'] = False
    if not g['craft'] or ' - ' in g['name'] or g['name'] in ('_', ''):
        continue  # Top = among craftable base items (no SA versions, no placeholders).
    groups.setdefault((g['grade'], g['slot'], g['kind'] or g['atype']), []).append(g)
for lst in groups.values():
    prices = sorted({x['price'] for x in lst}, reverse=True)[:2]
    for x in lst:
        x['top'] = GRADES.index(x['grade']) >= 3 and x['price'] in prices
print('gear: %d top B-S items' % sum(1 for x in gear if x['top']))
print('gear: %d items (%d in GM shop, %d craftable)' % (len(gear), sum(1 for x in gear if x['gm']), sum(1 for x in gear if x['craft'])))

# ------------------------------------------------------------------ travel graph (town gatekeepers)
spawns = {}
for f in glob.glob(dp + '/spawns/**/*.xml', recursive=True):
    for n in ET.parse(f).getroot().iter('npc'):
        if n.get('x') is None:
            continue
        spawns.setdefault(int(n.get('id')), []).append((int(n.get('x')), int(n.get('y')), int(n.get('z'))))
towns = []
for f in sorted(glob.glob(dp + '/teleporters/town/*.xml')):
    root = ET.parse(f).getroot()
    for npc in root.findall('npc'):
        nid = int(npc.get('id'))
        if nid not in spawns:
            continue
        edges = []
        for tp in npc.findall('teleport'):
            if tp.get('type') != 'NORMAL':
                continue
            for loc in tp.findall('location'):
                if loc.get('feeId'):
                    continue
                edges.append(dict(name=loc.get('name'), x=int(loc.get('x')), y=int(loc.get('y')), z=int(loc.get('z')), fee=int(loc.get('feeCount') or 0)))
        for (x, y, z) in spawns[nid]:
            towns.append(dict(gk=nid, name=os.path.basename(f), x=x, y=y, z=z, edges=edges))
# Edge target -> gatekeeper node within 2500 of the arrival point (town-to-town only).
for t in towns:
    for e in t['edges']:
        best = None
        for j, u in enumerate(towns):
            dd = ((u['x'] - e['x']) ** 2 + (u['y'] - e['y']) ** 2) ** 0.5
            if dd < 2500 and (best is None or dd < best[0]):
                best = (dd, j)
        e['to'] = best[1] if best else -1
print('travel: %d gatekeepers, %d town-to-town teleports' % (len(towns), sum(1 for t in towns for e in t['edges'] if e['to'] >= 0)))

# ------------------------------------------------------------------ supplies
SUPPLIES = [736, 1060, 1061, 1539, 1835, 1463, 1464, 1465, 1466, 1467, 2509, 2510, 2511, 2512, 2513, 2514,
            3947, 3948, 3949, 3950, 3951, 3952, 17, 1341, 1342, 1343, 1344, 1345,
            1785, 3031, 1458, 1459, 1460, 1461, 1462, 2130, 2131, 2132, 2133, 2134,  # ores, crystals, gemstones (craft materials)
            734, 735, 6035,  # R4-fix2: buff potions (run speed, attack speed, casting speed) - auto-used by the bots
            8594, 8595, 8596, 8597, 8598, 8599]  # R4-fix2: Scroll: Recovery No Grade..S - removes the death penalty
sellers = {i: set() for i in SUPPLIES}
buy_price = {}
for f in glob.glob(dp + '/buylists/*.xml'):
    bid = int(os.path.basename(f)[:-4])
    if not (3000000 <= bid < 3300000):
        continue
    npc = bid // 100
    if npc in (31756, 31757):
        continue  # "Mr. Cat" / "Miss Queen" test-server helpers, not real shops.
    for it in ET.parse(f).getroot().findall('item'):
        i = int(it.get('id'))
        if i in sellers:
            sellers[i].add(npc)
            p = int(it.get('price') or 0)
            buy_price[i] = p if p > 0 else price(i)
# R4-fix2b: the GM shop (NPC 50100) sells shots; Core 05.12 (user quiz 05.12: no discounts, one price for everybody): every grade of
# the shots and arrows, the pets' shots, the ore, the potions at the reference price (keep equal to SHOTS_ARROWS / ORE_POTIONS in
# gen_gmshop.py and to AiBrain.GM_CONSUMABLES); where no vanilla merchant sells them its price is the price.
GM_SHOP = 50100
GM_SHOTS = {i: price(i) for i in (1835, 1463, 1464, 1465, 1466, 1467, 2509, 2510, 2511, 2512, 2513, 2514, 3947, 3948, 3949, 3950, 3951, 3952,
                                   17, 1341, 1342, 1343, 1344, 1345, 1785, 3031, 1539, 2131) if i in sellers}
for i, p in GM_SHOTS.items():
    if not sellers[i]:
        buy_price[i] = p
    sellers[i].add(GM_SHOP)
# Core 14.11: the GM shop sells the grade crystals D / C / B at the reference price (every B recipe needs C or B crystals and no
# merchant sells them - kb/tools/gen_gmshop.py page "Crystals") and the soul crystals of every colour and stage (gen_sa.py).
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_sa
GM_CRYSTALS = {i: price(i) for i in (1458, 1459, 1460, 1461, 1462) if i in sellers}  # Core 05.12: A / S too (the summons of 79, Quiver of Arrow)
for i, p in GM_CRYSTALS.items():
    buy_price[i] = p
    sellers[i].add(GM_SHOP)
for iid, n, colour, stage, p in gen_sa.crystals({k: dict(name=v['name']) for k, v in items.items()}):
    SUPPLIES.append(iid)
    sellers[iid] = {GM_SHOP}
    buy_price[iid] = p
supplies = {str(i): dict(name=name(i), price=buy_price.get(i, price(i)), sellers=sorted(sellers[i])) for i in SUPPLIES}
for i in SUPPLIES:
    if not sellers[i]:
        print('WARNING: no vanilla merchant sells', i, name(i))

# ------------------------------------------------------------------ trade goods (what bots keep, store, trade or sell)
gear_by_id = {g['id']: g for g in gear}
products_of = {}   # ingredient id -> set of product ids
for r in out_recipes.values():
    for i, _ in r['ing']:
        products_of.setdefault(i, set()).add(r['prod'])
recipe_items = {r['recipeItem']: r['prod'] for r in out_recipes.values()}
CRYSTALS = {1458, 1459, 1460, 1461, 1462}
GEMS = {2130, 2131, 2132, 2133, 2134}
ORES = {1785, 3031}
zones = []
zpath = os.path.join(kb, 'hunting_zones.json')
if os.path.exists(zpath):
    zones = json.load(open(zpath, encoding='utf-8'))['zones']
mob_zones = {}
for z in zones:
    for m in z['mobs']:
        mob_zones.setdefault(m['id'], []).append((z['id'], m['count']))
sources = {}
spath = os.path.join(kb, 'item_sources.json')
if os.path.exists(spath):
    for it in json.load(open(spath, encoding='utf-8'))['items']:
        sources[it['id']] = it['sources']

def best_zones(i):
    score = {}
    for s in sources.get(i, []):
        if s['how'] not in ('drop', 'spoil') or not s.get('spawned'):
            continue
        for zid, cnt in mob_zones.get(s['npc'], []):
            score[zid] = score.get(zid, 0) + s['eff'] * cnt * (1.0 if s['how'] == 'drop' else 0.8)
    return [[z, round(v, 2)] for z, v in sorted(score.items(), key=lambda kv: -kv[1])[:6]]

goods = {}
ids = set(products_of) | set(recipe_items) | CRYSTALS | GEMS | ORES
for i in ids:
    if i not in items or items[i]['type'] != 'EtcItem':
        continue
    d = items[i]
    prods = products_of.get(i, set())
    if i in recipe_items:
        prod = recipe_items[i]
        g = gear_by_id.get(prod)
        cls, top = 'recipe', bool(g and g['top'])
        prods = {prod}
    elif i in CRYSTALS:
        cls, top = 'crystal', False
    elif i in GEMS:
        cls, top = 'gem', False
    elif i in ORES:
        cls, top = 'ore', False
    else:
        gear_prods = [gear_by_id.get(p) for p in prods]
        if prods and all(gear_prods) and len(prods) <= 4:
            cls = 'part'
            top = any(g['top'] for g in gear_prods)
        else:
            cls, top = 'material', False
    goods[str(i)] = dict(name=d['name'], cls=cls, value=price(i), top=top, products=sorted(prods) if cls in ('part', 'recipe') else [], zones=best_zones(i))
from collections import Counter
print('trade goods:', Counter((v['cls'], v['top']) for v in goods.values()))

def dump(fn, obj):
    with open(os.path.join(kb, fn), 'w', encoding='utf-8') as fh:
        json.dump(obj, fh, ensure_ascii=False, separators=(',', ':'))
    print('wrote', fn, os.path.getsize(os.path.join(kb, fn)), 'bytes')

dump('crafting.json', dict(crafters=crafters, recipes=out_recipes))
dump('gear.json', dict(items=gear))
dump('travel.json', dict(towns=towns))
dump('supplies.json', dict(items=supplies))
dump('trade.json', dict(items=goods))
