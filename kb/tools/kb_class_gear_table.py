"""Owner's class gear table (Core 08.12) -> new sections of class_gear.json.

Input: kb/tools/class_gear_table.txt (hand-written by the owner, Russian notes), the datapack (zip or the dist/game/data folder:
stats/armorsets/*.xml, stats/players/classList.xml, stats/skills/*.xml), the kept gear list and items.json of kb_class_gear.py.
Output (dict merged into class_gear.json by kb_class_gear.py, the only writer of that file):
  sets          - every armor set of the datapack: name (chest), grade / type (chest in gear.json), parts by slot, shield.
  piece_type    - gloves / feet / head / legs that belong to sets of one armor type only while the family of those sets (same grade,
                  a shared part or the same name root) has a set of another type (owner 08.12: such pieces are forbidden to the other type;
                  shared parts like the Blue Wolf helmet and pieces outside sets stay free).
  class_plan    - per 2nd profession: armor / weapon variants per grade in the table order, the 1st profession plan ("pre"), best SA and LS.
  jewels_common - section 00 jewels per grade, epic_order - section 00 epics.
Table syntax: variants "A -> B" (best first), equal items "A / B", weapon SA "[Acumen/Empower]", duals "A*B", jewel triples "A + B + C",
notes in parentheses ("нежелательно" = off), calling branches "x (Глад) | y (ВЛ)" in the sections 32-40.
Names match without case and apostrophes; ALIASES below are the only hand-made name fixes (the table itself is not edited)."""
import hashlib, os, re, zipfile, xml.etree.ElementTree as ET

GRADE_TOKEN = {'NG': 'NONE', 'D': 'D', 'C': 'C', 'B': 'B', 'A': 'A', 'S': 'S'}
GRADES = ['NONE', 'D', 'C', 'B', 'A', 'S']
SLOTS = ['chest', 'legs', 'head', 'gloves', 'feet']
TYPED_SLOTS = ('gloves', 'feet', 'head', 'legs')
TYPE_WORDS = {'MAGIC': ['robe'], 'HEAVY': ['heavy', 'plate'], 'LIGHT': ['light', 'leather']}
# Name fixes: normalized table name -> name in the datapack. Only names the owner wrote differently from the client.
ALIASES = {
    'broad sword': 'broadsword',           # NG one-hander, item 3 "Broadsword"
    'conjurers staff': 'conjurors staff',  # "Conjuror's Staff"
    'journeymans staff': 'apprentices staff',  # owner 08.12: item 176, named "Apprentice's Staff" in this datapack
}
# 1st profession names of the sections 32-40 -> classList.xml names.
CLASS_ALIASES = {'orc monk': 'monk'}
# SA names of the table -> SA names of the datapack ("<weapon> - <SA>").
SA_ALIASES = {'magic power': 'M. Atk.', 'bodily blessing': 'Blessed Body'}
# Calling labels of the sections 32-40 -> 2nd professions (names as in class_gear.json _meta.professions).
CALLING = {'глад': {'Gladiator'}, 'вл': {'Warlord'}, 'шк': {'Shillien Knight'}, 'бд': {'Bladedancer'},
           'лук': {'Hawkeye', 'Silver Ranger', 'Phantom Ranger'}, 'нож': {'Treasure Hunter', 'Plains Walker', 'Abyss Walker'},
           'нюкер': {'Necromancer', 'Sorcerer', 'Spellsinger', 'Spellhowler'},
           'саммонер': {'Warlock', 'Elemental Summoner', 'Phantom Summoner'}}
JEWEL_SLOTS = {'neck': 'Necklace', 'ear': 'Earring', 'finger': 'Ring'}


class TableError(Exception):
    pass


def norm(s):
    s = s.lower().replace('’', "'").replace('`', "'")
    s = re.sub(r"'s\b", 's', s).replace("'", '')
    s = re.sub(r'\s*\*\s*', '*', s)
    return re.sub(r'\s+', ' ', s).strip()


def latin(s):
    return re.search(r'[A-Za-z]', s) is not None


class DirPack:
    """A datapack folder (dist/game/data) with the zip interface kb_class_gear.py uses: namelist() and read(name)."""

    def __init__(self, root):
        self.root = root

    def namelist(self):
        out = []
        for d, _, files in os.walk(self.root):
            for f in files:
                out.append(os.path.relpath(os.path.join(d, f), self.root).replace('\\', '/'))
        return sorted(out)

    def read(self, name):
        with open(os.path.join(self.root, name), 'rb') as f:
            return f.read()


def open_datapack(path):
    return DirPack(path) if os.path.isdir(path) else zipfile.ZipFile(path)


def table_text(path):
    with open(path, encoding='utf-8-sig') as f:
        return f.read().replace('\r\n', '\n').replace('\r', '\n')


def table_sha(text):
    return hashlib.sha256(text.encode('utf-8')).hexdigest()


# ---------------------------------------------------------------- table syntax

def split_top(s, sep):
    """Split by sep outside () and []."""
    out, cur, depth, i = [], '', 0, 0
    while i < len(s):
        c = s[i]
        if c in '([':
            depth += 1
        elif c in ')]':
            depth -= 1
        if depth == 0 and s.startswith(sep, i):
            out.append(cur.strip())
            cur = ''
            i += len(sep)
            continue
        cur += c
        i += 1
    out.append(cur.strip())
    return [x for x in out if x]


def spec(s):
    """'Name [SA1/SA2] (note)' -> (name, [SA], [notes]); brackets inside notes stay in the note."""
    name, sas, notes, depth, buf, kind = '', [], [], 0, '', ''
    for c in s:
        if depth == 0 and c in '([':
            depth, buf, kind = 1, '', c
            continue
        if depth > 0:
            if c in '([':
                depth += 1
            elif c in ')]':
                depth -= 1
                if depth == 0:
                    if kind == '[':
                        sas += [x.strip() for x in buf.split('/') if x.strip()]
                    else:
                        notes.append(buf.strip())
                    continue
            buf += c
            continue
        name += c
    return re.sub(r'\s+', ' ', name).strip(), sas, notes


def parse(text):
    """Table text -> dict(main={num: section}, jewels={grade: raw}, epic=raw, pre=[block], problems=[...])."""
    res = dict(main={}, jewels={}, epic='', pre=[], problems=[])
    sec, mode, block = None, None, None
    for n, raw in enumerate(text.split('\n'), 1):
        line = raw.rstrip()
        s = line.strip()
        if not s or set(s) == {'='}:
            continue
        m = re.match(r'^(\d\d)\. (.+)$', s)
        if m:
            num = int(m.group(1))
            mode, block = None, None
            if num == 0:
                sec = dict(num=0)
            elif num <= 31:
                names = [x.strip() for x in m.group(2).split(' / ')]
                sec = dict(num=num, title=m.group(2), second=names[0], third=names[1] if len(names) > 1 else '', armor={}, weapons={},
                           sa='', ls='', line=n)
                res['main'][num] = sec
            else:
                sec = dict(num=num, title=m.group(2))
            continue
        if re.fullmatch(r'[А-ЯЁ0-9 ()–.-]+', s) and not s.startswith('-'):
            sec, mode, block = None, None, None  # an unnumbered header ("БАЗОВЫЕ И 1-Е ПРОФЕССИИ")
            continue
        if sec is None:
            res['problems'].append('line %d outside a section: %s' % (n, s))
            continue
        if sec['num'] == 0:
            m = re.match(r'^- (NG|D|C|B|A|S): (.*)$', s)
            if m:
                res['jewels'][GRADE_TOKEN[m.group(1)]] = (n, m.group(2))
                continue
            m = re.match(r'^- Эпик[^:]*: (.*)$', s)
            if m:
                res['epic'] = (n, m.group(1))
                continue
            if s.startswith('('):
                continue
            res['problems'].append('line %d (section 00) not understood: %s' % (n, s))
            continue
        if sec['num'] > 31:
            m = re.match(r'^- ([^(:]+?)\s*(\(.*\))?:$', s)
            if m:
                block = dict(num=sec['num'], names=[x.strip() for x in m.group(1).split('&')], armor={}, weapons={}, line=n)
                res['pre'].append(block)
                continue
            m = re.match(r'^(Броня|Оружие) (NG|D|C|B|A|S): (.*)$', s)
            if m and block is not None:
                block['armor' if m.group(1) == 'Броня' else 'weapons'][GRADE_TOKEN[m.group(2)]] = (n, m.group(3))
                continue
            res['problems'].append('line %d (section %02d) not understood: %s' % (n, sec['num'], s))
            continue
        if s == 'Броня:':
            mode = 'armor'
            continue
        if s == 'Оружие:':
            mode = 'weapons'
            continue
        m = re.match(r'^- (NG|D|C|B|A|S): (.*)$', s)
        if m and mode:
            sec[mode][GRADE_TOKEN[m.group(1)]] = (n, m.group(2))
            continue
        m = re.match(r'^Лучший (СА|LS): (.*)$', s)
        if m:
            sec['sa' if m.group(1) == 'СА' else 'ls'] = (n, m.group(2))
            continue
        if s.startswith('(') and s.endswith(')'):
            continue  # a note under the header
        res['problems'].append('line %d (section %02d) not understood: %s' % (n, sec['num'], s))
    return res


# ---------------------------------------------------------------- datapack and KB lookups

def armor_roots(name):
    """Brand roots of an armor piece name: 'Blue Wolf Gloves - Robe' -> {'blue wolf'}, 'Gauntlets of Nightmare' -> {'nightmare'},
    'Dark Crystal Leather Armor' -> {'dark crystal leather', 'dark crystal'}; a bare slot noun ('Helmet') -> empty."""
    n = re.sub(r'\s+-\s+(Heavy Armor|Light Armor|Robe)$', '', name).strip()
    if ' of ' in n:
        return {norm(n.rsplit(' of ', 1)[1])}
    w = n.split()
    if len(w) < 2:
        return set()
    stem = ' '.join(w[:-1])
    roots = {norm(stem)}
    for t in (' leather', ' plate', ' padded', ' silk'):
        if norm(stem).endswith(t) and len(norm(stem).split()) > 1:
            roots.add(norm(stem)[:-len(t)])
    return roots


def set_roots(s, items):
    """Roots naming a set: the chest's roots and the roots of two or more parts ('Leather Helmet' of the Devotion set does not name it)."""
    count = {}
    for pid in s['parts'].values():
        for r in armor_roots(items.get(pid, {}).get('name', '')):
            count[r] = count.get(r, 0) + 1
    return armor_roots(items.get(s['parts'].get('chest'), {}).get('name', '')) | {r for r, c in count.items() if c > 1}


def read_sets(pack, items, gear, problems):
    out = {}
    for n in sorted(x for x in pack.namelist() if re.match(r'^(.*/)?stats/armorsets/[^/]+\.xml$', x)):
        for s in ET.fromstring(pack.read(n)).findall('set'):
            sid = int(s.get('id'))
            parts, shield = {}, 0
            for c in s:
                if c.tag in SLOTS:
                    parts[c.tag] = int(c.get('id'))
                elif c.tag == 'shield':
                    shield = int(c.get('id'))
            chest = parts.get('chest')
            g = gear.get(chest)
            it = items.get(chest, {})
            if g is not None:
                grade, atype = g['grade'], g['atype']
            else:
                grade, atype = it.get('grade', ''), it.get('sub') or ''
                problems.append('set %d: chest %s not in gear.json (grade / type from items.json)' % (sid, chest))
            if atype not in TYPE_WORDS or grade not in GRADES:
                raise TableError('set %d: chest %s has no armor type / grade' % (sid, chest))
            out[sid] = dict(name=it.get('name', str(chest)), grade=grade, type=atype, parts=parts, shield=shield)
    return out


def families(sets, items):
    """Sets of one grade joined by a shared part or a shared name root (transitively)."""
    parent = {k: k for k in sets}

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    roots = {k: set_roots(s, items) for k, s in sets.items()}
    keys = sorted(sets)
    for i, a in enumerate(keys):
        for b in keys[i + 1:]:
            if sets[a]['grade'] != sets[b]['grade']:
                continue
            if set(sets[a]['parts'].values()) & set(sets[b]['parts'].values()) or roots[a] & roots[b]:
                parent[find(a)] = find(b)
    fam = {}
    for k in keys:
        fam.setdefault(find(k), []).append(k)
    return [sorted(v) for v in fam.values()], roots


def piece_types(sets, items, fams):
    """A piece is typed only when a set of another type in its family has its own part in the same slot (lead 08.12: Mithril Gloves
    2450 stay free - the heavy Mithril set has no gloves)."""
    fam_of = {k: f for f in fams for k in f}
    in_sets = {}
    for k, s in sets.items():
        for slot, pid in s['parts'].items():
            if slot in TYPED_SLOTS:
                in_sets.setdefault((pid, slot), set()).add(k)
    out = {}
    for (pid, slot), ks in sorted(in_sets.items()):
        types = {sets[k]['type'] for k in ks}
        if len(types) != 1:
            continue  # a shared part (Blue Wolf helmet): free for every type
        t = next(iter(types))
        rival = any(sets[x]['type'] != t and sets[x]['parts'].get(slot) not in (None, pid) for k in ks for x in fam_of[k])
        if rival and armor_roots(items.get(pid, {}).get('name', '')):
            out[pid] = t
    return out


def class_list(pack):
    n = next((x for x in pack.namelist() if re.match(r'^(.*/)?stats/players/classList\.xml$', x)), None)
    if n is None:
        return {}
    out = {}
    for c in ET.fromstring(pack.read(n)).iter('class'):
        out[int(c.get('classId'))] = dict(name=c.get('name'), parent=int(c.get('parentClassId') or -1))
    return out


def item_skills(pack):
    """'item skill: <name>' (normalized) -> [(id, active)]."""
    out = {}
    for n in pack.namelist():
        if not re.match(r'^(.*/)?stats/skills/[^/]+\.xml$', n):
            continue
        for sk in ET.fromstring(pack.read(n)).iter('skill'):
            name = sk.get('name') or ''
            if not name.startswith('Item Skill'):
                continue
            op = sk.find('operateType')
            out.setdefault(norm(name), []).append((int(sk.get('id')), op is not None and (op.text or '').startswith('A')))
    return out


# ---------------------------------------------------------------- resolvers

class Resolver:
    def __init__(self, items, gear, sets, problems, sa_bases):
        self.items, self.gear, self.sets, self.problems, self.sa_bases = items, gear, sets, problems, sa_bases
        self.aliases_used = {}
        self.expanded = []
        self.by_name = {}
        for i, d in items.items():
            self.by_name.setdefault(norm(d.get('name') or ''), []).append(i)
        self.duals = {}
        for i, d in items.items():
            nm = d.get('name') or ''
            if d.get('type') == 'Weapon' and '*' in nm and ' - ' not in nm and not nm.startswith('Shadow Item'):
                self.duals.setdefault(tuple(sorted(norm(x) for x in nm.split('*'))), []).append(i)
        self.sa_names = {}
        for d in items.values():
            nm = d.get('name') or ''
            if d.get('type') == 'Weapon' and ' - ' in nm:
                sa = nm.split(' - ', 1)[1]
                self.sa_names[norm(sa)] = sa
        self.set_keys = self._set_keys()
        self.loose = self._loose_sets()

    def alias(self, key):
        if key in ALIASES:
            self.aliases_used[key] = ALIASES[key]
            return ALIASES[key]
        return key

    def prefer_gear(self, ids):
        """Same-name items: those in gear.json, then the tradeable ones (1296 Gladius, 1303 Lance are not), then the SA bases of
        special_abilities.json (212 Dasparion's Staff, not 4903-4905)."""
        ids = [i for i in ids if i in self.gear] or list(ids)
        if len(ids) > 1:
            ids = [i for i in ids if self.items[i].get('trade')] or ids
        if len(ids) > 1:
            ids = [i for i in ids if i in self.sa_bases] or ids
        return sorted(ids)

    # -- sets
    def _set_keys(self):
        keys = {}

        def add(k, sid):
            keys.setdefault(norm(k), set()).add(sid)

        for sid, s in self.sets.items():
            chest = self.items.get(s['parts']['chest'], {}).get('name', '')
            add(chest + ' set', sid)
            if ' of ' in chest:
                add(chest.rsplit(' of ', 1)[1] + ' set', sid)
            elif len(chest.split()) > 1:
                add(chest.rsplit(' ', 1)[0] + ' set', sid)
            for r in set_roots(s, self.items):
                add(r + ' set', sid)
                for tw in TYPE_WORDS[s['type']]:
                    add(r + ' ' + tw + ' set', sid)
                if s['type'] == 'MAGIC':
                    add('robe of ' + r + ' set', sid)
        return {k: v for k, v in keys.items()}

    def _loose_sets(self):
        """Chest + legs outside the bonus sets, keyed '<stem> set' and '<chest> set': (chest, legs or 0, type, grade)."""
        in_set = {pid for s in self.sets.values() for pid in s['parts'].values()}
        out = {}
        for g in self.gear.values():
            if g['slot'] != 'chest' or g['id'] in in_set or g.get('coupon') or g.get('sealed'):
                continue
            legs = 0
            if not g.get('full'):
                stem = norm(g['name'].rsplit(' ', 1)[0])
                lst = [x for x in self.gear.values() if x['slot'] == 'legs' and x['grade'] == g['grade'] and x['atype'] == g['atype']
                       and x['id'] not in in_set and not x.get('coupon') and norm(x['name'].rsplit(' ', 1)[0]) == stem]
                lst.sort(key=lambda x: (-x['pdef'], x['id']))
                legs = lst[0]['id'] if lst else 0
            v = (g['id'], legs, g['atype'], g['grade'])
            out.setdefault(norm(g['name'] + ' set'), []).append(v)
            if ' of ' not in g['name'] and len(g['name'].split()) > 1:
                out.setdefault(norm(g['name'].rsplit(' ', 1)[0] + ' set'), []).append(v)
        return out

    def armor(self, name, ctx_type):
        """Table armor name -> dict(set, parts, type, grade) or None; ctx_type picks between loose sets of one name."""
        key = norm(name)
        tries = [key] if key.endswith(' set') else [key, key + ' set']
        for k in tries:
            k = self.alias(k)
            ids = self.set_keys.get(k)
            if ids and len(ids) == 1:
                sid = next(iter(ids))
                s = self.sets[sid]
                return dict(set=sid, parts=[s['parts'][x] for x in SLOTS if x in s['parts']], type=s['type'], grade=s['grade'])
        for k in tries:
            k = self.alias(k)
            c = self.loose.get(k)
            if not c:
                continue
            if len(c) > 1 and ctx_type:
                c = [x for x in c if x[2] == ctx_type] or c
            if len(c) > 1:
                two = [x for x in c if x[1]]
                c = two if len(two) == 1 else c
            if len(c) == 1:
                ch, lg, t, gr = c[0]
                if len(self.loose.get(k)) > 1:
                    self.expanded.append('armor "%s": %d chests of this name, took %s by the line type %s' % (name, len(self.loose[k]), self.items[ch]['name'], ctx_type))
                return dict(set=0, parts=[ch] + ([lg] if lg else []), type=t, grade=gr)
        return None

    # -- weapons and jewels
    def weapon(self, name):
        key = self.alias(norm(name))
        if '*' in key:
            comps = tuple(sorted(self.alias(x) for x in key.split('*')))
            ids = self.duals.get(comps)
            return self.prefer_gear(ids) if ids else None
        ids = [i for i in self.by_name.get(key, []) if self.items[i].get('type') == 'Weapon']
        return self.prefer_gear(ids) if ids else None

    def jewel(self, name):
        key = self.alias(norm(name))
        bodyparts = ('neck', 'rear;lear', 'rfinger;lfinger')
        ids = [i for i in self.by_name.get(key, []) if self.items[i].get('bodypart') in bodyparts]
        if ids:
            return self.prefer_gear(ids)
        if key.endswith(' set'):
            root = key[:-4]
            out = []
            for word in JEWEL_SLOTS.values():
                for cand in (root + ' ' + word.lower(), word.lower() + ' of ' + root):
                    got = [i for i in self.by_name.get(cand, []) if self.items[i].get('bodypart') in bodyparts]
                    if got:
                        out += self.prefer_gear(got)
                        break
            return out or None
        return None

    def sa(self, name):
        n = norm(name)
        if n in SA_ALIASES:
            self.aliases_used['SA ' + n] = SA_ALIASES[n]
            return SA_ALIASES[n]
        return self.sa_names.get(n)

    def alts(self, alts, fn, what):
        """Resolve equal alternatives; an unresolved one borrows the tail of the last ('Deadman's / Ghoul's / Demon's Staff') or the head
        of the first ('Adamantite Necklace / Earring / Ring', 'Sword of Limit / Nightmare')."""
        out = []
        for a in alts:
            got = fn(a)
            if got is None:
                last, first = alts[-1].split(), alts[0].split()
                for k in range(1, max(len(last), len(first))):
                    for cand in ([a + ' ' + ' '.join(last[-k:])] if k < len(last) else []) + ([' '.join(first[:k]) + ' ' + a] if k < len(first) else []):
                        got = fn(cand)
                        if got is not None:
                            self.expanded.append('%s "%s" -> "%s"' % (what, a, cand))
                            break
                    if got is not None:
                        break
            out.append((a, got))
        return out


# ---------------------------------------------------------------- builders

def calling_of(notes):
    for x in notes:
        k = x.strip().lower()
        if k in CALLING:
            return k
    return None


def pick_calling(text, cls_name):
    """Sections 32-40: keep the variants of this 2nd profession. 'a -> b (X) | c (Y)': the label closes its branch part, what follows the
    label in the same branch is common; without '|' a label marks one of the equal alternatives."""
    branches = split_top(text, '|')
    out = []
    for br in branches:
        chain = split_top(br, '->')
        k, lab = -1, None
        for i, el in enumerate(chain):
            for alt in split_top(el, ' / '):
                c = calling_of(spec(alt)[2])
                if c:
                    k, lab = i, c
        if len(branches) > 1 and lab is not None:
            if cls_name in CALLING[lab]:
                out += chain[:k + 1]
            out += chain[k + 1:]
            continue
        for el in chain:
            keep = [alt for alt in split_top(el, ' / ') if calling_of(spec(alt)[2]) is None or cls_name in CALLING[calling_of(spec(alt)[2])]]
            if keep:
                out.append(' / '.join(keep))
    return out


def build_armor(chain, res, where, grade, fatal):
    """Variants of one grade line; equal alternatives ' / ' become consecutive entries. 'Light/Heavy (нежелательно)' is kept as a
    placeholder: no set, no parts, no type, the grade of the line, off."""
    out, ctx = [], ''
    for el in chain:
        for alt in split_top(el, ' / '):
            name, _, notes = spec(alt)
            off = any('нежелательно' in x for x in notes)
            if re.fullmatch(r'(?i)(light|heavy|robe)(/(light|heavy|robe))+', name):
                out.append(dict(name=name, set=0, parts=[], type='', grade=grade, off=True))
                continue
            got = res.armor(name, ctx)
            if got is None:
                fatal.append('%s: armor "%s" not recognized' % (where, name))
                continue
            ctx = ctx or got['type']
            out.append(dict(name=name, set=got['set'], parts=got['parts'], type=got['type'], grade=got['grade'], off=off))
    return out


def build_weapons(chain, res, where, problems):
    out, extra = [], []
    for el in chain:
        alts = split_top(el, ' / ')
        specs = [spec(a) for a in alts]
        for _, _, notes in specs:
            for x in notes:
                if x.startswith('плюс '):
                    for part in x[5:].split(' и '):
                        part = re.sub(r'\s+[а-яё][^\[\]]*$', '', part.strip())
                        extra.append(part)
        out += variant(specs, res, where, problems)
    for part in extra:
        out += variant([spec(a) for a in split_top(part, ' / ')], res, where + ' (плюс)', problems)
    return out


def variant(specs, res, where, problems):
    names = [s[0] for s in specs]
    sas = []
    for s in specs:
        for x in s[1]:
            if x not in sas:
                sas.append(x)
    given = {tuple(s[1]) for s in specs if s[1]}
    if len(given) > 1:
        problems.append('%s: equal weapons %s have different SA %s, the variant keeps all of them' % (where, names, sorted(given)))
    ids = []
    for a, got in res.alts(names, res.weapon, 'weapon'):
        if got is None:
            problems.append('%s: weapon "%s" not found' % (where, a))
            continue
        ids += [i for i in got if i not in ids]
    sa_out = []
    for x in sas:
        c = res.sa(x)
        if c is None:
            problems.append('%s: SA "%s" unknown' % (where, x))
            continue
        sa_out.append(c)
        for i in ids:
            base = res.items[i]['name']
            if not res.by_name.get(norm(base + ' - ' + c)):
                problems.append('%s: no "%s - %s" in items.json' % (where, base, c))
    if not ids:
        return []
    return [dict(ids=ids, sa=sa_out)]


def build_sa(raw, res, where, problems):
    out = []
    for el in split_top(raw, '->'):
        for alt in split_top(el, ' / '):
            name = spec(alt)[0]
            if not latin(name):
                problems.append('%s: "%s" is a note, no SA' % (where, alt))
                continue
            c = res.sa(name)
            if c is None:
                problems.append('%s: SA "%s" unknown' % (where, name))
                continue
            if c not in out:
                out.append(c)
    return out


def build_ls(raw, skills, where, problems):
    out = []
    for el in split_top(raw, '->'):
        el = re.sub(r'^Item Skill:\s*', '', el.strip())
        for alt in split_top(el, ' / '):
            name = re.sub(r'^Item Skill:\s*', '', spec(alt)[0]).strip()
            cands = skills.get(norm('Item Skill: ' + name), [])
            act = [i for i, a in sorted(cands) if a]
            sid = act[0] if act else (sorted(cands)[0][0] if cands else 0)
            if not sid:
                problems.append('%s: LS "%s" has no "Item Skill: %s" in the datapack' % (where, name, name))
            out.append(dict(name=name, skill=sid))
    return out


def build(text, items, gear, pack, professions, sa_bases=frozenset()):
    """-> (sections dict, problems list, report dict). Raises TableError when a set or a class of the sections 01-31 is not recognized.
    sa_bases: weapon ids the blacksmith bestows an SA on (special_abilities.json "bestow"[].weapon)."""
    problems, fatal = [], []
    sets = read_sets(pack, items, gear, problems)
    if not sets:
        raise TableError('no stats/armorsets/*.xml in the datapack')
    fams, roots = families(sets, items)
    ptype = piece_types(sets, items, fams)
    t = parse(text)
    problems += t['problems']
    res = Resolver(items, gear, sets, problems, set(sa_bases))
    skills = item_skills(pack)
    classes = class_list(pack)
    by_prof = {norm(v): int(k) for k, v in professions.items()}
    plan = {}
    for num, sec in sorted(t['main'].items()):
        cid = by_prof.get(norm(sec['second']))
        if cid is None:
            fatal.append('section %02d: "%s" is not a 2nd profession of _meta.professions' % (num, sec['second']))
            continue
        where = '%02d %s' % (num, professions[str(cid)])
        grades = {}
        for g in GRADES:
            a = sec['armor'].get(g)
            w = sec['weapons'].get(g)
            grades[g] = dict(
                armor=build_armor(split_top(a[1], '->'), res, '%s %s armor (line %d)' % (where, g, a[0]), g, fatal) if a else [],
                weapons=build_weapons(split_top(w[1], '->'), res, '%s %s weapons (line %d)' % (where, g, w[0]), problems) if w else [])
        sa = build_sa(sec['sa'][1], res, '%s SA (line %d)' % (where, sec['sa'][0]), problems) if sec['sa'] else []
        ls = build_ls(sec['ls'][1], skills, '%s LS (line %d)' % (where, sec['ls'][0]), problems) if sec['ls'] else []
        if not sec['sa'] or not sec['ls']:
            problems.append('%s: no "Лучший СА" / "Лучший LS" line' % where)
        plan[str(cid)] = dict(name=professions[str(cid)], grades=grades, pre={}, sa=sa, ls=ls)
    missing = sorted(set(professions) - set(plan), key=int)
    for cid in missing:
        fatal.append('profession %s (%s) has no section 01-31' % (cid, professions[cid]))
    # Sections 32-40: the 1st profession blocks -> their 2nd professions.
    by_class = {norm(v['name']): k for k, v in classes.items()}
    if not classes:
        problems.append('no stats/players/classList.xml: "pre" comes from the 2nd profession sections')
    block_of = {}
    for b in t['pre']:
        for nm in b['names']:
            key = norm(nm)
            if key in CLASS_ALIASES:
                res.aliases_used['class ' + key] = CLASS_ALIASES[key]
                key = CLASS_ALIASES[key]
            first = by_class.get(key)
            if first is None:
                problems.append('line %d: 1st profession "%s" not in classList.xml' % (b['line'], nm))
                continue
            block_of[first] = b
    pre_of = {}
    for cid in plan:
        # The nearest ancestor with a block (classList.xml gives Bladedancer the parent 33 Shillien Knight, then 32 Palus Knight).
        c, seen = classes.get(int(cid), {}).get('parent', -1), set()
        while c >= 0 and c not in seen:
            seen.add(c)
            if c in block_of:
                pre_of[cid] = block_of[c]
                break
            c = classes.get(c, {}).get('parent', -1)
    filled = []
    for cid, p in plan.items():
        b = pre_of.get(cid)
        if b is None:
            problems.append('%s %s: no block in the sections 32-40, "pre" = its own NG / D' % (cid, p['name']))
        for g in ('NONE', 'D'):
            where = 'pre %s %s' % (p['name'], g)
            a = b['armor'].get(g) if b else None
            w = b['weapons'].get(g) if b else None
            p['pre'][g] = dict(
                armor=build_armor(pick_calling(a[1], p['name']), res, '%s armor (line %d)' % (where, a[0]), g, problems) if a else p['grades'][g]['armor'],
                weapons=build_weapons(pick_calling(w[1], p['name']), res, '%s weapons (line %d)' % (where, w[0]), problems) if w else p['grades'][g]['weapons'])
        # A grade the 2nd profession section does not list (NG / D of the late-start sections) takes the 1st profession plan.
        for g in ('NONE', 'D'):
            for part in ('armor', 'weapons'):
                if not p['grades'][g][part] and p['pre'][g][part]:
                    p['grades'][g][part] = p['pre'][g][part]
                    filled.append('%s %s %s' % (p['name'], g, part))
    # Section 00.
    jewels = {}
    for g in GRADES:
        if g not in t['jewels']:
            problems.append('section 00: no jewels of grade %s' % g)
            continue
        n, raw = t['jewels'][g]
        jewels[g] = []
        for el in split_top(raw, '->'):
            ids = []
            for part in split_top(el, ' + '):
                for a, got in res.alts([spec(x)[0] for x in split_top(part, ' / ')], res.jewel, 'jewel'):
                    if got is None:
                        problems.append('00 %s jewels (line %d): "%s" not found' % (g, n, a))
                        continue
                    ids += [i for i in got if i not in ids]
            if ids:
                jewels[g].append(ids)
    epic = []
    if t['epic']:
        n, raw = t['epic']
        for el in split_top(raw, '->'):
            got = res.jewel(spec(el)[0])
            if got is None:
                problems.append('00 epic (line %d): "%s" not found' % (n, el))
                continue
            epic += [i for i in got if i not in epic]
    else:
        problems.append('section 00: no epic line')
    if fatal:
        raise TableError('\n'.join(fatal))
    out = dict(sets={str(k): v for k, v in sorted(sets.items())}, piece_type={str(k): v for k, v in sorted(ptype.items())},
               class_plan={k: plan[k] for k in sorted(plan, key=int)}, jewels_common=jewels, epic_order=epic)
    report = dict(families=[[(k, sets[k]['grade'], sets[k]['type'], sets[k]['name']) for k in f] for f in fams if len(f) > 1],
                  aliases=dict(res.aliases_used), expanded=list(dict.fromkeys(res.expanded)), filled=filled)
    return out, problems, report
