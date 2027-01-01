"""Core 14.11 (user 14.11: "resources from spoil, from quests - molds at the farm, and the stakato quest on high levels gives a lot
of what is needed"): the repeatable quests that pay in crafting resources, with their exchange options, read from the quest
scripts of the datapack (no ids by memory):
  631 Delicious Top Choice Meat (Beast Farm, Tunatun): 120 Top Quality Meat -> one of six rewards (molds, Asofe, Thons, Enria);
  627 Heart in Search of Power (Mysterious Necromancer): 300 Beads of Obedience -> one of Asofe / Thons / Enria / Mold Hardener / adena;
  640 The Zero Hour (Kahman, stakatos): Fangs of Stakato -> any number of exchanges (Enria, Asofe, Thons, Varnish of Purity,
      Synthetic Cokes, Compound Braid, Durable Metal Plate, Mithril Alloy, Oriharukon);
  647 Influx of Machines (Gutenhagen): 500 Destroyed Golem Shards -> a random B-grade weapon recipe (60%).
Core 16.11d (user 16.11: "let them do the quests for the A recipes of weapons and armor and for the S recipes"):
  358 Illegitimate Child of a Goddess (Oltlin, Aden): 108 Snake Scales -> a random A jewelry / shield recipe (the reward comes on talk);
  617 Gather the Flames (Vulcan, Forge of Gods): 1000 Torches -> a random S weapon recipe (60%);
  619 Relics of the Old Empire (Ghost of Adventurer, Imperial Tomb): 1000 Broken Relic Parts -> a random S weapon recipe (60%);
  623 The Finest Food (Jeremy, Goddard): 100 + 100 + 100 ingredients -> a Sealed Tateossian (S jewelry) recipe 33 %, else adena.
  Not taken: 620 (Four Sepulchers), 642 (150 tissues + an egg of 1 %, level 75+, once). S armor recipes come from no quest of this
  datapack - only drop / spoil.
ADR-1010 (owner 31.12: "let them take the quests for the recipes they need ... armor, weapons and jewelry too"):
  374 Whisper of Dreams, Part 1 (Manakia, Giran): 65 + 65 trophies -> A robe pieces to choose; 1 % of the kills - the stone that opens 375;
  375 Whisper of Dreams, Part 2: 100 + 100 trophies -> a random A robe recipe (Dark Crystal, Nightmare, Majestic);
  376 / 377 Exploration of the Giants' Cave (Sobling, Aden): the parchments / books of the monsters are opened, five chapters of one work ->
      one of its two A armor recipes (Tallum, Dark Crystal / Nightmare, Majestic); the chapters are trade goods. 377 asks for the dictionary of 376;
  621 / 622 Egg / Specialty Liquor Delivery (Jeremy, Goddard): seven walks -> a Sealed Tateossian (S jewelry) recipe 20 %, else adena.
  Not taken: 372 Legacy of Insolence (its monsters stand on the floors of the Tower of Insolence no bot reaches - like quest 371 of
  kb_quest_plan.py), 663 Seductive Whispers (a card game: 4 % of the games of 50 beads come to a recipe).
"hunt" = where the bots hunt when the plan's journal has no hunt step; "zone" = the hunting zone of a pack; "shared" = the script gives the item to
a random member of the party who has the quest.
The bots (AiQuest) value these quests by the wished rewards (their resale at the market's price, Core 16.11d) and pick the option they need.
Usage: python kb_craft_quests.py <datapack_dir> <kb_dir>   -> <kb_dir>/craft_quests.json"""
import json, os, random, re, sys, time


def src(dp, name):
    with open(os.path.join(dp, 'scripts', 'quests', name, name + '.java'), encoding='utf-8') as f:
        return f.read()


def const(s, name):
    m = re.search(r'private static final int %s = (\d+);' % name, s)
    if not m:
        raise SystemExit('constant %s not found' % name)
    return int(m.group(1))


def int_rows(block):
    return [[int(x) for x in re.findall(r'\d+', row)] for row in re.findall(r'\{([\d,\s]+)\}', block)]


def array(s, name):
    m = re.search(r'%s =\s*\{(.*?)\n\t\};' % name, s, re.S)
    if not m:
        raise SystemExit('array %s not found' % name)
    return int_rows(m.group(1))


def q631(dp):
    s = src(dp, 'Q00631_DeliciousTopChoiceMeat')
    meat = const(s, 'TOP_QUALITY_MEAT')
    need = int(re.search(r'getQuestItemsCount\(player, TOP_QUALITY_MEAT\) >= (\d+)', s).group(1))
    options = [dict(event=str(i), item=r[0], count=r[1], cost=need) for i, r in enumerate(array(s, 'REWARDS'))]
    return dict(id=631, collect=meat, need=need, mode='choice', options=options, npc=const(s, 'TUNATUN'))


def q627(dp):
    s = src(dp, 'Q00627_HeartInSearchOfPower')
    bead = const(s, 'BEAD_OF_OBEDIENCE')
    need = int(re.search(r'getQuestItemsCount\(player, BEAD_OF_OBEDIENCE\) == (\d+)', s).group(1))
    options = []
    for ev, item, count, adena in re.findall(r'REWARDS\.put\("(\w+)", new int\[\]\s*\{\s*(\d+),\s*(\d+),\s*(\d+)\s*\}\);', s):
        options.append(dict(event=ev, item=int(item), count=int(count), adena=int(adena), cost=need))
    return dict(id=627, collect=bead, need=need, mode='choice', options=options, npc=const(s, 'NECROMANCER'))


def q640(dp):
    s = src(dp, 'Q00640_TheZeroHour')
    fang = const(s, 'FANG_OF_STAKATO')
    options = [dict(event=str(i), cost=r[0], item=r[1], count=r[2]) for i, r in enumerate(array(s, 'REWARDS'))]
    return dict(id=640, collect=fang, need=min(o['cost'] for o in options), mode='exchange', options=options, npc=const(s, 'KAHMAN'))


def q647(dp):
    s = src(dp, 'Q00647_InfluxOfMachines')
    shard = const(s, 'DESTROYED_GOLEM_SHARD')
    lo, hi = (int(x) for x in re.search(r'giveItems\(player, getRandom\((\d+), (\d+)\), 1\)', s).groups())
    ev = re.search(r'event\.equals\("(32069-06\.htm)"\)', s).group(1)
    need = int(re.search(r'getQuestItemsCount\(partyMember, DESTROYED_GOLEM_SHARD\) < (\d+)', s).group(1))
    options = [dict(event=ev, item=i, count=1, cost=need, chance=round(1.0 / (hi - lo + 1), 4)) for i in range(lo, hi + 1)]
    return dict(id=647, collect=shard, need=need, mode='random', options=options, npc=const(s, 'GUTENHAGEN'))


def const_any(s, name):
    """A constant, final or not (Q619: `private static int RELICS = 7254;`)."""
    m = re.search(r'private static (?:final )?int %s = (\d+);' % name, s)
    if not m:
        raise SystemExit('constant %s not found' % name)
    return int(m.group(1))


def flat_array(s, name):
    m = re.search(r'%s =\s*\{(.*?)\};' % name, s, re.S)
    if not m:
        raise SystemExit('array %s not found' % name)
    return [int(x) for x in re.findall(r'\b\d+\b', m.group(1))]


def random_options(event, ids, need):
    return [dict(event=event, item=i, count=1, cost=need, chance=round(1.0 / len(ids), 4)) for i in ids]


def q358(dp):
    s = src(dp, 'Q00358_IllegitimateChildOfTheGoddess')
    scale = const(s, 'SCALE')
    need = int(re.search(r'getQuestItemsCount\(player, SCALE\) < (\d+)', s).group(1))
    npc = int(re.search(r'addStartNpc\((\d+)\)', s).group(1))
    # The reward is given on talk (no link): event ''.
    return dict(id=358, collect=scale, need=need, mode='random', options=random_options('', flat_array(s, 'REWARD'), need), npc=npc)


def q617(dp):
    s = src(dp, 'Q00617_GatherTheFlames')
    torch = const(s, 'TORCH')
    m = re.search(r'event\.equals\("(31539-05\.htm)"\)\)\s*\{\s*if \(getQuestItemsCount\(player, TORCH\) >= (\d+)\)', s)
    ev, need = m.group(1), int(m.group(2))
    return dict(id=617, collect=torch, need=need, mode='random', options=random_options(ev, flat_array(s, 'REWARD'), need), npc=const(s, 'VULCAN'))


def q619(dp):
    s = src(dp, 'Q00619_RelicsOfTheOldEmpire')
    relics = const_any(s, 'RELICS')
    m = re.search(r'case "(31538-09\.htm)":\s*\{\s*if \(getQuestItemsCount\(player, RELICS\) >= (\d+)\)', s)
    ev, need = m.group(1), int(m.group(2))
    return dict(id=619, collect=relics, need=need, mode='random', options=random_options(ev, flat_array(s, 'RECIPES'), need), npc=const_any(s, 'GHOST_OF_ADVENTURER'))


def q623(dp):
    s = src(dp, 'Q00623_TheFinestFood')
    leaf = const(s, 'LEAF_OF_FLAVA')
    ev = re.search(r'event\.equals\("(31521-05\.htm)"\)', s).group(1)
    need = int(re.search(r'getQuestItemsCount\(player, LEAF_OF_FLAVA\) >= (\d+)', s).group(1))
    body = s[s.index('final int luck = getRandom(100);'):]
    body = body[:body.index('st.exitQuest')]
    options, low = [], 0
    for cond, block in re.findall(r'(?:if|else if) \(luck < (\d+)\)\s*\{(.*?)\}', body, re.S):
        item = re.search(r'giveItems\(player, (\d+), 1\)', block)
        adena = int(re.search(r'giveAdena\(player, (\d+)', block).group(1))
        options.append(dict(event=ev, item=int(item.group(1)) if item else 0, count=1 if item else 0, adena=adena, cost=need, chance=round((int(cond) - low) / 100.0, 4)))
        low = int(cond)
    rest = re.search(r'else\s*\{\s*giveAdena\(player, (\d+)', body[body.rindex('else'):])
    options.append(dict(event=ev, item=0, count=0, adena=int(rest.group(1)), cost=need, chance=round((100 - low) / 100.0, 4)))
    return dict(id=623, collect=leaf, need=need, mode='random', options=options, npc=const(s, 'JEREMY'))


KILL_MIN = 0.45  # Minutes per kill (kb_quest_plan.py).


def ints(s, name):
    """The rows of a private static final int[][] (comments inside are skipped)."""
    m = re.search(r'%s =\s*\{(.*?)\n\t\};' % name, s, re.S)
    if not m:
        raise SystemExit('array %s not found' % name)
    return int_rows(re.sub(r'//[^\n]*', '', m.group(1)))


def kill_ids(s):
    out = []
    for block in re.findall(r'addKillId\(([^;]*)\);', s):
        for x in re.split(r'[,\s]+', block.strip()):
            out.append(int(x) if x.isdigit() else const(s, x))
    return sorted(out)


def scroll(dp, skill_id):
    """What an opened scroll gives: item -> percent (RestorationRandom of its skill)."""
    folder = os.path.join(dp, 'stats', 'skills')
    for name in sorted(os.listdir(folder)):
        with open(os.path.join(folder, name), encoding='utf-8') as f:
            s = f.read()
        m = re.search(r'<skill id="%d" (.*?)</skill>' % skill_id, s, re.S)
        if m:
            return {int(i): float(c) for c, i in re.findall(r'<item chance="([\d.]+)">\s*<item id="(\d+)"', m.group(1))}
    raise SystemExit('skill %d not found' % skill_id)


def first_set(sets, chances):
    """The mean number of scrolls opened until any of the sets is full (a fixed seed: the same file on every build)."""
    rnd, runs, total = random.Random(376), 4000, 0
    ids = [i for x in sets for i in x]
    weights = [chances[i] / 100.0 for i in ids]
    rest = 1 - sum(weights)
    of = {i: n for n, x in enumerate(sets) for i in x}
    for _ in range(runs):
        got, left, n = set(), [len(x) for x in sets], 0
        while min(left) > 0:
            n += 1
            i = rnd.choices(ids + [0], weights + [rest])[0]
            if i and i not in got:
                got.add(i)
                left[of[i]] -= 1
        total += n
    return round(total / runs)


def books(dp, qid, name, scroll_item, skill, event, key, takes, drop):
    s = src(dp, name)
    sets, recipes, chances = ints(s, 'BOOKS'), ints(s, 'RECIPES'), scroll(dp, skill)
    need = first_set(sets, chances)
    npc = int(re.search(r'(?:SOBLING = |addStartNpc\()(\d+)', s).group(1))
    options = [dict(event='', item=r, count=1, cost=need, chance=round(1.0 / len(sets) / len(rs), 4)) for rs in recipes for r in rs]
    return dict(id=qid, collect=scroll_item, need=need, mode='books', options=options, npc=npc, keys=key, takes=takes,
                sets=[dict(items=b, recipes=r) for b, r in zip(sets, recipes)],
                hunt=dict(items=[[scroll_item, need]], mobs=kill_ids(s)), minutes=round(need / drop * KILL_MIN, 1))


def q376(dp):
    return books(dp, 376, 'Q00376_ExplorationOfTheGiantsCavePart1', 5944, 2172, '31147-04.htm', [5890], 0, 0.2)


def q377(dp):
    s = src(dp, 'Q00377_ExplorationOfTheGiantsCavePart2')
    return books(dp, 377, 'Q00377_ExplorationOfTheGiantsCavePart2', const(s, 'ANCIENT_BOOK'), 2173, '31147-04.htm', [], const(s, 'DICTIONARY_INTERMEDIATE'), 0.8)


def q374(dp):
    s = src(dp, 'Q00374_WhisperOfDreamsPart1')
    tooth, light = const(s, 'CAVE_BEAST_TOOTH'), const(s, 'DEATH_WAVE_LIGHT')
    need = int(re.search(r'getQuestItemsCount\(player, CAVE_BEAST_TOOTH\) >= (\d+)', s).group(1))
    options = [dict(event='30515-06-%d.htm' % i, item=r[0], count=r[1], adena=r[2], cost=need) for i, r in enumerate(ints(s, 'REWARDS'))]
    # A drop is 1-65 trophies at 50 %: about eight kills of each monster.
    return dict(id=374, collect=tooth, need=need, mode='choice', options=options, npc=const(s, 'MANAKIA'), keys=[const(s, 'SEALED_MYSTERIOUS_STONE')], solo=True,
                hunt=dict(items=[[tooth, need], [light, need]], mobs=kill_ids(s), of={str(tooth): [const(s, 'CAVE_BEAST')], str(light): [const(s, 'DEATH_WAVE')]}), minutes=round(16 * KILL_MIN, 1))


def q375(dp):
    s = src(dp, 'Q00375_WhisperOfDreamsPart2')
    horn, skull = const(s, 'KARIK_HORN'), const(s, 'CAVE_HOWLER_SKULL')
    need = int(re.search(r'getQuestItemsCount\(player, KARIK_HORN\) >= (\d+)', s).group(1))
    return dict(id=375, collect=horn, need=need, mode='random', options=random_options('', flat_array(s, 'REWARDS'), need), npc=const(s, 'MANAKIA'), takes=const(s, 'MYSTERIOUS_STONE'),
                hunt=dict(items=[[horn, need], [skull, need]], mobs=kill_ids(s), of={str(horn): [const(s, 'KARIK')], str(skull): [const(s, 'CAVE_HOWLER')]}), minutes=round(need * 2.1 * KILL_MIN, 1))


def walks(dp, qid, name):
    """621 / 622: the reward of the last talk - a recipe 1 of 5, else adena; nothing is collected."""
    s = src(dp, name)
    one = int(re.search(r'getRandom\((\d+)\) < 1', s).group(1))
    adena = int(re.search(r'(?:giveAdena\(player|rewardItems\(player, ADENA), (\d+)', s).group(1))
    recipes = flat_array(s, 'RECIPES')
    npc = const(s, 'JEREMY')
    options = [dict(event='', item=i, count=1, cost=0, chance=round(1.0 / one / len(recipes), 4)) for i in recipes]
    options.append(dict(event='', item=0, count=0, adena=adena, cost=0, chance=round(1 - (1.0 / one), 4)))
    return dict(id=qid, collect=0, need=0, mode='random', options=options, npc=npc, solo=True)


def places(kb, quests, dp):
    """The spots of the hunts the journal has no step for, the pack's hunting zone, who gets the item in a party."""
    with open(os.path.join(kb, 'npcs.json'), encoding='utf-8') as f:
        npcs = {n['id']: n for n in json.load(f)['npcs']}
    with open(os.path.join(kb, 'hunting_zones.json'), encoding='utf-8') as f:
        zones = json.load(f)['zones']
    with open(os.path.join(kb, 'quest_plan.json'), encoding='utf-8') as f:
        plans = {p['id']: p for p in json.load(f)['quests']}
    for q in quests:
        s = src(dp, plans[q['id']]['script'])
        q['shared'] = 'getRandomPartyMember' in s
        hunt = q.get('hunt')
        if hunt:
            spots = {}
            for m in hunt['mobs']:
                for p in npcs[m].get('spawns', []):
                    k = (p['x'] // 1200, p['y'] // 1200, p['z'] // 400)
                    at = spots.setdefault(k, [p['x'], p['y'], p['z'], 0])
                    at[3] += p.get('count') or 1
            hunt['spots'] = sorted(spots.values(), key=lambda a: (-a[3], a[0], a[1]))[:8]
            hunt['levels'] = [min(npcs[m]['level'] for m in hunt['mobs']), max(npcs[m]['level'] for m in hunt['mobs'])]
            if not hunt['spots']:
                raise SystemExit('quest %d: its monsters have no spawns' % q['id'])
        mobs = set(hunt['mobs']) if hunt else {m for st in plans[q['id']]['steps'] for it in st.get('items', []) for m in it.get('mobs', [])}
        if q['shared'] and not q.get('solo') and mobs:
            best = max(zones, key=lambda z: (sum(m.get('count', 1) for m in z['mobs'] if m['id'] in mobs), -z['id']))
            n = sum(m.get('count', 1) for m in best['mobs'] if m['id'] in mobs)
            if n > 0:
                q['zone'] = best['id']


def main():
    dp, kb = sys.argv[1], sys.argv[2]
    quests = [q631(dp), q627(dp), q640(dp), q647(dp), q358(dp), q617(dp), q619(dp), q623(dp),
              q374(dp), q375(dp), q376(dp), q377(dp), walks(dp, 621, 'Q00621_EggDelivery'), walks(dp, 622, 'Q00622_SpecialtyLiquorDelivery')]
    places(kb, quests, dp)
    out = {'_meta': {'generator': 'kb/tools/kb_craft_quests.py', 'built': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
                     'note': 'repeatable quests paying in crafting resources: collect = quest item, need = items for one reward; '
                             'mode choice = one option per turn-in (event = the dialog link), exchange = any number of options while '
                             'the items last, random = one random option (chance), books = the scrolls (collect) are opened, a full set of '
                             'chapters buys one of its recipes (need = scrolls opened till the first full set, on average)'},
           'quests': quests}
    with open(os.path.join(kb, 'craft_quests.json'), 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    print('craft_quests.json: ' + ', '.join('%d (%s, %d options)' % (q['id'], q['mode'], len(q['options'])) for q in quests))


if __name__ == '__main__':
    main()
