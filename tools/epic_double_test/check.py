"""Check of the epic doubles (ADR-0038): src/datapack/stats/npcs/custom/EpicDoubles.xml and kb/epic_doubles.json, written by
kb/tools/gen_epic_doubles.py from kb/source/datapack.zip and kb/tools/epic_doubles_table.txt.

Usage (from anywhere): python tools/epic_double_test/check.py [--root <project>]
Reads (never writes) the two outputs, the datapack archive, the overlay NPC files, setup/10_server_rules.ps1 (the level rule of section 11)
and the hand table; runs the generator into temporary folders (a clean run and twelve spoiled inputs it must refuse).
ADR-0039: an active skill of a double is either single (ONE, no crowd tags) or a mass skill of the 4th column of its table row - Skill#isAOE
of the core, a plain affectRange, a damage effect, not a suicide attack; every skill of that column is in the double.
XSD: validated against the npcs.xsd of the core tree (dist/game/data/xsd, or server/game/data/xsd) with tools/epic_double_test/XsdCheck.java
when a JDK is found (tools/jdk-*); otherwise the line "NOT EVALUATED by XSD" is printed and only the structural check runs.
Prints every failure and "ALL OK, N" / "FAILED k of N"; exit code 0 / 1. Line ends of the inputs do not matter."""
import argparse, glob, json, os, re, shutil, subprocess, sys, tempfile, zipfile, xml.etree.ElementTree as ET

FIRST_ID, LAST_ID = 50200, 50299
# Mass target types, written here independently of the generator: Skill#isAOE of the core (AREA, AURA, BEHIND_AREA, BEHIND_AURA,
# FRONT_AREA, FRONT_AURA) plus the kinds that hit a party, a clan, a ground spot or the creatures around a corpse / summon.
MASS = {'AREA', 'AURA', 'BEHIND_AREA', 'BEHIND_AURA', 'FRONT_AREA', 'FRONT_AURA', 'PARTY', 'PARTY_CLAN', 'PARTY_NOTME', 'CLAN',
        'CORPSE_CLAN', 'AREA_SUMMON', 'AREA_CORPSE_MOB', 'AURA_CORPSE_MOB', 'GROUND'}
CROWD_TAGS = ('affectRange', 'affectLimit', 'fanRange')
# The mass skills of the 4th column (ADR-0039), written here independently of the generator: Skill#isAOE of the core, the damage effects
# of Skill#isDamage (the effect handlers PhysicalDamage, MagicalDamage, HpDrain, PhysicalDamageHpLink).
CORE_AOE = {'AREA', 'AURA', 'BEHIND_AREA', 'BEHIND_AURA', 'FRONT_AREA', 'FRONT_AURA'}
DAMAGE = {'PhysicalDamage', 'MagicalDamage', 'HpDrain', 'PhysicalDamageHpLink'}
# Children / attributes of <npc> allowed by npcs.xsd (npcType) - the structural check when no JDK validates the XSD.
NPC_CHILDREN = {'acquire', 'ai', 'collision', 'corpseTime', 'dropLists', 'equipment', 'exCrtEffect', 'parameters', 'race', 'sNpcPropHpRate',
                'sex', 'shots', 'skillList', 'stats', 'status', 'fakePlayer'}
NPC_ATTRS = {'id', 'displayId', 'level', 'type', 'name', 'usingServerSideName', 'title', 'usingServerSideTitle'}
FORBIDDEN = ('acquire', 'dropLists', 'parameters')


class Check:
    def __init__(self):
        self.n, self.bad = 0, []

    def ok(self, cond, what):
        self.n += 1
        if not cond:
            self.bad.append(what)
        return cond


def read_text(path):
    with open(path, 'rb') as f:
        return f.read().decode('utf-8-sig').replace('\r\n', '\n').replace('\r', '\n')


def load_archive(path):
    npcs, ids, skills = {}, {}, {}
    with zipfile.ZipFile(path) as z:
        for n in sorted(z.namelist()):
            if re.match(r'^(.*/)?stats/npcs/(.+/)?[^/]+\.xml$', n):
                for e in ET.fromstring(z.read(n)):
                    if e.tag == 'npc':
                        i = int(e.get('id'))
                        ids.setdefault(i, []).append(n)
                        npcs.setdefault(i, e)
            elif re.match(r'^(.*/)?stats/skills/[^/]+\.xml$', n):
                for s in ET.fromstring(z.read(n)).findall('skill'):
                    skills.setdefault(int(s.get('id')), s)
    return npcs, ids, skills


def overlay_ids(overlay, skip):
    out = {}
    for p in sorted(glob.glob(os.path.join(overlay, 'stats', 'npcs', '**', '*.xml'), recursive=True)):
        if os.path.normcase(os.path.abspath(p)) == os.path.normcase(os.path.abspath(skip)):
            continue
        for e in ET.fromstring(read_text(p).encode('utf-8')):
            if e.tag == 'npc':
                out.setdefault(int(e.get('id')), []).append(p)
    return out


def table_mass(text):
    """{name: [(id, level)]} - the 4th column (the mass skills) of the rows of the hand table "name | sample | skills | mass | roots"."""
    out = {}
    for line in text.split('\n'):
        s = line.split('#', 1)[0].strip()
        parts = [x.strip() for x in s.split('|')]
        if len(parts) == 5 and re.match(r'^\d+$', parts[1]):
            out[parts[0]] = [tuple(int(v) for v in tok.split('-')) for tok in parts[3].split()]
    return out


def mass_ok(s, level):
    """A mass skill of a double: active, Skill#isAOE, a plain affectRange above 0, a damage effect, not a suicide attack, the level in range."""
    tt, op = (s.findtext('targetType') or '').strip(), (s.findtext('operateType') or '').strip()
    ar = (s.findtext('affectRange') or '').strip()
    effects = {e.get('name') for e in s.iter('effect')}
    return (op not in ('', 'P', 'T') and tt in CORE_AOE and ar.isdigit() and int(ar) > 0 and bool(effects & DAMAGE)
            and (s.findtext('isSuicideAttack') or '').strip().lower() != 'true' and 1 <= level <= int(s.get('levels', '1')))


def canon(e):
    """An element without its whitespace and comments (None stays None)."""
    if e is None:
        return None
    return (e.tag, sorted(e.attrib.items()), (e.text or '').strip(), [canon(k) for k in e])


def step10_rule(path):
    """(level, ids) of section 11 of setup/10_server_rules.ps1: the $epicIds list and the level of its regex replacement."""
    t = read_text(path)
    m = re.search(r'\$epicIds\s*=\s*@\(([\d,\s]+)\)', t)
    lv = re.search(r"\(<npc id=`\"\$id`\" level=`\"\)\\d\+`\"\",\s*\('\$\{1\}'\s*\+\s*'(\d+)\"'\)", t)
    if not m or not lv:
        return None, set()
    return int(lv.group(1)), {int(x) for x in re.findall(r'\d+', m.group(1))}


def find_java(root):
    for p in sorted(glob.glob(os.path.join(root, 'tools', 'jdk-*', 'bin', 'java.exe')) + glob.glob(os.path.join(root, 'tools', 'jdk-*', 'bin', 'java')),
                    reverse=True):
        if os.path.isfile(p):
            return p
    return shutil.which('java')


def gen(root, args):
    r = subprocess.run([sys.executable, os.path.join(root, 'kb', 'tools', 'gen_epic_doubles.py')] + args, capture_output=True)
    return r.returncode, (r.stdout + r.stderr).decode('utf-8', 'replace')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--root', default=os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
    a = ap.parse_args()
    root = a.root
    c = Check()
    zp = os.path.join(root, 'kb', 'source', 'datapack.zip')
    overlay = os.path.join(root, 'src', 'datapack')
    xml_path = os.path.join(overlay, 'stats', 'npcs', 'custom', 'EpicDoubles.xml')
    json_path = os.path.join(root, 'kb', 'epic_doubles.json')
    table = os.path.join(root, 'kb', 'tools', 'epic_doubles_table.txt')
    if not c.ok(os.path.isfile(zp), 'no %s' % zp):
        return report(c)
    npcs, arch_ids, skills = load_archive(zp)
    grand = {i: e for i, e in npcs.items() if e.get('type') == 'GrandBoss'}
    c.ok(len(grand) >= 1, 'no GrandBoss template in the archive')
    print('archive: %d NPC templates, %d skills, %d GrandBoss %s' % (len(npcs), len(skills), len(grand), sorted(grand)))

    # 1. The XML parses; XSD (JDK) or the structure of the datapack templates.
    try:
        xroot = ET.fromstring(read_text(xml_path).encode('utf-8'))
    except (OSError, ET.ParseError) as e:
        c.ok(False, 'EpicDoubles.xml does not parse: %s' % e)
        return report(c)
    c.ok(xroot.tag == 'list', 'root element %s, want list' % xroot.tag)
    dbl = [e for e in xroot if e.tag == 'npc']
    c.ok(len(dbl) == len(list(xroot)), 'children of <list> other than <npc>')
    xsd = next((p for p in (os.path.join(root, 'L2J_Mobius', 'L2J_Mobius_CT_0_Interlude', 'dist', 'game', 'data', 'xsd', 'npcs.xsd'),
                            os.path.join(root, 'server', 'game', 'data', 'xsd', 'npcs.xsd')) if os.path.isfile(p)), None)
    java = find_java(root)
    if xsd and java:
        r = subprocess.run([java, os.path.join(os.path.dirname(os.path.abspath(__file__)), 'XsdCheck.java'), xsd, xml_path], capture_output=True)
        out = (r.stdout + r.stderr).decode('utf-8', 'replace').strip()
        print('XSD (%s, %s): %s' % (os.path.relpath(xsd, root), os.path.relpath(java, root) if java.startswith(root) else java, out.splitlines()[-1] if out else ''))
        c.ok(r.returncode == 0, 'XSD validation failed:\n' + out)
    else:
        print('NOT EVALUATED by XSD (%s): structural check only' % ('no npcs.xsd' if not xsd else 'no JDK'))
    for e in dbl:
        c.ok(set(e.attrib) <= NPC_ATTRS, 'npc %s: attributes %s not in npcs.xsd' % (e.get('id'), sorted(set(e.attrib) - NPC_ATTRS)))
        tags = [k.tag for k in e]
        c.ok(set(tags) <= NPC_CHILDREN and len(tags) == len(set(tags)), 'npc %s: children %s' % (e.get('id'), tags))
        for sk in e.findall('skillList/skill'):
            c.ok(set(sk.attrib) == {'id', 'level'}, 'npc %s: skill row %s' % (e.get('id'), sk.attrib))
        for k in ('race', 'sex', 'stats', 'collision'):
            c.ok(e.find(k) is not None, 'npc %s: no <%s>' % (e.get('id'), k))

    # 2. The json.
    try:
        js = json.loads(read_text(json_path))
    except (OSError, ValueError) as e:
        c.ok(False, 'kb/epic_doubles.json: %s' % e)
        return report(c)
    c.ok(js.get('format') == 1 and set(js) == {'format', 'doubles'}, 'json top: %s' % sorted(js))
    jd = js.get('doubles') or []
    for d in jd:
        c.ok(set(d) == {'double', 'epic', 'also', 'name', 'level', 'ru'}, 'json double keys %s' % sorted(d))
    by_double = {d['double']: d for d in jd}
    c.ok(len(by_double) == len(jd), 'json: a double id twice')

    # 2a. "ru": the root variants of the name (lower-case words of letters), at least one Cyrillic per double, none in two doubles.
    variant = re.compile(r'^[a-zа-яё]+(?: [a-zа-яё]+)*$')
    owner = {}
    for d in jd:
        ru = d.get('ru')
        if not c.ok(isinstance(ru, list) and ru, 'json %s: "ru" is not a non-empty list: %r' % (d.get('double'), ru)):
            continue
        for v in ru:
            c.ok(isinstance(v, str) and variant.match(v), 'json %d: root %r is not lower-case words of letters' % (d['double'], v))
            c.ok(owner.setdefault(v, d['double']) == d['double'], 'json %d: root %r is also the root of %s' % (d['double'], v, owner.get(v)))
        c.ok(any(re.search('[а-яё]', v) for v in ru), 'json %d %s: no Cyrillic root' % (d['double'], d['name']))
    named = {d['name']: d.get('ru') or [] for d in jd}
    for name, want in (('Antharas', ['антарас', 'antaras']), ('Queen Ant', ['королев муравь', 'квин ант']), ('Core', ['ядро', 'кор']),
                       ('Frintezza', ['фринтез']), ('Scarlet van Halisha', ['скарлет', 'халиш']), ('Gigantic Chaos Golem', ['голем хаос'])):
        c.ok(all(w in named.get(name, []) for w in want), 'json %s: roots %s, want %s among them' % (name, named.get(name), want))

    # 3. Each XML double: id free and in range, Monster, displayId an archive GrandBoss, no acquire / drop / parameters / clan, aggro 0.
    lvl80, step_ids = step10_rule(os.path.join(root, 'setup', '10_server_rules.ps1'))
    c.ok(lvl80 is not None and step_ids, 'setup/10_server_rules.ps1: the $epicIds rule of section 11 not found')
    m = re.search(r'(?m)^step10_level\s+(\d+)\s*:\s*([\d\s]+)$', read_text(table))
    c.ok(m and int(m.group(1)) == lvl80 and {int(x) for x in m.group(2).split()} == step_ids,
         'table step10_level line differs from setup/10 (%s)' % (m.group(0) if m else None))
    busy = overlay_ids(overlay, xml_path)
    masses = table_mass(read_text(table))
    c.ok(len(masses) == len(dbl), 'table: %d rows of five columns, %d doubles' % (len(masses), len(dbl)))
    c.ok(not mass_ok(ET.fromstring('<skill id="1" levels="1"><operateType>A1</operateType><targetType>ONE</targetType>'
                                   '<effects><effect name="PhysicalDamage" /></effects></skill>'), 1)
         and not mass_ok(ET.fromstring('<skill id="1" levels="1"><operateType>A1</operateType><targetType>AURA</targetType><affectRange>300'
                                       '</affectRange><isSuicideAttack>true</isSuicideAttack><effects><effect name="MagicalDamage" /></effects></skill>'), 1)
         and not mass_ok(ET.fromstring('<skill id="1" levels="1"><operateType>A2</operateType><targetType>AREA</targetType><affectRange>200'
                                       '</affectRange><effects><effect name="Paralyze" /></effects></skill>'), 1)
         and mass_ok(ET.fromstring('<skill id="1" levels="1"><operateType>A1</operateType><targetType>AURA</targetType><affectRange>200'
                                   '</affectRange><effects><effect name="PhysicalDamage" /></effects></skill>'), 1),
         'corruption: a single, a suicide, a no-damage mass skill are not mass skills of a double; a damage aura is')
    xml_ids = []
    for e in dbl:
        i = int(e.get('id'))
        xml_ids.append(i)
        c.ok(FIRST_ID <= i <= LAST_ID, 'npc %d: id out of %d..%d' % (i, FIRST_ID, LAST_ID))
        c.ok(i not in arch_ids, 'npc %d: id busy in the archive %s' % (i, arch_ids.get(i)))
        c.ok(i not in busy, 'npc %d: id busy in the overlay %s' % (i, busy.get(i)))
        c.ok(e.get('type') == 'Monster', 'npc %d: type %s' % (i, e.get('type')))
        did = int(e.get('displayId') or 0)
        boss = grand.get(did)
        if not c.ok(boss is not None, 'npc %d: displayId %s is not a GrandBoss of the archive' % (i, did)):
            continue
        for k in FORBIDDEN:
            c.ok(e.find(k) is None, 'npc %d: has <%s>' % (i, k))
        ai = e.find('ai')
        c.ok(ai is not None and ai.get('aggroRange') == '0', 'npc %d: aggroRange %s' % (i, ai.get('aggroRange') if ai is not None else None))
        if ai is not None:
            c.ok(ai.find('clanList') is None and ai.get('clanHelpRange') is None, 'npc %d: AI has a clan' % i)
            c.ok(ai.find('skill') is None and ai.get('isAggressive') != 'true', 'npc %d: AI skill / aggressive' % i)
        c.ok(e.get('name') == boss.get('name'), 'npc %d: name %r, archive %d %r' % (i, e.get('name'), did, boss.get('name')))
        want = lvl80 if did in step_ids else int(boss.get('level'))
        c.ok(int(e.get('level')) == want, 'npc %d: level %s, the step 10 rule gives %d' % (i, e.get('level'), want))
        for k in ('race', 'sex', 'stats', 'collision', 'equipment'):
            c.ok(canon(e.find(k)) == canon(boss.find(k)), 'npc %d: <%s> differs from %d' % (i, k, did))
        # Skills: exist, level in range; a mass one only from the 4th column of its table row (ADR-0039) and fit for the owner's word,
        # every other one not mass; the passives of the boss all there; a single active one hits ONE.
        mine = [(int(s.get('id')), int(s.get('level'))) for s in e.findall('skillList/skill')]
        listed = masses.get(e.get('name'), [])
        for sid, slv in mine:
            s = skills.get(sid)
            if not c.ok(s is not None, 'npc %d: skill %d not in the archive' % (i, sid)):
                continue
            c.ok(1 <= slv <= int(s.get('levels', '1')), 'npc %d: skill %d level %d of %s' % (i, sid, slv, s.get('levels')))
            tt, op = (s.findtext('targetType') or '').strip(), (s.findtext('operateType') or '').strip()
            if (sid, slv) in listed:
                c.ok(mass_ok(s, slv), 'npc %d: mass skill %d-%d (%s, %s) is not an active damage Skill#isAOE one with an affectRange' % (i, sid, slv, s.get('name'), tt))
                continue
            c.ok(tt not in MASS and not any(s.find(t) is not None for t in CROWD_TAGS), 'npc %d: skill %d is mass (%s) and not in the mass column' % (i, sid, tt))
            if op != 'P':
                c.ok(tt == 'ONE', 'npc %d: active skill %d targetType %s, want ONE' % (i, sid, tt))
        c.ok(all(m in mine for m in listed), 'npc %d: mass skills of the table %s missing: %s' % (i, listed, [m for m in listed if m not in mine]))
        passives = [(int(s.get('id')), int(s.get('level'))) for s in boss.findall('skillList/skill')
                    if (skills.get(int(s.get('id'))) is not None and (skills[int(s.get('id'))].findtext('operateType') or '').strip() == 'P')]
        c.ok(all(p in mine for p in passives), 'npc %d: passives of %d missing: %s' % (i, did, [p for p in passives if p not in mine]))
        # The json row of this double.
        d = by_double.get(i)
        if c.ok(d is not None, 'npc %d: no json row' % i):
            c.ok(d['epic'] == did and d['name'] == e.get('name') and d['level'] == int(e.get('level')), 'npc %d: json row %s' % (i, d))
    c.ok(sorted(xml_ids) == sorted(by_double), 'XML ids %s != json ids %s' % (sorted(xml_ids), sorted(by_double)))
    c.ok(xml_ids == list(range(FIRST_ID, FIRST_ID + len(xml_ids))), 'double ids not consecutive from %d: %s' % (FIRST_ID, xml_ids))

    # 4. json names and "also" match the archive; every GrandBoss leads to exactly one double.
    lead = {}
    for d in jd:
        boss = grand.get(d['epic'])
        if not c.ok(boss is not None, 'json %d: epic %s not a GrandBoss' % (d['double'], d['epic'])):
            continue
        c.ok(d['name'] == boss.get('name'), 'json %d: name %r, archive %r' % (d['double'], d['name'], boss.get('name')))
        same = sorted(i for i, b in grand.items() if b.get('name') == boss.get('name') and i != d['epic'])
        c.ok(sorted(d['also']) == same, 'json %d: also %s, the namesakes of the archive %s' % (d['double'], d['also'], same))
        for i in [d['epic']] + list(d['also']):
            lead.setdefault(i, []).append(d['double'])
    for i in sorted(grand):
        c.ok(len(lead.get(i, [])) == 1, 'GrandBoss %d %s leads to %s doubles' % (i, grand[i].get('name'), lead.get(i, [])))
    c.ok(set(lead) == set(grand), 'json epic / also not GrandBoss: %s' % sorted(set(lead) - set(grand)))

    # 5. A second generator run into a temporary folder gives the same bytes; spoiled inputs are refused.
    tmp = tempfile.mkdtemp(prefix='epic_double_test_')
    try:
        code, out = gen(root, ['--out', os.path.join(tmp, 'run')])
        if c.ok(code == 0, 'generator rerun failed: %s' % out):
            for got, mine in ((os.path.join(tmp, 'run', 'epic_doubles.json'), json_path), (os.path.join(tmp, 'run', 'EpicDoubles.xml'), xml_path)):
                with open(got, 'rb') as f1, open(mine, 'rb') as f2:
                    b1, b2 = f1.read(), f2.read()
                c.ok(b1 == b2.replace(b'\r\n', b'\n'), 'rerun differs from the tree: %s' % os.path.basename(mine))
                c.ok(b'\r' not in b1, 'rerun has CR inside: %s' % os.path.basename(mine))
        text = read_text(table)
        spoils = []

        def row_cells(name, edit):
            """The table with the row of ``name`` changed: ``edit`` gets its cells (split by "|") and returns them; None - no such row."""
            m = re.search(r'(?m)^%s \|[^\n]*$' % re.escape(name), text)
            if m is None:
                return None
            return text[:m.start()] + '|'.join(edit(m.group(0).split('|'))) + text[m.end():]

        # a) a mass skill of the Golem's own template (4177 BOSS Cancel Magic, AURA) as an extra single skill (into the skills cell).
        spoiled = row_cells('Gigantic Chaos Golem', lambda p: p[:2] + [p[2].rstrip() + ' 4177-1 '] + p[3:])
        if c.ok(spoiled is not None, 'table: no Gigantic Chaos Golem row (spoil a)'):
            spoils.append(('mass skill', spoiled, None, 'mass targetType'))
        # ADR-0039, the mass column: h) a single-target skill (4173-1 BOSS Might of the Golem, ONE); i) a mass skill without damage (4064-1
        # Paralysis, AREA); j) a suicide one (5011-1 Bomber Ghost, AURA); k) no plain affectRange (5018-1 Daemon Field, #skillRadius).
        for what, row, tok, want in (('mass column: a single skill', 'Gigantic Chaos Golem', '4173-1', 'is not a mass one'),
                                     ('mass column: no damage', 'Orfen', '4064-1', 'no damage effect'),
                                     ('mass column: suicide', 'Frintezza', '5011-1', 'suicide attack'),
                                     ('mass column: no affectRange', 'Scarlet van Halisha', '5018-1', 'affectRange')):
            spoiled = row_cells(row, lambda p, tok=tok: p[:3] + [' ' + tok + ' '] + p[4:])
            if c.ok(spoiled is not None, 'table: no %s row (spoil %s)' % (row, what)):
                spoils.append((what, spoiled, None, want))
        # l) a row of the old four columns (no mass column).
        spoiled = row_cells('Core', lambda p: p[:3] + p[4:])
        if c.ok(spoiled is not None, 'table: no Core row (spoil l)'):
            spoils.append(('four columns', spoiled, None, 'mass skills | Russian roots'))
        # b) a single-target skill hitting a fan (5015 Daemon Charge: ONE + affectRange / fanRange).
        spoiled = row_cells('Scarlet van Halisha', lambda p: p[:2] + [p[2].rstrip() + ' 5015-1 '] + p[3:])
        if c.ok(spoiled is not None, 'table: no Scarlet van Halisha row (spoil b)'):
            spoils.append(('fan skill', spoiled, None, 'hits several creatures'))
        # c) a GrandBoss name without a row.
        spoils.append(('missing name', re.sub(r'(?m)^Core \|[^\n]*\n', '', text), None, 'without a table row'))
        # d) the first double id busy in the overlay.
        spoils.append(('busy id', text, '<?xml version="1.0" encoding="UTF-8"?>\n<list>\n\t<npc id="%d" level="1" type="Folk" name="X" />\n</list>\n'
                       % FIRST_ID, 'busy in the overlay'))
        # e) a row without the column of the Russian roots; f) a root with a digit; g) a root of another row.
        spoiled = row_cells('Orfen', lambda p: p[:4])
        if c.ok(spoiled is not None, 'table: no Orfen row (spoils e-g)'):
            spoils.append(('no roots', spoiled, None, 'Russian roots'))
            spoils.append(('bad root', row_cells('Orfen', lambda p: p[:4] + [' орфен1']), None, 'is not lower-case words'))
            spoils.append(('root of two rows', row_cells('Orfen', lambda p: p[:4] + [' орфен, антарас']), None, 'is already the root of line'))
        for k, (what, ttext, ov, want) in enumerate(spoils):
            d = os.path.join(tmp, 'spoil%d' % k)
            os.makedirs(os.path.join(d, 'overlay', 'stats', 'npcs', 'custom'))
            with open(os.path.join(d, 'table.txt'), 'wb') as f:
                f.write(ttext.encode('utf-8'))
            if ov:
                with open(os.path.join(d, 'overlay', 'stats', 'npcs', 'custom', 'Busy.xml'), 'wb') as f:
                    f.write(ov.encode('utf-8'))
            code, out = gen(root, ['--table', os.path.join(d, 'table.txt'), '--overlay', os.path.join(d, 'overlay'), '--out', os.path.join(d, 'out')])
            c.ok(code == 1 and 'ERROR' in out and want in out, 'spoil "%s": generator exit %d, output %s' % (what, code, out.strip()))
            c.ok(not os.path.exists(os.path.join(d, 'out')), 'spoil "%s": generator wrote files' % what)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    return report(c)


def report(c):
    for b in c.bad:
        print('FAIL: ' + b)
    if c.bad:
        print('FAILED %d of %d' % (len(c.bad), c.n))
        return 1
    print('ALL OK, %d' % c.n)
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (KeyError, IndexError, TypeError, AttributeError, ValueError) as e:
        print('FAILED: the files do not have the expected structure (%s: %s)' % (type(e).__name__, e))
        sys.exit(1)
