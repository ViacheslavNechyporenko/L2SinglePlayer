"""ADR-0109: kb/fat_zones.json - the hunting zones whose monsters have twice the HP and more ("x2" of the players: Orc Barracks...).

The HP of kb/npcs.json is the base one; the multiplier is the passive skill 4408 "HP Increase" of the NPC in the datapack.
ADR-0116: kb/fat_mobs.json too - every monster of the hunting zones with x2 HP and more: "npc id": times.
Usage: python kb/tools/kb_fat_zones.py --stats <datapack>/data/stats --kb kb --out kb
Run again after a new datapack or a new kb/hunting_zones.json. The output does not depend on the order of the files.
"""
import argparse
import glob
import json
import os
import re

HP_SKILL = 4408
FAT_HP = 2.0  # the monster has at least this many times the usual HP
FAT_SHARE = 0.5  # at least this part of the zone's monsters is fat


def read(path):
    with open(path, encoding='utf-8') as f:
        return f.read()


def hp_table(stats):
    for path in sorted(glob.glob(os.path.join(stats, 'skills', '*.xml'))):
        m = re.search(r'<skill id="%d" levels="\d+".*?<table name="#maxhp">([^<]+)</table>.*?</skill>' % HP_SKILL, read(path), re.S)
        if m:
            return [float(v) for v in m.group(1).split()]
    raise SystemExit('FAILED: no skill %d with a #maxhp table in %s' % (HP_SKILL, stats))


def npc_hp(stats, table):
    out = {}
    for path in sorted(glob.glob(os.path.join(stats, 'npcs', '**', '*.xml'), recursive=True)):
        for m in re.finditer(r'<npc id="(\d+)".*?</npc>', read(path), re.S):
            s = re.search(r'<skill id="%d" level="(\d+)"' % HP_SKILL, m.group(0))
            out[int(m.group(1))] = table[int(s.group(1)) - 1] if s else 1.0
    return out


def main():
    a = argparse.ArgumentParser()
    a.add_argument('--stats', required=True)
    a.add_argument('--kb', required=True)
    a.add_argument('--out', required=True)
    a = a.parse_args()
    hp = npc_hp(a.stats, hp_table(a.stats))
    zones = []
    for z in json.loads(read(os.path.join(a.kb, 'hunting_zones.json')))['zones']:
        total = sum(m['count'] for m in z['mobs'])
        missing = [m['id'] for m in z['mobs'] if m['id'] not in hp]
        if missing:
            raise SystemExit('FAILED: zone %s - monsters %s are not in the datapack' % (z['id'], missing))
        fat = sum(m['count'] for m in z['mobs'] if hp[m['id']] >= FAT_HP)
        if total and fat / total >= FAT_SHARE:
            zones.append({'id': z['id'], 'share': round(fat / total, 2)})
    zones.sort(key=lambda z: z['id'])
    with open(os.path.join(a.out, 'fat_zones.json'), 'w', encoding='utf-8', newline='\n') as f:
        f.write('{"format":1,"note":"ADR-0109: zones where at least half of the monsters have x2 HP and more. Written by kb/tools/kb_fat_zones.py, not by hand","zones":[\n')
        f.write(',\n'.join(json.dumps(z, separators=(',', ':')) for z in zones))
        f.write('\n]}\n')
    fat_mobs = sorted({m['id'] for z in json.loads(read(os.path.join(a.kb, 'hunting_zones.json')))['zones'] for m in z['mobs'] if hp[m['id']] >= FAT_HP})
    if not fat_mobs:
        raise SystemExit('FAILED: no monster with x%g HP' % FAT_HP)
    with open(os.path.join(a.out, 'fat_mobs.json'), 'w', encoding='utf-8', newline='\n') as f:
        f.write('{"format":1,"note":"ADR-0116: monsters with x2 HP and more, npc id - times. Written by kb/tools/kb_fat_zones.py, not by hand","mobs":{\n')
        f.write(',\n'.join('"%d":%g' % (i, hp[i]) for i in fat_mobs))
        f.write('\n}}\n')
    print('FAT ZONES DONE zones=%d mobs=%d' % (len(zones), len(fat_mobs)))


if __name__ == '__main__':
    main()
