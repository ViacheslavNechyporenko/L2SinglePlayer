"""ADR-0038 (epic incarnations): the "doubles" of the epic bosses - own NPC templates of the datapack overlay that a companion owner can
take into service instead of the real boss (whose state lives in the base and whose scripts must not be touched).

A double is type Monster with displayId = the id of its sample (the client shows the boss's look and name), without acquire (no exp / sp),
dropLists, parameters (the Privates retinue), the clan of the AI, the AI skill of the template and title; aggroRange 0. Its skills: the
passive skills (operateType P) of the sample, the active single-target skills of the hand table and (ADR-0039) the mass skills of its own
column - active, a mass targetType of the core's Skill#isAOE, a plain affectRange, a damage effect, not a suicide attack; the double casts
them only on the owner's word (AiPuppetSkills.castMass picks the targets). A mass skill in the column of the single ones is an error.

Inputs: the GrandBoss templates of the datapack archive (stats/npcs/**.xml), its skills (stats/skills/*.xml), the hand table
kb/tools/epic_doubles_table.txt (sample per name, the step 10 level rule, the extra skills, the mass skills, the Russian roots of the
name) and the NPC
ids already used by the overlay.
Outputs: kb/epic_doubles.json ({"format": 1, "doubles": [{"double", "epic", "also", "name", "level", "ru"}]}; "ru" - the root variants
of the name the power "summon" also takes, AiPuppetEpic matches them) and
src/datapack/stats/npcs/custom/EpicDoubles.xml (setup step 10 copies the overlay to server\\game\\data).

Usage: python kb/tools/gen_epic_doubles.py [--datapack kb/source/datapack.zip] [--kb kb] [--overlay src/datapack]
                                           [--table kb/tools/epic_doubles_table.txt] [--out <dir>]
--out writes both files into <dir> instead of their places in the tree (the check compares such a run with the tree).
The output is byte for byte the same on every run (sorted, LF inside, written in binary mode; .gitattributes sets the ends on disk).
Exit code 0, or 1 with "ERROR: ..." when an input breaks a rule (busy id, unknown name, mass skill, ...)."""
import argparse, json, os, re, sys, zipfile, xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
FIRST_ID, LAST_ID = 50200, 50299
XML_REL = ('stats', 'npcs', 'custom', 'EpicDoubles.xml')
JSON_NAME = 'epic_doubles.json'
GRAND_BOSS = 'GrandBoss'
# SkillOperateType#isActive of the core (A1..A4, CA1, CA5, DA1, DA2); P is the only passive (SkillOperateType#isPassive).
ACTIVE_OPS = {'A1', 'A2', 'A3', 'A4', 'CA1', 'CA5', 'DA1', 'DA2'}
PASSIVE_OP = 'P'
# Every targetType value of the datapack skills, split by "hits a crowd" / "one target". Skill#isAOE of the core is AREA, AURA, BEHIND_AREA,
# BEHIND_AURA, FRONT_AREA, FRONT_AURA; the party / clan / ground / corpse-area kinds hit a crowd as well. An unknown value is an error.
MASS_TARGETS = {'AREA', 'AREA_CORPSE_MOB', 'AREA_SUMMON', 'AURA', 'AURA_CORPSE_MOB', 'BEHIND_AREA', 'BEHIND_AURA', 'CLAN', 'CORPSE_CLAN',
                'FRONT_AREA', 'FRONT_AURA', 'GROUND', 'PARTY', 'PARTY_CLAN', 'PARTY_NOTME'}
SINGLE_TARGETS = {'ONE', 'SELF', 'CLAN_MEMBER', 'PARTY_MEMBER', 'CORPSE', 'CORPSE_MOB', 'ENEMY_SUMMON', 'HOLY', 'NONE', 'OWNER_PET',
                  'PC_BODY', 'SERVITOR', 'UNLOCKABLE'}
# A skill of a single targetType with one of these still hits several creatures (e.g. 5015 Daemon Charge: ONE + fanRange).
CROWD_TAGS = ('affectRange', 'affectLimit', 'fanRange')
# A mass skill of the 4th column (ADR-0039): Skill#isAOE of the core (only these the module's mass strike takes) and a damage effect (the
# effect handlers of Skill#isDamage: PHYSICAL_ATTACK, MAGICAL_ATTACK, HP_DRAIN, PHYSICAL_ATTACK_HP_LINK).
CORE_AOE = {'AREA', 'AURA', 'BEHIND_AREA', 'BEHIND_AURA', 'FRONT_AREA', 'FRONT_AURA'}
DAMAGE_EFFECTS = {'PhysicalDamage', 'MagicalDamage', 'HpDrain', 'PhysicalDamageHpLink'}
# Elements copied from the sample, in this order (the order of the datapack templates); skillList / ai are built here.
COPY_HEAD = ('race', 'sex', 'equipment', 'stats', 'status')
COPY_TAIL = ('corpseTime', 'exCrtEffect')
# A root variant of the 5th column: lower-case words of letters (Cyrillic with ё, or Latin), one space between them.
ROOT_VARIANT = re.compile(r'^[a-zа-яё]+(?: [a-zа-яё]+)*$')
NPC_FILE = re.compile(r'^(?:.*/)?stats/npcs/(?:.+/)?[^/]+\.xml$')
SKILL_FILE = re.compile(r'^(?:.*/)?stats/skills/[^/]+\.xml$')


class GenError(Exception):
    pass


def read_text(path):
    with open(path, 'rb') as f:
        raw = f.read()
    return raw.decode('utf-8-sig').replace('\r\n', '\n').replace('\r', '\n')


def parse_roots(cell, no, seen):
    """The 5th column: comma-separated variants, each one or more words of lower-case letters (Cyrillic or Latin); a variant may not
    repeat in another row (``seen``: variant -> line). -> [variant]"""
    out = []
    for v in cell.split(','):
        v = ' '.join(v.split())
        if not ROOT_VARIANT.match(v):
            raise GenError('table line %d: root %r is not lower-case words of letters (comma-separated variants)' % (no, v))
        if v in out:
            raise GenError('table line %d: root %r twice' % (no, v))
        if v in seen:
            raise GenError('table line %d: root %r is already the root of line %d' % (no, v, seen[v]))
        seen[v] = no
        out.append(v)
    return out


def parse_skills(cell, no):
    """A skills column: "id-level" tokens separated by spaces -> [(id, level)]."""
    out = []
    for tok in cell.split():
        mm = re.match(r'^(\d+)-(\d+)$', tok)
        if not mm:
            raise GenError('table line %d: skill %r is not "id-level"' % (no, tok))
        out.append((int(mm.group(1)), int(mm.group(2))))
    return out


def parse_table(text):
    """-> (step10_level, step10_ids, rows); rows = [(name, sample_id, [(skill_id, skill_level)], line_no, [root variant],
    [(mass skill_id, skill_level)])]."""
    step_level, step_ids, rows, names, roots = None, set(), [], set(), {}
    for no, line in enumerate(text.split('\n'), 1):
        s = line.split('#', 1)[0].strip()
        if not s:
            continue
        m = re.match(r'^step10_level\s+(\d+)\s*:\s*([\d\s]+)$', s)
        if m:
            if step_level is not None:
                raise GenError('table line %d: a second step10_level line' % no)
            step_level, step_ids = int(m.group(1)), {int(x) for x in m.group(2).split()}
            continue
        parts = [p.strip() for p in s.split('|')]
        if len(parts) != 5 or not parts[0] or not re.match(r'^\d+$', parts[1]):
            raise GenError('table line %d: want "name | sample id | skills | mass skills | Russian roots", got %r' % (no, s))
        extra, mass = parse_skills(parts[2], no), parse_skills(parts[3], no)
        if parts[0] in names:
            raise GenError('table line %d: name %r has a second row' % (no, parts[0]))
        names.add(parts[0])
        rows.append((parts[0], int(parts[1]), extra, no, parse_roots(parts[4], no, roots), mass))
    if step_level is None:
        raise GenError('table: no "step10_level <level>: <ids>" line')
    return step_level, step_ids, rows


def load_archive(path):
    """-> (npcs {id: (file, element, skill notes {(id, level): comment of the template line})}, npc_ids {id: [files]},
    skills {id: (file, element)})."""
    if not os.path.isfile(path):
        raise GenError('datapack archive not found: %s' % path)
    npcs, npc_ids, skills = {}, {}, {}
    with zipfile.ZipFile(path) as z:
        for name in sorted(z.namelist()):
            if NPC_FILE.match(name):
                raw = z.read(name)
                text = raw.decode('utf-8-sig')
                for e in top_npcs(ET.fromstring(raw)):
                    i = int(e.get('id'))
                    npc_ids.setdefault(i, []).append(name)
                    if i not in npcs:
                        npcs[i] = (name, e, skill_notes(text, i))
            elif SKILL_FILE.match(name):
                for e in ET.fromstring(z.read(name)).findall('skill'):
                    skills.setdefault(int(e.get('id')), (name, e))
    if not npcs or not skills:
        raise GenError('no stats/npcs or stats/skills in %s' % path)
    return npcs, npc_ids, skills


def skill_notes(text, npc_id):
    """The comments of the skill lines of one template ("<skill id=.. level=.. /> <!-- Bugs -->"): the name of the skill level, which
    the skill XML only keeps in comments (4416 is "Undead" at level 1 and "Bugs" at level 12)."""
    m = re.search(r'<npc id="%d"(?:\s[^>]*[^/]|)>.*?</npc>' % npc_id, text, re.S)  # a template, not a self-closed minion row
    if not m:
        return {}
    return {(int(a), int(b)): c.strip() for a, b, c in
            re.findall(r'<skill id="(\d+)" level="(\d+)"\s*/>[ \t]*<!--(.*?)-->', m.group(0))}


def top_npcs(root):
    """The <npc> templates of a list file (not the <npc> rows of minion lists inside <parameters>)."""
    return [e for e in root if e.tag == 'npc']


def overlay_ids(overlay, skip):
    """{id: [relative files]} of the NPC templates of the overlay (stats/npcs/**.xml), except the file this generator writes."""
    out = {}
    base = os.path.join(overlay, 'stats', 'npcs')
    if not os.path.isdir(base):
        return out
    skip_n = os.path.normcase(os.path.abspath(skip))
    for d, subs, files in os.walk(base):
        subs.sort()
        for f in sorted(files):
            p = os.path.join(d, f)
            if not f.lower().endswith('.xml') or os.path.normcase(os.path.abspath(p)) == skip_n:
                continue
            try:
                root = ET.fromstring(read_text(p).encode('utf-8'))
            except ET.ParseError as e:
                raise GenError('overlay file does not parse: %s (%s)' % (p, e))
            for e in top_npcs(root):
                out.setdefault(int(e.get('id')), []).append(os.path.relpath(p, overlay).replace(os.sep, '/'))
    return out


def text_of(skill, tag):
    v = skill.findtext(tag)
    return v.strip() if v is not None else None


def skill_problem(skill, level, need_active):
    """Why this skill may not be a skill of a double (None = it may)."""
    levels = int(skill.get('levels', '1'))
    if not 1 <= level <= levels:
        return 'level %d not in 1..%d' % (level, levels)
    op, tt = text_of(skill, 'operateType'), text_of(skill, 'targetType')
    if tt is None or tt.startswith('#'):
        return 'targetType %r is not a plain value' % tt
    if tt in MASS_TARGETS:
        return 'mass targetType %s' % tt
    if tt not in SINGLE_TARGETS:
        return 'unknown targetType %s (add it to MASS_TARGETS or SINGLE_TARGETS of the generator)' % tt
    crowd = [t for t in CROWD_TAGS if skill.find(t) is not None]
    if crowd:
        return 'targetType %s but %s - hits several creatures' % (tt, ', '.join(crowd))
    if (text_of(skill, 'isSuicideAttack') or '').lower() == 'true':
        return 'suicide attack'
    if need_active:
        if op not in ACTIVE_OPS:
            return 'operateType %s is not active' % op
        if tt != 'ONE':
            return 'targetType %s is not ONE (an extra skill must hit one target)' % tt
    return None


def mass_problem(skill, level):
    """Why this skill may not be a mass skill of a double (None = it may): active, a mass targetType of Skill#isAOE, a plain affectRange
    above 0, a damage effect, not a suicide attack."""
    levels = int(skill.get('levels', '1'))
    if not 1 <= level <= levels:
        return 'level %d not in 1..%d' % (level, levels)
    op, tt = text_of(skill, 'operateType'), text_of(skill, 'targetType')
    if op not in ACTIVE_OPS:
        return 'operateType %s is not active' % op
    if tt not in CORE_AOE:
        return 'targetType %s is not a mass one of Skill#isAOE (%s)' % (tt, ', '.join(sorted(CORE_AOE)))
    ar = text_of(skill, 'affectRange')
    if ar is None or not re.match(r'^\d+$', ar) or int(ar) <= 0:
        return 'affectRange %r is not a plain number above 0' % ar
    if (text_of(skill, 'isSuicideAttack') or '').lower() == 'true':
        return 'suicide attack'
    effects = {e.get('name') for e in skill.iter('effect')}
    if not effects & DAMAGE_EFFECTS:
        return 'no damage effect (%s; want one of %s)' % (', '.join(sorted(x for x in effects if x)) or 'none', ', '.join(sorted(DAMAGE_EFFECTS)))
    return None


def esc(v):
    return v.replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;').replace('"', '&quot;')


def comment(v):
    return v.replace('--', '- -')


def serialize(e, depth, out):
    tabs = '\t' * depth
    attrs = ''.join(' %s="%s"' % (k, esc(v)) for k, v in e.attrib.items())
    kids = list(e)
    text = (e.text or '').strip()
    if not kids and not text:
        out.append('%s<%s%s />' % (tabs, e.tag, attrs))
    elif not kids:
        out.append('%s<%s%s>%s</%s>' % (tabs, e.tag, attrs, esc(text), e.tag))
    else:
        out.append('%s<%s%s>' % (tabs, e.tag, attrs))
        for k in kids:
            serialize(k, depth + 1, out)
        out.append('%s</%s>' % (tabs, e.tag))


def build(npcs, npc_ids, skills, busy_overlay, step_level, step_ids, rows):
    """-> (doubles for the json, the XML text)."""
    grand = {i: v for i, v in npcs.items() if v[1].get('type') == GRAND_BOSS}
    by_name = {}
    for i, v in sorted(grand.items()):
        by_name.setdefault(v[1].get('name'), []).append(i)
    table_names = {r[0] for r in rows}
    missing = sorted(set(by_name) - table_names)
    if missing:
        raise GenError('GrandBoss names of the datapack without a table row: %s (ids %s)' % (missing, [by_name[n] for n in missing]))
    if len(rows) > LAST_ID - FIRST_ID + 1:
        raise GenError('%d doubles but only %d ids in %d..%d' % (len(rows), LAST_ID - FIRST_ID + 1, FIRST_ID, LAST_ID))
    doubles, body = [], []
    for k, (name, sample, extra, no, ru, mass) in enumerate(rows):
        did = FIRST_ID + k
        if did in npc_ids:
            raise GenError('double id %d of %r is busy in the datapack archive: %s' % (did, name, npc_ids[did]))
        if did in busy_overlay:
            raise GenError('double id %d of %r is busy in the overlay: %s' % (did, name, busy_overlay[did]))
        if name not in by_name:
            raise GenError('table line %d: %r is not the name of a GrandBoss template of the datapack' % (no, name))
        if sample not in by_name[name]:
            raise GenError('table line %d: sample %d is not a GrandBoss named %r (those are %s)' % (no, sample, name, by_name[name]))
        src_file, tpl, notes = grand[sample]
        level = step_level if sample in step_ids else int(tpl.get('level'))
        also = [i for i in by_name[name] if i != sample]
        # Skills: passives of the sample in its order, then the extra ones of the table.
        sk_rows = []
        for s in tpl.findall('skillList/skill'):
            sid, slv = int(s.get('id')), int(s.get('level'))
            if sid not in skills:
                raise GenError('%s %d: skill %d of the template is not in the datapack skills' % (name, sample, sid))
            sel = skills[sid][1]
            if text_of(sel, 'operateType') != PASSIVE_OP:
                continue
            why = skill_problem(sel, slv, False)
            if why:
                raise GenError('%s %d: passive skill %d-%d refused: %s' % (name, sample, sid, slv, why))
            sk_rows.append((sid, slv, notes.get((sid, slv)) or sel.get('name')))
        for sid, slv in extra:
            if sid not in skills:
                raise GenError('table line %d: skill %d is not in the datapack skills' % (no, sid))
            if any(sid == x[0] for x in sk_rows):
                raise GenError('table line %d: skill %d is already a skill of the double' % (no, sid))
            sel = skills[sid][1]
            why = skill_problem(sel, slv, True)
            if why:
                raise GenError('table line %d: skill %d-%d (%s, %s) refused: %s' % (no, sid, slv, sel.get('name'), skills[sid][0], why))
            sk_rows.append((sid, slv, sel.get('name')))
        for sid, slv in mass:
            if sid not in skills:
                raise GenError('table line %d: mass skill %d is not in the datapack skills' % (no, sid))
            if any(sid == x[0] for x in sk_rows):
                raise GenError('table line %d: mass skill %d is already a skill of the double' % (no, sid))
            sel = skills[sid][1]
            why = mass_problem(sel, slv)
            if why:
                raise GenError('table line %d: mass skill %d-%d (%s, %s) refused: %s' % (no, sid, slv, sel.get('name'), skills[sid][0], why))
            sk_rows.append((sid, slv, '%s - mass, only on the owner\'s word' % sel.get('name')))
        npc = ET.Element('npc')
        for a, v in (('id', str(did)), ('displayId', str(sample)), ('level', str(level)), ('type', 'Monster'), ('name', name)):
            npc.set(a, v)
        out = ['\t<!-- %s: sample %d (%s)%s; level %d%s -->' % (
            comment(name), sample, src_file, ', also ' + ', '.join(str(i) for i in also) if also else '', level,
            ' (setup step 10 rule)' if sample in step_ids else '')]
        attrs = ''.join(' %s="%s"' % (k, esc(v)) for k, v in npc.attrib.items())
        out.append('\t<npc%s>' % attrs)
        for tag in COPY_HEAD:
            el = tpl.find(tag)
            if el is not None:
                serialize(el, 2, out)
        if sk_rows:
            out.append('\t\t<skillList>')
            for sid, slv, sname in sk_rows:
                out.append('\t\t\t<skill id="%d" level="%d" /> <!-- %s -->' % (sid, slv, comment(sname or '')))
            out.append('\t\t</skillList>')
        for tag in COPY_TAIL:
            el = tpl.find(tag)
            if el is not None:
                serialize(el, 2, out)
        ai = tpl.find('ai')
        ai_type = ai.get('type') if ai is not None else None
        out.append('\t\t<ai%s aggroRange="0" isAggressive="false" />' % (' type="%s"' % esc(ai_type) if ai_type else ''))
        el = tpl.find('collision')
        if el is not None:
            serialize(el, 2, out)
        out.append('\t</npc>')
        body.extend(out)
        doubles.append({'double': did, 'epic': sample, 'also': also, 'name': name, 'level': level, 'ru': ru})
    head = ['<?xml version="1.0" encoding="UTF-8"?>',
            '<!-- Epic doubles (ADR-0038): written by kb/tools/gen_epic_doubles.py from kb/source/datapack.zip and kb/tools/epic_doubles_table.txt;'
            ' do not edit by hand. Type Monster, displayId = the boss; no exp / sp, drop, retinue, clan; aggroRange 0; passive skills of the boss'
            ' plus single-target skills of the table plus its mass skills (cast only on the owner\'s word, ADR-0039). Map: kb/epic_doubles.json -->',
            '<list xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:noNamespaceSchemaLocation="../../../xsd/npcs.xsd">']
    return doubles, '\n'.join(head + body + ['</list>', ''])


def write(path, data):
    os.makedirs(os.path.dirname(path) or '.', exist_ok=True)
    with open(path, 'wb') as f:
        f.write(data)


def run(datapack, kb, overlay, table, out_dir=None):
    xml_path = os.path.join(overlay, *XML_REL)
    step_level, step_ids, rows = parse_table(read_text(table))
    npcs, npc_ids, skills = load_archive(datapack)
    doubles, xml_text = build(npcs, npc_ids, skills, overlay_ids(overlay, xml_path), step_level, step_ids, rows)
    js = json.dumps({'format': 1, 'doubles': doubles}, indent=1, ensure_ascii=False) + '\n'
    json_path = os.path.join(kb, JSON_NAME)
    if out_dir:
        json_path, xml_path = os.path.join(out_dir, JSON_NAME), os.path.join(out_dir, XML_REL[-1])
    write(json_path, js.encode('utf-8'))
    write(xml_path, xml_text.encode('utf-8'))
    return doubles, json_path, xml_path


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    ap.add_argument('--datapack', default=os.path.join(ROOT, 'kb', 'source', 'datapack.zip'))
    ap.add_argument('--kb', default=os.path.join(ROOT, 'kb'))
    ap.add_argument('--overlay', default=os.path.join(ROOT, 'src', 'datapack'))
    ap.add_argument('--table', default=os.path.join(ROOT, 'kb', 'tools', 'epic_doubles_table.txt'))
    ap.add_argument('--out', default='', help='write both files into this folder instead of the tree')
    a = ap.parse_args()
    try:
        doubles, json_path, xml_path = run(a.datapack, a.kb, a.overlay, a.table, a.out or None)
    except GenError as e:
        print('ERROR: %s' % e)
        return 1
    for d in doubles:
        print('%d  %-22s sample %d  also %-22s level %d' % (d['double'], d['name'], d['epic'], d['also'], d['level']))
    print('%s: %d doubles' % (json_path, len(doubles)))
    print('%s written' % xml_path)
    return 0


if __name__ == '__main__':
    sys.exit(main())
