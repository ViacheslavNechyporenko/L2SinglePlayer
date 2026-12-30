#!/usr/bin/env python3
"""Skill icons for the page "Buffer" (ADR-1004): the icons of the buffs of the buffer's catalog out of the client's Icon.utx.

    python kb/tools/gen_skill_icons.py --datapack kb/source/datapack.zip --client client --out src/aibots/web/icons

The catalog is read from src/aibots/AiBufferStock.java (CATEGORIES), the icon name of a skill - from the datapack's skill XML
(<icon>icon.skill1204</icon>); writes <out>/<icon name>.png (32 x 32) beside the item icons - the page gets the names from the server
(Skill.getIcon). Run once on a machine with the client, as gen_item_icons.py, whose reader of the package it uses. Deterministic.
Only the standard library.
"""
import argparse
import os
import re
import struct
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_item_icons as g  # noqa: E402


def catalog(source):
    """The skill ids of AiBufferStock.CATEGORIES."""
    text = open(source, encoding='utf-8').read()
    start = text.index('CATEGORIES = List.of(')
    block = text[start:text.index(';', start)]
    return sorted({int(n) for lst in re.findall(r'List\.of\(([\d,\s]+)\)', block) for n in lst.split(',')})


def icon_names(datapack, wanted):
    """{skill id: icon name without "icon."} of the datapack's skill XML files."""
    out = {}
    skill = re.compile(r'<skill\s+id="(\d+)"[^>]*>(.*?)</skill>', re.S)
    icon = re.compile(r'<icon>([^<]+)</icon>')
    with zipfile.ZipFile(datapack) as z:
        for n in sorted(z.namelist()):
            if '/stats/skills/' not in '/' + n or not n.endswith('.xml'):
                continue
            for m in skill.finditer(z.read(n).decode('utf-8', 'replace')):
                i = int(m.group(1))
                if i in wanted:
                    found = icon.search(m.group(2))
                    if found:
                        out[i] = found.group(1).strip().split('.')[-1]
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--source', default=os.path.join('src', 'aibots', 'AiBufferStock.java'))
    ap.add_argument('--datapack', default=os.path.join('kb', 'source', 'datapack.zip'))
    ap.add_argument('--client', default='client')
    ap.add_argument('--out', default=os.path.join('src', 'aibots', 'web', 'icons'))
    a = ap.parse_args()

    wanted = set(catalog(a.source))
    icons = icon_names(a.datapack, wanted)
    dec = g.utx_load(os.path.join(a.client, 'systextures', 'Icon.utx'))
    names, exports = g.utx_tables(dec)
    os.makedirs(a.out, exist_ok=True)
    done, problems = set(), []
    for skill_id in sorted(wanted):
        name = icons.get(skill_id)
        if not name:
            problems.append('%d: no icon in the datapack' % skill_id)
            continue
        key = name.lower()
        if key in done:
            continue
        if key not in exports:
            problems.append('%d: %s is not in Icon.utx' % (skill_id, name))
            continue
        off, size = exports[key]
        try:
            props, pos = g.texture_props(dec, names, off, off + size)
            data, w, h = g.first_mip(dec, pos, off + size)
            fmt = props.get('Format', g.FORMAT_DXT1)
            need = {g.FORMAT_DXT1: w * h // 2, g.FORMAT_DXT3: w * h, g.FORMAT_DXT5: w * h, g.FORMAT_RGBA8: w * h * 4}.get(fmt)
            if need != len(data):
                raise ValueError('format %s, %d x %d, %d bytes' % (fmt, w, h, len(data)))
            with open(os.path.join(a.out, key + '.png'), 'wb') as f:
                f.write(g.png(g.decode(data, w, h, fmt)))
            done.add(key)
        except (ValueError, IndexError, struct.error) as e:
            problems.append('%d: %s - %s' % (skill_id, name, e))
    for p in problems:
        print('  ' + p)
    print('SKILL ICONS DONE skills=%d files=%d problems=%d' % (len(wanted), len(done), len(problems)))
    return 0 if done and not problems else 1


if __name__ == '__main__':
    sys.exit(main())
