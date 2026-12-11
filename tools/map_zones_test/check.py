"""Check of the named world areas: kb/zone_names.json, written by kb/tools/kb_zone_names.py from client/system/zonename-e.dat.

Usage (from anywhere): python tools/map_zones_test/check.py [--root <project>]
Reads (never writes) the client table and the json; parses the table twice - with read_rows of the generator and with an own walk of
the row layout over kb_client.Reader - and compares; derives every json record from the raw rows here (not with the generator's
build code); runs the generator into a temporary folder and compares the bytes (no time stamp: the output is deterministic).
Duplicates (name, tileX, tileY) of the source are allowed and only counted.
Prints every failure and "ALL OK, N" / "FAILED k of N"; exit code 0 / 1. Line ends of the json on disk do not matter."""
import argparse, hashlib, json, os, re, shutil, subprocess, sys, tempfile

DAT = 'zonename-e.dat'
TILE_MIN, TILE_MAX = 10, 30


class Check:
    def __init__(self):
        self.n, self.bad = 0, []

    def ok(self, cond, what):
        self.n += 1
        if not cond:
            self.bad.append(what)
        return cond


def own_walk(reader_cls, data):
    """The row layout walked here, independently of the generator: (rows as tuples, done)."""
    r = reader_cls(data)
    count = r.u32()
    rows = []
    for _ in range(count):
        rows.append((r.u32(), r.u32(), r.u32(), r.u32(), r.f32(), r.f32(), r.ascf(), tuple(r.i32() for _ in range(6)), r.f32(), r.ascf()))
    return rows, r.done()


def expect(rows):
    """(territories, regions, towns) as zone_names.json must hold them, from the raw tuples."""
    ter, reg, town = [], [], []
    for (i, pri, tx, ty, zt, zb, name, block, scale, tex) in rows:
        nm = re.sub(' +', ' ', name)
        if tx == 0 and ty == 0:
            ter.append({'id': i, 'name': nm})
            continue
        reg.append({'id': i, 'name': nm, 'tile': [tx, ty], 'zTop': int(round(zt)), 'zBottom': int(round(zb)), 'pri': pri})
        if tex:
            town.append({'id': i, 'name': nm, 'tile': [tx, ty], 'x': block[2], 'y': block[3], 'size': int(round(1024 / scale)), 'tex': tex,
                         'px': block[0], 'py': block[1]})
    return ter, reg, town


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--root', default=os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
    root = ap.parse_args().root
    c = Check()
    tools = os.path.join(root, 'kb', 'tools')
    sys.path.insert(0, tools)
    import kb_client
    import kb_zone_names
    system = os.path.join(root, 'client', 'system')
    dat = os.path.join(system, DAT)
    json_path = os.path.join(root, 'kb', 'zone_names.json')
    if not c.ok(os.path.isfile(dat), 'no %s' % dat):
        return report(c)
    with open(dat, 'rb') as f:
        raw = f.read()
    sha1 = hashlib.sha1(raw).hexdigest()

    # 1. The real table: read_rows of the generator and the own walk agree; the table ends at the SafePackage tail.
    try:
        rows = kb_zone_names.read_rows(system)
    except ValueError as e:
        c.ok(False, 'read_rows: %s' % e)
        return report(c)
    walked, done = own_walk(kb_client.Reader, kb_client.decode_ver413(raw))
    c.ok(done, 'own walk: more than the SafePackage tail left after the rows')
    c.ok(len(rows) == len(walked) and len(rows) > 0, 'read_rows %d rows, own walk %d' % (len(rows), len(walked)))
    for k, (row, w) in enumerate(zip(rows, walked)):
        got = (row['id'], row['pri'], row['tile_x'], row['tile_y'], row['z_top'], row['z_bottom'], row['name'], tuple(row['block']),
               row['scale'], row['tex'])
        c.ok(got == w, 'row %d: read_rows %s, own walk %s' % (k, got, w))
    print('table: %d rows, sha1 %s' % (len(walked), sha1))

    # 2. The json: keys, meta, counts and every field of every record equal to the raw rows.
    try:
        with open(json_path, 'rb') as f:
            js = json.loads(f.read().decode('utf-8'))
    except (OSError, ValueError) as e:
        c.ok(False, 'kb/zone_names.json: %s' % e)
        return report(c)
    c.ok(list(js) == ['_meta', 'territories', 'regions', 'towns'], 'json top keys %s' % list(js))
    meta = js.get('_meta') or {}
    c.ok(list(meta) == ['source', 'sha1', 'world', 'rows'], 'meta keys %s (no time stamp)' % list(meta))
    c.ok(meta.get('source') == 'client/system/' + DAT, 'meta source %r' % meta.get('source'))
    c.ok(meta.get('sha1') == sha1, 'meta sha1 %s, client file %s' % (meta.get('sha1'), sha1))
    c.ok(meta.get('rows') == len(walked), 'meta rows %s, table %d' % (meta.get('rows'), len(walked)))
    c.ok(meta.get('world') == 'worldX = (tileX - 20) * 32768; worldY = (tileY - 18) * 32768; tile span 32768', 'meta world %r' % meta.get('world'))
    ter, reg, town = expect(walked)
    n_ter = sum(1 for w in walked if w[2] == 0 and w[3] == 0)
    n_town = sum(1 for w in walked if w[9])
    for key, want, n_src in (('territories', ter, n_ter), ('regions', reg, len(walked) - n_ter), ('towns', town, n_town)):
        got = js.get(key) or []
        c.ok(len(got) == n_src == len(want), '%s: json %d, source rows %d' % (key, len(got), n_src))
        for k, (g, e) in enumerate(zip(got, want)):
            c.ok(list(g) == list(e), '%s[%d]: keys %s, want %s' % (key, k, list(g), list(e)))
            for f in e:
                c.ok(g.get(f) == e[f] and type(g.get(f)) is type(e[f]), '%s[%d] id %s: %s = %r, source %r' % (key, k, e['id'], f, g.get(f), e[f]))
        c.ok(all('  ' not in g.get('name', '') for g in got), '%s: a name with a double space' % key)
    print('json: %d territories, %d regions, %d towns' % (len(js.get('territories') or []), len(js.get('regions') or []), len(js.get('towns') or [])))

    # 3. Towns: scale 0.05 in the source, span 20480, block without -1; territories: tile 0_0, no geometry.
    for (i, pri, tx, ty, zt, zb, name, block, scale, tex) in walked:
        if tex:
            c.ok(abs(scale - 0.05) < 1e-6, 'town %d %s: scale %r' % (i, name, scale))
            c.ok(int(round(1024 / scale)) == 20480, 'town %d %s: span %r' % (i, name, 1024 / scale))
            c.ok(-1 not in block and block[4] == 1024 and block[5] == 1024, 'town %d %s: block %s' % (i, name, block))
            c.ok(not (tx == 0 and ty == 0), 'town %d %s: tile 0_0' % (i, name))
        else:
            c.ok(block == (-1,) * 6 and scale == 0.0, 'row %d %s: no texture, block %s scale %r' % (i, name, block, scale))
        if tx == 0 and ty == 0:
            c.ok(not tex and block == (-1,) * 6, 'territory %d %s: has geometry' % (i, name))
    for g in js.get('territories') or []:
        src = next((w for w in walked if w[0] == g['id'] and w[2] == 0 and w[3] == 0), None)
        c.ok(src is not None, 'territory %s %s: not a tile 0_0 row' % (g.get('id'), g.get('name')))

    # 4. Regions: tiles in 10..30 (world coordinates (tile - 20) * 32768, (tile - 18) * 32768 in the map).
    for g in js.get('regions') or []:
        tx, ty = g['tile']
        c.ok(TILE_MIN <= tx <= TILE_MAX and TILE_MIN <= ty <= TILE_MAX, 'region %d %s: tile %d_%d out of %d..%d' % (g['id'], g['name'], tx, ty, TILE_MIN, TILE_MAX))
    # Info only: the minimap point of a town may lie outside the tile of its row (source fact: Rune Township, tile 21_16, point in 20_16).
    off = ['%d %s %d_%d' % (g['id'], g['name'], g['tile'][0], g['tile'][1]) for g in js.get('towns') or []
           if not ((g['tile'][0] - 20) * 32768 <= g['x'] < (g['tile'][0] - 19) * 32768 and (g['tile'][1] - 18) * 32768 <= g['y'] < (g['tile'][1] - 17) * 32768)]
    print('towns with the minimap point outside their tile: %d%s' % (len(off), (' - ' + '; '.join(off)) if off else ''))

    # 5. Duplicates (name, tileX, tileY) are allowed: counted only.
    seen = {}
    for g in js.get('regions') or []:
        k = (g['name'], g['tile'][0], g['tile'][1])
        seen[k] = seen.get(k, 0) + 1
    dups = {k: v for k, v in seen.items() if v > 1}
    print('duplicates (name, tile): %d keys, %d extra rows%s' % (len(dups), sum(v - 1 for v in dups.values()),
                                                                (' - ' + '; '.join('%s %d_%d x%d' % (k[0], k[1], k[2], v) for k, v in sorted(dups.items()))) if dups else ''))

    # 6. A rerun of the generator into a temporary folder gives the same bytes (line ends aside).
    tmp = tempfile.mkdtemp(prefix='map_zones_test_')
    try:
        r = subprocess.run([sys.executable, os.path.join(tools, 'kb_zone_names.py'), '--client', os.path.join(root, 'client'), '--out', tmp], capture_output=True)
        out = (r.stdout + r.stderr).decode('utf-8', 'replace')
        if c.ok(r.returncode == 0 and out.rstrip().endswith('OK'), 'generator rerun failed: %s' % out):
            with open(os.path.join(tmp, 'zone_names.json'), 'rb') as f1, open(json_path, 'rb') as f2:
                b1, b2 = f1.read(), f2.read()
            c.ok(b1 == b2.replace(b'\r\n', b'\n'), 'rerun differs from kb/zone_names.json')
            c.ok(b'\r' not in b1, 'rerun has CR inside')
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
