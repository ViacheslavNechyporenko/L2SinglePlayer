# -*- coding: utf-8 -*-
"""Add Cyrillic glyphs to the Interlude client fonts (step 26, client russification: chat).

What it does (no file grows or shrinks, everything is patched in place):
  1. L2Font-e.utx: renders Cyrillic (Ё, А..я, ё) with the client's own TTF
     (system\\asiahm-medium.ttf, loaded FR_PRIVATE via GDI - never installed) into the
     empty rows below the ASCII row of the SmallFont-e / LargeFont-e DXT3 textures.
  2. smallfont-e.gly / largefont-e.gly: appends glyph blocks for the new characters and
     alias blocks that point typography (NBSP, «», dashes, quotes, ellipsis) at existing
     ASCII glyph rects. Tail CRC32 is recalculated (tail = 0, a, b, crc32(body), 0).

Output goes to --out (staging); nothing in --client is modified. setup\\26_client_ru.ps1
backs up the originals and copies the staged files into the client.

Usage: python tools\\client_ru_font\\gen_ru_font.py --client client --out tools\\client_ru_font\\out
"""
import argparse
import ctypes
import os
import struct
import sys
import zlib
from ctypes import wintypes

# the console of a .bat is cp1251/cp866; the font family name is Korean - never die on a print
sys.stdout.reconfigure(errors='replace')
sys.stderr.reconfigure(errors='replace')

# ---------------------------------------------------------------- UTX (Lineage2Ver121)

UTX_HEADER = 28  # UTF-16 "Lineage2Ver121" marker


def utx_load(path):
    data = open(path, 'rb').read()
    head = data[:UTX_HEADER]
    key = data[UTX_HEADER] ^ 0xC1  # decoded stream starts with UE signature C1 83 2A 9E
    dec = bytearray(b ^ key for b in data[UTX_HEADER:])
    if struct.unpack_from('<I', dec, 0)[0] != 0x9E2A83C1:
        raise ValueError('not a UE package after XOR: ' + path)
    return head, key, dec


def utx_save(path, head, key, dec):
    open(path, 'wb').write(head + bytes(b ^ key for b in dec))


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
            if not (b & 0x80):
                break
            shift += 7
    return (-val if neg else val), pos


def utx_exports(dec):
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
        exports[names[nm]] = (off, sz)
    return exports


def find_mip(dec, off, size, w, h):
    """DXT3 mip0 is w*h bytes followed by <II>(w, h); single-mip font textures only."""
    marker = struct.pack('<II', w, h)
    idx = dec.rfind(marker, off, off + size)
    if idx < 0:
        raise ValueError('mip marker not found')
    if dec.rfind(marker, off, idx) >= 0:
        raise ValueError('more than one mip marker - expected a single mip')
    start = idx - w * h
    if start < off:
        raise ValueError('mip data would start before the export')
    return start

# ---------------------------------------------------------------------------- DXT3


def dxt3_alpha(dec_mip, w, h):
    """Decode only the 4-bit alpha plane into a w*h bytearray (0..15)."""
    out = bytearray(w * h)
    pos = 0
    for by in range(h // 4):
        for bx in range(w // 4):
            ablock = dec_mip[pos:pos + 8]
            pos += 16
            for py in range(4):
                row = ablock[py * 2] | (ablock[py * 2 + 1] << 8)
                for px in range(4):
                    out[(by * 4 + py) * w + bx * 4 + px] = (row >> (px * 4)) & 0xF
    return out


def dxt3_encode_band(alpha, w, by):
    """Encode one 4-row block band (block row `by`) as white DXT3 blocks."""
    out = bytearray()
    for bx in range(w // 4):
        ab = bytearray(8)
        for py in range(4):
            row = 0
            for px in range(4):
                row |= (alpha[(by * 4 + py) * w + bx * 4 + px] & 0xF) << (px * 4)
            ab[py * 2] = row & 0xFF
            ab[py * 2 + 1] = row >> 8
        out += ab + struct.pack('<HHI', 0xFFFF, 0xFFFF, 0)  # white, all indices -> color0
    return out

# ----------------------------------------------------------------------------- .gly


def gly_read(path):
    data = open(path, 'rb').read()
    n = len(data) // 4
    w = list(struct.unpack_from('<%dI' % n, data, 0))
    header = w[0:3]  # texW, texH, pages
    pos = 3
    blocks = []
    while True:
        first, count = w[pos], w[pos + 1]
        if first == 0:  # terminator; tail = 0, a, b, crc32, 0
            tail = w[pos:]
            break
        recs = [tuple(w[pos + 2 + i * 4: pos + 6 + i * 4]) for i in range(count)]
        blocks.append((first, recs))
        pos += 2 + count * 4
    return header, blocks, tail


def gly_write(path, header, blocks, tail):
    words = list(header)
    for first, recs in blocks:
        words += [first, len(recs)]
        for r in recs:
            words += list(r)
    body = struct.pack('<%dI' % len(words), *words)
    crc = zlib.crc32(body) & 0xFFFFFFFF
    out = body + struct.pack('<5I', 0, tail[1], tail[2], crc, 0)
    open(path, 'wb').write(out)

# ------------------------------------------------------------------------ GDI render

FR_PRIVATE = 0x10
DEFAULT_CHARSET = 1
NONANTIALIASED_QUALITY = 3
TRANSPARENT_BK = 1


class TEXTMETRICW(ctypes.Structure):
    _fields_ = [('tmHeight', ctypes.c_long), ('tmAscent', ctypes.c_long),
                ('tmDescent', ctypes.c_long), ('tmInternalLeading', ctypes.c_long),
                ('tmExternalLeading', ctypes.c_long), ('tmAveCharWidth', ctypes.c_long),
                ('tmMaxCharWidth', ctypes.c_long), ('tmWeight', ctypes.c_long),
                ('tmOverhang', ctypes.c_long), ('tmDigitizedAspectX', ctypes.c_long),
                ('tmDigitizedAspectY', ctypes.c_long), ('tmFirstChar', ctypes.c_wchar),
                ('tmLastChar', ctypes.c_wchar), ('tmDefaultChar', ctypes.c_wchar),
                ('tmBreakChar', ctypes.c_wchar), ('tmItalic', ctypes.c_byte),
                ('tmUnderlined', ctypes.c_byte), ('tmStruckOut', ctypes.c_byte),
                ('tmPitchAndFamily', ctypes.c_byte), ('tmCharSet', ctypes.c_byte)]


class BITMAPINFOHEADER(ctypes.Structure):
    _fields_ = [('biSize', wintypes.DWORD), ('biWidth', ctypes.c_long), ('biHeight', ctypes.c_long),
                ('biPlanes', wintypes.WORD), ('biBitCount', wintypes.WORD), ('biCompression', wintypes.DWORD),
                ('biSizeImage', wintypes.DWORD), ('biXPelsPerMeter', ctypes.c_long),
                ('biYPelsPerMeter', ctypes.c_long), ('biClrUsed', wintypes.DWORD), ('biClrImportant', wintypes.DWORD)]


class BITMAPINFO(ctypes.Structure):
    _fields_ = [('bmiHeader', BITMAPINFOHEADER), ('bmiColors', wintypes.DWORD * 3)]


def ttf_family(path):
    data = open(path, 'rb').read()
    ntab = struct.unpack_from('>H', data, 4)[0]
    for i in range(ntab):
        tag, _, off, _ = struct.unpack_from('>4sIII', data, 12 + 16 * i)
        if tag == b'name':
            cnt, stroff = struct.unpack_from('>HH', data, off + 2)
            for j in range(cnt):
                pid, _, _, nid, ln, so = struct.unpack_from('>6H', data, off + 6 + 12 * j)
                if nid == 1 and pid == 3:
                    return data[off + stroff + so: off + stroff + so + ln].decode('utf-16-be')
    raise ValueError('no family name in ' + path)


class GdiCanvas:
    def __init__(self, ttf_path, w=1024, h=64):
        self.gdi = ctypes.windll.gdi32
        if not self.gdi.AddFontResourceExW(os.path.abspath(ttf_path), FR_PRIVATE, 0):
            raise RuntimeError('AddFontResourceExW failed for ' + ttf_path)
        self.family = ttf_family(ttf_path)
        self.w, self.h = w, h
        self.dc = self.gdi.CreateCompatibleDC(0)
        bmi = BITMAPINFO()
        bmi.bmiHeader.biSize = ctypes.sizeof(BITMAPINFOHEADER)
        bmi.bmiHeader.biWidth = w
        bmi.bmiHeader.biHeight = -h
        bmi.bmiHeader.biPlanes = 1
        bmi.bmiHeader.biBitCount = 32
        self.bits = ctypes.c_void_p()
        self.bmp = self.gdi.CreateDIBSection(self.dc, ctypes.byref(bmi), 0, ctypes.byref(self.bits), None, 0)
        if not self.bmp:
            raise RuntimeError('CreateDIBSection failed')
        self.gdi.SelectObject(self.dc, self.bmp)
        self.gdi.SetBkMode(self.dc, TRANSPARENT_BK)
        self.gdi.SetTextColor(self.dc, 0x00FFFFFF)

    def set_font(self, height, weight):
        f = self.gdi.CreateFontW(height, 0, 0, 0, weight, 0, 0, 0, DEFAULT_CHARSET,
                                 0, 0, NONANTIALIASED_QUALITY, 0, self.family)
        self.gdi.SelectObject(self.dc, f)
        tm = TEXTMETRICW()
        self.gdi.GetTextMetricsW(self.dc, ctypes.byref(tm))
        return tm

    def glyph(self, ch):
        """Render one char at (1, 1); return (advance, w*h gray bytearray of ink)."""
        sz = wintypes.SIZE()
        self.gdi.GetTextExtentPoint32W(self.dc, ch, 1, ctypes.byref(sz))
        ctypes.memset(self.bits, 0, self.w * self.h * 4)
        self.gdi.TextOutW(self.dc, 1, 1, ch, 1)
        self.gdi.GdiFlush()
        buf = ctypes.string_at(self.bits, self.w * self.h * 4)
        g = bytearray(self.w * self.h)
        g[::1] = buf[0::4][:self.w * self.h]
        return sz.cx, g

# --------------------------------------------------------------------------- build

RENDER_CHARS = [0x401] + list(range(0x410, 0x450)) + [0x451]  # Ё, А..я, ё

# typography -> existing ASCII glyph (rect alias, nothing is drawn)
ALIASES = {
    0xA0: ' ',                                     # NBSP
    0xAB: '"', 0xBB: '"',                          # « »
    0x2010: '-', 0x2011: '-', 0x2012: '-', 0x2013: '-', 0x2014: '-', 0x2015: '-',
    0x2018: "'", 0x2019: "'", 0x201A: "'",
    0x201C: '"', 0x201D: '"', 0x201E: '"',
    0x2022: '*',                                   # bullet
    0x2026: '.',                                   # ellipsis (best available)
    0x2116: 'N',                                   # No sign
}

NO_GLYPH = (0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF)


def baseline_of(alpha, w, rect):
    x, gw, y, gh = rect
    last = 0
    for ry in range(gh):
        if any(alpha[(y + ry) * w + x + i] for i in range(gw)):
            last = ry
    return last


def build_font(canvas, alpha, w, h, cell_h, lf_height, lf_weight, ascii_recs, y_start, report):
    """Render RENDER_CHARS into `alpha` below the ASCII row; return list of (cp, rect)."""
    tm = canvas.set_font(lf_height, lf_weight)
    base_orig = baseline_of(alpha, w, ascii_recs[ord('A') - 32])
    shift = base_orig - (tm.tmAscent - 1)  # glyph() draws at y=1
    rects = []
    x, row_y = 0, y_start
    for cp in RENDER_CHARS:
        ch = chr(cp)
        adv, g = canvas.glyph(ch)
        gw = min(adv, 32)
        if x + gw + 1 >= w:
            row_y += cell_h + 1
            x = 0
        if row_y + cell_h > h:
            raise ValueError('out of texture rows')
        for ry in range(cell_h):
            sy = ry - shift + 1  # source row in canvas (drawn at y=1)
            if sy < 0 or sy >= canvas.h:
                continue
            for rx in range(gw):
                v = g[sy * canvas.w + 1 + rx]
                if v:
                    alpha[(row_y + ry) * w + x + rx] = 15 if v > 127 else max(1, v // 17)
        rects.append((cp, (x, gw, row_y, cell_h)))
        x += gw + 1
    report.append('  rendered %d glyphs, rows y=%d..%d, ascent=%d shift=%d'
                  % (len(RENDER_CHARS), y_start, row_y + cell_h - 1, tm.tmAscent, shift))
    return rects


def patch_texture(dec, exports, texname, glypath, out_glypath, canvas, lf_height, lf_weight, report):
    off, size = exports[texname]
    w, h = 1024, 128
    mip_start = find_mip(dec, off, size, w, h)
    alpha = dxt3_alpha(dec[mip_start:mip_start + w * h], w, h)

    header, blocks, tail = gly_read(glypath)
    if header[0] != w or header[1] != h:
        raise ValueError('gly header does not match texture size: %s' % glypath)
    first, ascii_recs = blocks[0]
    if first != 32:
        raise ValueError('first gly block does not start at space: %s' % glypath)
    if len(blocks) > 1 or len(ascii_recs) != 95:
        raise ValueError('%s is already patched (run setup\\26_client_ru_undo.bat first)' % glypath)
    cell_h = ascii_recs[0][3]

    y_start = 16  # DXT block row 4; rows 0..13 hold the original ASCII and stay untouched
    rects = build_font(canvas, alpha, w, h, cell_h, lf_height, lf_weight, ascii_recs, y_start, report)

    # re-encode only the block bands we drew into
    y_end = max(r[2] + r[3] for _, r in rects)
    for by in range(y_start // 4, (y_end + 3) // 4):
        band = dxt3_encode_band(alpha, w, by)
        dec[mip_start + by * (w // 4) * 16: mip_start + (by + 1) * (w // 4) * 16] = band

    # Unicode codepoint -> rect: rendered Cyrillic + typography aliased onto ASCII rects
    char_rect = dict(rects)
    for cp, src in ALIASES.items():
        char_rect[cp] = tuple(ascii_recs[ord(src) - 32])

    # The engine's English path is single-byte ANSI: a chat/help character is converted to the
    # system codepage (cp1251 on a Russian Windows) and looked up BY BYTE in the first block.
    # So the first block grows from 32..126 to 32..255, bytes 127..255 laid out per cp1251;
    # a byte whose cp1251 char we have no glyph for stays NO_GLYPH.
    first_recs = [tuple(r) for r in ascii_recs]
    for byte in range(127, 256):
        try:
            cp = ord(bytes([byte]).decode('cp1251'))
        except UnicodeDecodeError:  # 0x98 is undefined in cp1251
            cp = -1
        first_recs.append(tuple(char_rect.get(cp, NO_GLYPH)))
    mapped = sum(1 for r in first_recs[95:] if r != NO_GLYPH)

    # extra Unicode-indexed blocks for any Unicode-aware path, merged contiguously, sorted
    new_blocks = []
    for cp in sorted(char_rect):
        r = tuple(char_rect[cp])
        if new_blocks and cp == new_blocks[-1][0] + len(new_blocks[-1][1]):
            new_blocks[-1][1].append(r)
        else:
            new_blocks.append((cp, [r]))
    out_blocks = [(32, first_recs)] + [b for b in blocks[1:]] + [(f, rs) for f, rs in new_blocks]
    gly_write(out_glypath, header, out_blocks, tail)
    report.append('  %s: first block 32..255 (%d of 129 high bytes mapped, cp1251), +%d Unicode blocks, cell_h=%d'
                  % (os.path.basename(out_glypath), mapped, len(new_blocks), cell_h))
    return alpha


def write_png(path, gray, w, h, scale=1):
    def chunk(t, d):
        c = t + d
        return struct.pack('>I', len(d)) + c + struct.pack('>I', zlib.crc32(c))
    if scale > 1:
        up = bytearray(w * scale * h * scale)
        for y in range(h):
            for x in range(w):
                v = gray[y * w + x]
                if v:
                    for dy in range(scale):
                        row = (y * scale + dy) * w * scale
                        for dx in range(scale):
                            up[row + x * scale + dx] = v
        gray, w, h = up, w * scale, h * scale
    raw = b''.join(b'\x00' + bytes(gray[y * w:(y + 1) * w]) for y in range(h))
    png = (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 0, 0, 0, 0))
           + chunk(b'IDAT', zlib.compress(raw)) + chunk(b'IEND', b''))
    open(path, 'wb').write(png)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--client', required=True)
    ap.add_argument('--out', required=True)
    args = ap.parse_args()

    sysdir = os.path.join(args.client, 'system')
    texdir = os.path.join(args.client, 'systextures')
    os.makedirs(args.out, exist_ok=True)
    report = []

    canvas = GdiCanvas(os.path.join(sysdir, 'asiahm-medium.ttf'))
    report.append('font family: %s' % canvas.family)

    utx_path = os.path.join(texdir, 'L2Font-e.utx')
    head, key, dec = utx_load(utx_path)
    exports = utx_exports(dec)

    a_small = patch_texture(dec, exports, 'SmallFont-e',
                            os.path.join(sysdir, 'smallfont-e.gly'),
                            os.path.join(args.out, 'smallfont-e.gly'),
                            canvas, -12, 400, report)
    a_large = patch_texture(dec, exports, 'LargeFont-e',
                            os.path.join(sysdir, 'largefont-e.gly'),
                            os.path.join(args.out, 'largefont-e.gly'),
                            canvas, -14, 700, report)

    out_utx = os.path.join(args.out, 'L2Font-e.utx')
    utx_save(out_utx, head, key, dec)
    if os.path.getsize(out_utx) != os.path.getsize(utx_path):
        raise RuntimeError('patched utx size differs from original')
    report.append('L2Font-e.utx: size unchanged (%d bytes)' % os.path.getsize(out_utx))

    # previews for eyeball check (alpha as grayscale, x2)
    for name, alpha in (('preview_small.png', a_small), ('preview_large.png', a_large)):
        g = bytearray(min(255, v * 17) for v in alpha)
        write_png(os.path.join(args.out, name), g, 1024, 64, scale=2)

    for line in report:
        print(line)
    print('OK: staged files in', args.out)


if __name__ == '__main__':
    main()
