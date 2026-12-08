"""Generates the GM shop (NPC 50100) for L2_Bot_Build: multisells + merchant html, NG/D/C gear only.
Source: the server datapack (kb/source/datapack.zip unpacked). Only items that a vanilla NPC shop sells
(buylists 30xxxxx-32xxxxx) or a recipe produces; no SA, no hair accessories, no fishing rods.
Price = the item's reference price (PRICE_FACTOR; was half of it - user 30.10; Core 05.12, user quiz 05.12: "remove every discount of
the GM shop"); the bots pay the same - AiData.Gear.gmPrice. Core 05.12 (user quiz 05.12, round 3: "one price for everybody"): two pages
of consumables at the reference price for bots and players alike - "Shots/Arrows" (soulshots, spiritshots, blessed spiritshots, arrows,
the pets' shots) and "Ore/Potions" (Soul / Spirit Ore, Cursed Bone, Energy Stone, Einhasad's Holy Water, Phoenix Blood, Summoning
Crystal, Greater Healing / CP Potion, the Mana Potion at the user's 3 000, Gemstone C) - the same list as AiBrain.GM_CONSUMABLES (were:
plain spiritshots No grade - C; soulshots / blessed spiritshots free for the bots and not sold to players - Core 15.11).
Core 14.11 (user 14.11): a page of soul crystals for special abilities - every colour, stage 0 - 12 and grade 13 (gen_sa.crystals,
the same prices are in kb/special_abilities.json; the bots buy there and insert the SA at a blacksmith themselves), and a page of the
grade crystals D - S at the reference price (every B recipe needs C or B crystals, no merchant sells them; the summons of 79 and
Quiver of Arrow burn A / S - Core 05.12; the same prices are in kb/supplies.json - gen_economy.py GM_CRYSTALS).
Core 03.12 (user 03.12: "Bladedancers, Gladiators and Duelists run with two-handed and one-handed swords"): a page of dual swords D / C
(made by the blacksmith's multisell from two swords - no shop sells them, no recipe makes them; the ones a vanilla multisell produces,
no Shadow / Monster Only), at half the reference price like the rest; after a new run kb/gear.json gets gm = true for them
(kb/tools/gen_economy.py reads src/datapack/multisell/custom/91*.xml).
Usage: python gen_gmshop.py <datapack_dir> <out_dir (src/datapack)>"""
import glob, os, sys, xml.etree.ElementTree as ET
from xml.sax.saxutils import escape
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_sa  # Core 14.11: soul crystals page

NPC_ID = 50100
PRICE_FACTOR = 1.0
# Core 05.12: the consumables (keep equal to AiBrain.GM_CONSUMABLES and to GM_SHOTS / GM_CRYSTALS in gen_economy.py), at the reference
# price; the Mana Potion at the user's 3 000 (AiBrain.MANA_PRICE).
SHOTS_ARROWS = [1835, 1463, 1464, 1465, 1466, 1467, 2509, 2510, 2511, 2512, 2513, 2514, 3947, 3948, 3949, 3950, 3951, 3952,
                17, 1341, 1342, 1343, 1344, 1345, 6645, 6646, 6647]
ORE_POTIONS = [1785, 3031, 2508, 5589, 8874, 8873, 8615, 1539, 5592, 728, 2131]
GM_CRYSTALS = [1458, 1459, 1460, 1461, 1462]
FIXED_PRICE = {728: 3000}
SHOTS_MS = 9100401
ORE_MS = 9100404
dp, out = sys.argv[1], sys.argv[2]
items = {}
for f in glob.glob(dp + '/stats/items/*.xml'):
    for it in ET.parse(f).getroot().findall('item'):
        d = {s.get('name'): s.get('val') for s in it.findall('set')}
        items[int(it.get('id'))] = dict(type=it.get('type'), name=it.get('name'), **d)
sold = set()
for f in glob.glob(dp + '/buylists/*.xml'):
    bid = int(os.path.basename(f)[:-4])
    if 3000000 <= bid < 3300000:
        sold |= {int(i.get('id')) for i in ET.parse(f).getroot().findall('item')}
crafted = {int(p.get('id')) for p in ET.parse(dp + '/Recipes.xml').getroot().iter('production')}
# Core 03.12: what the vanilla multisells produce (the blacksmith's duals, multisell 1001 and others) - the duals' source.
smithed = set()
for f in glob.glob(dp + '/multisell/*.xml'):
    smithed |= {int(p.get('id')) for p in ET.parse(f).getroot().iter('production')}

JEWEL = ('neck', 'rear;lear', 'rfinger;lfinger')
def group(d):
    b, t = d.get('bodypart'), d['type']
    if t == 'Weapon':
        wt = d.get('weapon_type')
        two = b == 'lrhand'
        return {('SWORD', False): 'Swords 1H', ('SWORD', True): 'Swords 2H', ('BLUNT', False): 'Blunts 1H', ('BLUNT', True): 'Blunts 2H',
                ('DAGGER', False): 'Daggers', ('BOW', True): 'Bows', ('POLE', True): 'Polearms', ('DUALFIST', True): 'Fists',
                ('ETC', False): 'Magic books', ('DUAL', True): 'Duals'}.get((wt, two))
    if b in JEWEL: return 'Jewels'
    if b == 'lhand': return 'Shields'
    at = d.get('armor_type')
    if b in ('chest', 'legs', 'onepiece', 'fullarmor'):
        return {'HEAVY': 'Heavy armor', 'LIGHT': 'Light armor', 'MAGIC': 'Robes'}.get(at)
    if b in ('head', 'gloves', 'feet'): return 'Helmets, gloves, boots'
    return None

# The multisell id is 9100000 + page * 100 + the place in ORDER (a new group goes to the end - the ids of the others stay); the
# buttons go in DISPLAY order (Core 03.12: the duals next to the swords).
ORDER = ['Swords 1H', 'Swords 2H', 'Blunts 1H', 'Blunts 2H', 'Daggers', 'Bows', 'Polearms', 'Fists', 'Magic books',
         'Heavy armor', 'Light armor', 'Robes', 'Helmets, gloves, boots', 'Shields', 'Jewels', 'Duals']
DISPLAY = ['Swords 1H', 'Swords 2H', 'Duals', 'Blunts 1H', 'Blunts 2H', 'Daggers', 'Bows', 'Polearms', 'Fists', 'Magic books',
           'Heavy armor', 'Light armor', 'Robes', 'Helmets, gloves, boots', 'Shields', 'Jewels']
GRADES = [('NONE', 'No grade'), ('D', 'D grade'), ('C', 'C grade')]
shop = {}
for i, d in items.items():
    if d['type'] not in ('Weapon', 'Armor'): continue
    g = d.get('crystal_type', 'NONE')
    if g not in ('NONE', 'D', 'C'): continue
    if d.get('is_tradable') == 'false' or d.get('is_sellable') == 'false' or d.get('is_questitem') == 'true': continue
    if d.get('for_npc') == 'true': continue  # Core 07.11: pet weapons / armor (Canines, Wolf's / Hatchling's armor) are not for players.
    dual = d.get('weapon_type') == 'DUAL'
    if ('*' in d['name'] and not dual) or ' - ' in d['name']: continue
    if dual and (d['name'].startswith('Shadow Item') or 'Monster Only' in d['name'] or i not in smithed): continue
    if i not in sold and i not in crafted and not dual: continue
    price = int(int(d.get('price') or 0) * PRICE_FACTOR)
    grp = group(d)
    if price <= 0 or grp is None: continue
    shop.setdefault((g, grp), []).append((price, i, d['name']))

ms_dir = os.path.join(out, 'multisell', 'custom'); os.makedirs(ms_dir, exist_ok=True)
html_dir = os.path.join(out, 'html', 'merchant'); os.makedirs(html_dir, exist_ok=True)
total = 0
pages = {}
for gi, (g, gname) in enumerate(GRADES):
    buttons = []
    for n, grp in enumerate(ORDER):
        lst = sorted(shop.get((g, grp), []))
        if not lst: continue
        ms_id = 9100000 + (gi + 1) * 100 + n + 1
        x = ['<?xml version="1.0" encoding="utf-8"?>',
             '<!-- L2_Bot_Build GM shop: %s - %s (generated by kb/tools/gen_gmshop.py, do not edit by hand) -->' % (gname, grp),
             '<list xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:noNamespaceSchemaLocation="../../xsd/multisell.xsd">',
             '\t<npcs>', '\t\t<npc>%d</npc>' % NPC_ID, '\t</npcs>']
        for price, iid, name in lst:
            x += ['\t<item>', '\t\t<ingredient id="57" count="%d" />' % price, '\t\t<production id="%d" count="1" /> <!-- %s -->' % (iid, escape(name)), '\t</item>']
        x.append('</list>')
        open(os.path.join(ms_dir, '%d.xml' % ms_id), 'w', encoding='utf-8', newline='\r\n').write('\n'.join(x) + '\n')
        total += len(lst)
        buttons.append((grp, ms_id, len(lst)))
    buttons.sort(key=lambda b: DISPLAY.index(b[0]))
    pages[gi + 1] = (gname, buttons)

# Core 05.12: the consumables, two multisells at the reference price
def ref_price(iid):
    return FIXED_PRICE.get(iid, int(items[iid].get('price') or 0))
for ms_id, title, ids in ((SHOTS_MS, 'shots and arrows', SHOTS_ARROWS), (ORE_MS, 'ore, reagents and potions', ORE_POTIONS)):
    x = ['<?xml version="1.0" encoding="utf-8"?>',
         '<!-- L2_Bot_Build GM shop: %s at the reference price, for bots and players (generated by kb/tools/gen_gmshop.py, do not edit by hand) -->' % title,
         '<list xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:noNamespaceSchemaLocation="../../xsd/multisell.xsd">',
         '\t<npcs>', '\t\t<npc>%d</npc>' % NPC_ID, '\t</npcs>']
    for iid in ids:
        assert ref_price(iid) > 0, 'no reference price for %d' % iid
        x += ['\t<item>', '\t\t<ingredient id="57" count="%d" />' % ref_price(iid), '\t\t<production id="%d" count="1" /> <!-- %s -->' % (iid, escape(items[iid]['name'])), '\t</item>']
    x.append('</list>')
    open(os.path.join(ms_dir, '%d.xml' % ms_id), 'w', encoding='utf-8', newline='\r\n').write('\n'.join(x) + '\n')
    total += len(ids)

# Core 14.11: soul crystals (one multisell, colour by colour, stage up)
crys = gen_sa.crystals(items)
x = ['<?xml version="1.0" encoding="utf-8"?>',
     '<!-- L2_Bot_Build GM shop: soul crystals for special abilities (generated by kb/tools/gen_gmshop.py + gen_sa.py, do not edit by hand) -->',
     '<list xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:noNamespaceSchemaLocation="../../xsd/multisell.xsd">',
     '\t<npcs>', '\t\t<npc>%d</npc>' % NPC_ID, '\t</npcs>']
for iid, name, colour, stage, price in crys:
    x += ['\t<item>', '\t\t<ingredient id="57" count="%d" />' % price, '\t\t<production id="%d" count="1" /> <!-- %s -->' % (iid, escape(name)), '\t</item>']
x.append('</list>')
open(os.path.join(ms_dir, '%d.xml' % gen_sa.GM_SHOP_CRYSTALS), 'w', encoding='utf-8', newline='\r\n').write('\n'.join(x) + '\n')
total += len(crys)

# Core 14.11: grade crystals D / C / B at the reference price (keep equal to GM_CRYSTALS in gen_economy.py); Core 05.12: A / S too
GRADE_CRYSTALS_MS = 9100403
x = ['<?xml version="1.0" encoding="utf-8"?>',
     '<!-- L2_Bot_Build GM shop: grade crystals D - S for crafting and the summons (generated by kb/tools/gen_gmshop.py, do not edit by hand) -->',
     '<list xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:noNamespaceSchemaLocation="../../xsd/multisell.xsd">',
     '\t<npcs>', '\t\t<npc>%d</npc>' % NPC_ID, '\t</npcs>']
for iid in GM_CRYSTALS:
    x += ['\t<item>', '\t\t<ingredient id="57" count="%d" />' % int(items[iid].get('price') or 0), '\t\t<production id="%d" count="1" /> <!-- %s -->' % (iid, escape(items[iid]['name'])), '\t</item>']
x.append('</list>')
open(os.path.join(ms_dir, '%d.xml' % GRADE_CRYSTALS_MS), 'w', encoding='utf-8', newline='\r\n').write('\n'.join(x) + '\n')
total += len(GM_CRYSTALS)

# 30.11 (user: screenshots - grey bars, the labels run out of the buttons): the client draws a button's texture in its own size and
# never stretches it, and fills every table that has a bgcolor with a light grey. The drawn sizes are measured in
# client\\systextures\\L2UI_CH3.utx: smallbutton1 49 x 23, smallbutton2 66 x 21, bigbutton 96 x 23, bigbutton3 136 x 23. So: no bgcolor,
# a 1 px line under the title, two columns of 96 px buttons (labels of at most 15 letters), other buttons by the length of the label.
def face(label):
    n = len(label.strip())
    if n <= 3:
        return 'width=49 height=23 back="L2UI_ch3.smallbutton1_over" fore="L2UI_ch3.smallbutton1"'
    if n <= 10:
        return 'width=66 height=21 back="L2UI_ch3.smallbutton2_over" fore="L2UI_ch3.smallbutton2"'
    if n <= 15:
        return 'width=96 height=23 back="L2UI_ch3.bigbutton_over" fore="L2UI_ch3.bigbutton"'
    return 'width=136 height=23 back="L2UI_ch3.bigbutton3_over" fore="L2UI_ch3.bigbutton3"'
GRID = 'width=96 height=23 back="L2UI_ch3.bigbutton_over" fore="L2UI_ch3.bigbutton"'
SHORT = {'Helmets, gloves, boots': 'Head/Hands/Feet'}
def page(title, buttons, back):
    h = ['<html><title>GM Shop</title><body><center>',
         '<table width=270><tr><td align=center height=24><font color=LEVEL>GM Shop</font> &nbsp;<font color=FFFFFF>%s</font></td></tr></table>' % title,
         '<img src="L2UI.SquareGray" width=270 height=1>',
         '<font color=808080>Gear up to C grade and consumables at the reference price</font><br>']
    for label, action in buttons:
        assert len(label) <= 15, 'the label "%s" does not fit the 96 px button' % label
    pairs = len(buttons) - len(buttons) % 2
    if pairs > 0:
        h.append('<table width=270>')
        for i in range(0, pairs, 2):
            row = '<tr>'
            for label, action in buttons[i:i + 2]:
                row += '<td width=135 align=center><button value="%s" action="%s" %s></td>' % (label, action, GRID)
            h.append(row + '</tr>')
        h.append('</table>')
    if pairs < len(buttons):
        # Core 06.12b: an odd last button gets a one-cell table of its own - no empty cell (CLAUDE.md 4b.1: an empty / &nbsp; cell crashes the client).
        label, action = buttons[-1]
        h.append('<table width=270><tr><td width=270 align=center><button value="%s" action="%s" %s></td></tr></table>' % (label, action, GRID))
    h.append('<br>')
    h.append('<button value="Back" action="bypass -h npc_%%objectId%%_Chat 0" %s>' % face('Back') if back else '<font color=808080>Shots and arrows of every grade, ore, Cursed Bone, Energy Stone, potions, soul crystals, crystals D - S. One price for everybody.</font>')
    h.append('</center></body></html>')
    return '\r\n'.join(h)
main = [(v[0], 'bypass -h npc_%%objectId%%_Chat %d' % k) for k, v in pages.items()]
main.append(('Shots/Arrows', 'bypass -h npc_%%objectId%%_multisell %d' % SHOTS_MS))
main.append(('Ore/Potions', 'bypass -h npc_%%objectId%%_multisell %d' % ORE_MS))
main.append(('Soul Crystals', 'bypass -h npc_%%objectId%%_multisell %d' % gen_sa.GM_SHOP_CRYSTALS))
main.append(('Crystals D-S', 'bypass -h npc_%%objectId%%_multisell %d' % GRADE_CRYSTALS_MS))
open(os.path.join(html_dir, '%d.htm' % NPC_ID), 'w', encoding='utf-8', newline='').write(page('Weapons, armor, jewels', main, False))
for k, (gname, buttons) in pages.items():
    b = [(SHORT.get(grp, grp), 'bypass -h npc_%%objectId%%_multisell %d' % ms) for grp, ms, cnt in buttons]
    open(os.path.join(html_dir, '%d-%d.htm' % (NPC_ID, k)), 'w', encoding='utf-8', newline='').write(page(gname, b, True))
print('GM shop: %d items in %d multisells' % (total, sum(len(v[1]) for v in pages.values()) + 4))
