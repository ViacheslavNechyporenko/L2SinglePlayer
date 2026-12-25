#!/usr/bin/env python3
"""Item icons for the pages: every item of the datapack (the page "Rating", ADR-0110) out of the client's Icon.utx, and the index of the
D-S pieces of kb/gear.json (the crystal list page, ADR-0103).

    python kb/tools/gen_item_icons.py --kb kb --datapack kb/source/datapack.zip --client client --out src/aibots/web/icons

Writes <out>/<icon name>.png (32 x 32, one file per distinct icon of all the items) and <out>/index.json
({"format": 1, "icons": {"<item id>": "<icon name>"}}) - only the D-S pieces; the "Rating" gets the icon names from the server.
Run once on a machine with the client; the result lies in the project and step 09 copies it to the server with the pages
(src\\aibots\\web -> server\\game\\data\\aibots\\map) - no client is needed there. Deterministic: the same inputs give the same bytes.
Only the standard library.
"""
import argparse
import json
import os
import re
import struct
import sys
import zipfile
import zlib

UTX_HEADER = 28  # UTF-16 "Lineage2Ver121"
GRADES = ('D', 'C', 'B', 'A', 'S')
FORMAT_DXT1, FORMAT_RGBA8, FORMAT_DXT3, FORMAT_DXT5 = 3, 5, 7, 8


def utx_load(path):
    data = open(path, 'rb').read()
    key = data[UTX_HEADER] ^ 0xC1  # the decoded stream starts with the UE signature C1 83 2A 9E
    dec = bytes(b ^ key for b in data[UTX_HEADER:])
    if struct.unpack_from('<I', dec, 0)[0] != 0x9E2A83C1:
        raise ValueError('not a UE package after XOR: ' + path)
    return dec


def cint(d, pos):
    b0 = d[pos]
    pos += 1
    neg = b0 & 0x80
    val = b0 & 0x3F
    if b0 & 0x40:
        shift = 6
        while True:
            b = d[pos]
            pos += 1
            val |= (b & 0x7F) << shift
            if not b & 0x80:
                break
            shift += 7
    return (-val if neg else val), pos


def utx_tables(dec):
    """-> (names, {export name lower: (offset, size)})"""
    ncnt, noff, ecnt, eoff = struct.unpack_from('<4I', dec, 12)
    names = []
    pos = noff
    for _ in range(ncnt):
        ln = dec[pos]
        pos += 1
        names.append(dec[pos:pos + ln - 1].decode('latin-1'))
        pos += ln + 4
    exports = {}
    pos = eoff
    for _ in range(ecnt):
        _, pos = cint(dec, pos)
        _, pos = cint(dec, pos)
        pos += 4
        nm, pos = cint(dec, pos)
        pos += 4
        sz, pos = cint(dec, pos)
        off = 0
        if sz > 0:
            off, pos = cint(dec, pos)
        exports.setdefault(names[nm].lower(), (off, sz))
    return names, exports


def texture_props(dec, names, off, end):
    """The tagged properties of a texture export. -> ({name: int value of byte / int properties}, position after "None")"""
    out = {}
    pos = off
    while pos < end:
        idx, pos = cint(dec, pos)
        if not 0 <= idx < len(names):
            raise ValueError('property name index out of the name table')
        name = names[idx]
        if name == 'None':
            return out, pos
        info = dec[pos]
        pos += 1
        kind = info & 0x0F
        if kind == 10:  # a struct: its name first
            _, pos = cint(dec, pos)
        code = (info >> 4) & 7
        if code == 5:
            size = dec[pos]
            pos += 1
        elif code == 6:
            size = struct.unpack_from('<H', dec, pos)[0]
            pos += 2
        elif code == 7:
            size = struct.unpack_from('<I', dec, pos)[0]
            pos += 4
        else:
            size = (1, 2, 4, 12, 16)[code]
        if (info & 0x80) and kind != 3:  # an array element: its index
            b = dec[pos]
            pos += 1 if b < 0x80 else (2 if b < 0xC0 else 4)
        if kind == 3:  # a bool lives in the array bit, no bytes
            continue
        if kind == 1 and size == 1:
            out[name] = dec[pos]
        elif kind == 2 and size == 4:
            out[name] = struct.unpack_from('<i', dec, pos)[0]
        pos += size
    raise ValueError('no end of the properties')


def first_mip(dec, pos, end):
    """
    The first (largest) mip of an icon. After the properties the client's package holds: 4 bytes of its own, the mip count (1 byte), the offset of
    the mip's end (4), the compact size, the data, USize (4), VSize (4), UBits (1), VBits (1); with one mip the export ends there.
    """
    pos += 4
    count = dec[pos]
    if count < 1:
        raise ValueError('no mips')
    pos += 5
    size, pos = cint(dec, pos)
    if size <= 0 or pos + size + 10 > end or (count == 1 and pos + size + 10 != end):
        raise ValueError('the mip does not fit its export')
    w, h = struct.unpack_from('<II', dec, pos + size)
    return dec[pos:pos + size], w, h


def rgb565(c):
    r, g, b = (c >> 11) & 31, (c >> 5) & 63, c & 31
    return (r << 3) | (r >> 2), (g << 2) | (g >> 4), (b << 3) | (b >> 2)


def color_block(block, opaque):
    c0, c1, bits = struct.unpack_from('<HHI', block, 0)
    p0, p1 = rgb565(c0), rgb565(c1)
    if opaque or c0 > c1:
        table = [p0 + (255,), p1 + (255,), tuple((2 * a + b) // 3 for a, b in zip(p0, p1)) + (255,), tuple((a + 2 * b) // 3 for a, b in zip(p0, p1)) + (255,)]
    else:
        table = [p0 + (255,), p1 + (255,), tuple((a + b) // 2 for a, b in zip(p0, p1)) + (255,), (0, 0, 0, 0)]
    return [table[(bits >> (2 * i)) & 3] for i in range(16)]


def decode(data, w, h, fmt):
    """-> rows of RGBA bytes"""
    px = [[(0, 0, 0, 0)] * w for _ in range(h)]
    if fmt == FORMAT_RGBA8:
        for y in range(h):
            for x in range(w):
                b, g, r, a = data[(y * w + x) * 4:(y * w + x) * 4 + 4]
                px[y][x] = (r, g, b, a)
        return px
    step = 8 if fmt == FORMAT_DXT1 else 16
    pos = 0
    for by in range(0, h, 4):
        for bx in range(0, w, 4):
            block = data[pos:pos + step]
            pos += step
            if fmt == FORMAT_DXT1:
                cells = color_block(block, False)
            else:
                cells = color_block(block[8:], True)
                if fmt == FORMAT_DXT3:
                    bits = struct.unpack_from('<Q', block, 0)[0]
                    alpha = [((bits >> (4 * i)) & 15) * 17 for i in range(16)]
                else:
                    a0, a1 = block[0], block[1]
                    bits = int.from_bytes(block[2:8], 'little')
                    if a0 > a1:
                        ramp = [a0, a1] + [((7 - i) * a0 + i * a1) // 7 for i in range(1, 7)]
                    else:
                        ramp = [a0, a1] + [((5 - i) * a0 + i * a1) // 5 for i in range(1, 5)] + [0, 255]
                    alpha = [ramp[(bits >> (3 * i)) & 7] for i in range(16)]
                cells = [c[:3] + (a,) for c, a in zip(cells, alpha)]
            for i, c in enumerate(cells):
                y, x = by + i // 4, bx + i % 4
                if y < h and x < w:
                    px[y][x] = c
    return px


def png(px):
    h, w = len(px), len(px[0])
    raw = b''.join(b'\x00' + bytes(v for c in row for v in c) for row in px)

    def chunk(tag, body):
        return struct.pack('>I', len(body)) + tag + body + struct.pack('>I', zlib.crc32(tag + body) & 0xFFFFFFFF)

    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b'')


def icon_names(datapack):
    """{item id: icon name without "icon."} of the datapack's item XML files."""
    out = {}
    item = re.compile(r'<item\s+id="(\d+)"[^>]*>(.*?)</item>', re.S)
    icon = re.compile(r'<set\s+name="icon"\s+val="([^"]+)"')
    with zipfile.ZipFile(datapack) as z:
        for n in sorted(z.namelist()):
            if '/stats/items/' not in '/' + n or not n.endswith('.xml'):
                continue
            for m in item.finditer(z.read(n).decode('utf-8', 'replace')):
                i = int(m.group(1))
                found = icon.search(m.group(2))
                if found:
                    out[i] = found.group(1).split('.')[-1]
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--kb', default='kb')
    ap.add_argument('--datapack', default=os.path.join('kb', 'source', 'datapack.zip'))
    ap.add_argument('--client', default='client')
    ap.add_argument('--out', default=os.path.join('src', 'aibots', 'web', 'icons'))
    a = ap.parse_args()

    gear = json.load(open(os.path.join(a.kb, 'gear.json'), encoding='utf-8'))['items']
    wanted = {int(g['id']) for g in gear if g.get('grade') in GRADES}
    icons = icon_names(a.datapack)
    dec = utx_load(os.path.join(a.client, 'systextures', 'Icon.utx'))
    names, exports = utx_tables(dec)

    os.makedirs(a.out, exist_ok=True)
    index, done, problems = {}, {}, []
    for item_id in sorted(wanted | set(icons)):
        name = icons.get(item_id)
        if not name:
            problems.append('%d: no icon in the datapack' % item_id)
            continue
        key = name.lower()
        if key not in done:
            done[key] = False
            if key not in exports:
                problems.append('%d: %s is not in Icon.utx' % (item_id, name))
            else:
                off, size = exports[key]
                try:
                    props, pos = texture_props(dec, names, off, off + size)
                    data, w, h = first_mip(dec, pos, off + size)
                    fmt = props.get('Format', FORMAT_DXT1)
                    need = {FORMAT_DXT1: w * h // 2, FORMAT_DXT3: w * h, FORMAT_DXT5: w * h, FORMAT_RGBA8: w * h * 4}.get(fmt)
                    if need != len(data):
                        raise ValueError('format %s, %d x %d, %d bytes' % (fmt, w, h, len(data)))
                    with open(os.path.join(a.out, key + '.png'), 'wb') as f:
                        f.write(png(decode(data, w, h, fmt)))
                    done[key] = True
                except (ValueError, IndexError, struct.error) as e:
                    problems.append('%d: %s - %s' % (item_id, name, e))
        if done[key] and item_id in wanted:
            index[str(item_id)] = key
    with open(os.path.join(a.out, 'index.json'), 'w', encoding='utf-8', newline='\n') as f:
        json.dump({'format': 1, 'icons': index}, f, indent=0, sort_keys=False)
        f.write('\n')
    for p in problems[:40]:
        print('  ' + p)
    print('ITEM ICONS DONE items=%d with_icon=%d files=%d problems=%d' % (len(wanted), len(index), sum(done.values()), len(problems)))
    return 0 if index else 1


if __name__ == '__main__':
    sys.exit(main())
