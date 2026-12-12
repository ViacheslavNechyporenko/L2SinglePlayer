# -*- coding: utf-8 -*-
"""Machine check of the files staged by gen_ru_font.py (step 26), without the game.

Verifies against the ORIGINAL client files:
  - both staged .gly parse, blocks are sorted and inside the texture, CRC32 tail is right;
  - the original ASCII block is byte-identical to the stock .gly;
  - every rendered Cyrillic glyph rect holds ink in the patched texture, rows 0..13 (the
    ASCII row) of both font textures are byte-identical to the original mip;
  - the staged L2Font-e.utx differs from the original ONLY inside the two mip0 regions,
    and has the same size.

Usage: python tools\\client_ru_font\\check.py --client client --out tools\\client_ru_font\\out
Exit 0 = ALL OK, 1 = a check failed.
"""
import argparse
import os
import struct
import sys
import zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from gen_ru_font import utx_load, utx_exports, find_mip, dxt3_alpha, gly_read

CHECKS = []


def check(name, ok, detail=''):
    CHECKS.append(ok)
    print('%s %s%s' % ('OK ' if ok else 'FAIL', name, (' - ' + detail) if detail and not ok else ''))


def gly_checks(tag, orig_path, staged_path, alpha, texw, texh):
    oh, ob, ot = gly_read(orig_path)
    sh, sb, st = gly_read(staged_path)
    check(tag + ': header unchanged', sh == oh)
    check(tag + ': first block spans 32..255', sb[0][0] == 32 and len(sb[0][1]) == 224)
    check(tag + ': ASCII records unchanged', sb[0][1][:95] == [tuple(r) for r in ob[0][1]])
    byte_recs = sb[0][1]
    cp1251_ok = all(byte_recs[b - 32][0] != 0xFFFFFFFF for b in list(range(0xC0, 0x100)) + [0xA8, 0xB8, 0xAB, 0xBB])
    check(tag + ': cp1251 Cyrillic bytes mapped (A8/B8/AB/BB/C0..FF)', cp1251_ok)
    firsts = [f for f, _ in sb]
    check(tag + ': blocks sorted', firsts == sorted(firsts))
    cyr = {}
    ok_rects = True
    for first, recs in sb:
        for i, (x, w, y, h) in enumerate(recs):
            if x == 0xFFFFFFFF:
                continue
            if x + w > texw or y + h > texh:
                ok_rects = False
            cyr[first + i] = (x, w, y, h)
    check(tag + ': rects inside %dx%d' % (texw, texh), ok_rects)
    need = [0x401, 0x451] + list(range(0x410, 0x450)) + [0xAB, 0xBB, 0x2014, 0x2026, 0xA0]
    check(tag + ': all expected chars mapped', all(cp in cyr for cp in need))
    ink_ok = True
    for cp in [0x401] + list(range(0x410, 0x450)) + [0x451]:
        x, w, y, h = cyr[cp]
        if not any(alpha[(y + ry) * texw + x + rx] for ry in range(h) for rx in range(w)):
            ink_ok = False
            print('   no ink for U+%04X' % cp)
    check(tag + ': every rendered glyph has ink', ink_ok)
    raw = open(staged_path, 'rb').read()
    body, tail = raw[:-20], struct.unpack('<5I', raw[-20:])
    check(tag + ': CRC32 tail', tail[3] == (zlib.crc32(body) & 0xFFFFFFFF) and tail[0] == 0 and tail[4] == 0)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--client', required=True)
    ap.add_argument('--out', required=True)
    args = ap.parse_args()
    sysdir = os.path.join(args.client, 'system')
    texdir = os.path.join(args.client, 'systextures')

    orig_raw = open(os.path.join(texdir, 'L2Font-e.utx'), 'rb').read()
    new_raw = open(os.path.join(args.out, 'L2Font-e.utx'), 'rb').read()
    check('utx: same size', len(orig_raw) == len(new_raw))

    _, _, odec = utx_load(os.path.join(texdir, 'L2Font-e.utx'))
    _, _, ndec = utx_load(os.path.join(args.out, 'L2Font-e.utx'))
    exports = utx_exports(ndec)
    w, h = 1024, 128
    regions = []
    for tex, gly in (('SmallFont-e', 'smallfont-e.gly'), ('LargeFont-e', 'largefont-e.gly')):
        off, size = exports[tex]
        mip = find_mip(odec, off, size, w, h)
        regions.append((mip, mip + w * h))
        oalpha = dxt3_alpha(odec[mip:mip + w * h], w, h)
        nalpha = dxt3_alpha(ndec[mip:mip + w * h], w, h)
        check(tex + ': ASCII rows 0..15 untouched',
              oalpha[0:16 * w] == nalpha[0:16 * w])
        gly_checks(gly, os.path.join(sysdir, gly), os.path.join(args.out, gly), nalpha, w, h)

    diff_outside = False
    prev = 0
    for a, b in sorted(regions) + [(len(odec), len(odec))]:
        if odec[prev:a] != ndec[prev:a]:
            diff_outside = True
            print('   bytes differ outside the mip regions (between %d and %d)' % (prev, a))
        prev = b
    check('utx: changes only inside the two mips', not diff_outside)

    print('%s, %d checks' % ('ALL OK' if all(CHECKS) else 'FAILED', len(CHECKS)))
    sys.exit(0 if all(CHECKS) else 1)


if __name__ == '__main__':
    main()
