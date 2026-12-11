#!/usr/bin/env python3
"""
kb_routes.py - road graph for the bots (R1, ARCHITECTURE 17): kb\\routes.json.

Two steps around the Java tool RouteGen (kb\\tools\\routegen, walks the server geodata with the Mobius GeoEngine):

  1) python kb_routes.py prepare --kb kb --datapack kb\\source\\datapack.zip --out work [--grid 2000]
       -> work\\nodes.txt (hubs: town gatekeepers, gatekeeper teleport arrivals, hunting spots of every zone)
       -> work\\pairs.txt (node pairs to connect) and work\\spots.json
       --grid N (0 = off): a mesh of "grid" nodes every N over the world rectangle (outside towns / peace zones and water
       cuboids; z is snapped to the geodata by RouteGen, cells without ground drop out as NOGEO / NOPATH), each grid node
       paired with its 4 neighbours (right, down, both diagonals to the right); every spot is tied to its nearest grid nodes,
       every hub too; and "quest" nodes: the quest NPC points of quest_plan.json (start + steps with xyz) that are not near
       an existing hub / spot, each paired with its nearest nodes.
  2) java RouteGen <geodata dir> work\\nodes.txt work\\pairs.txt work\\edges.txt
  3) python kb_routes.py assemble --kb kb --work work --out kb      -> kb\\routes.json, kb\\build_routes.log
       (drops grid and quest nodes without an edge and grid-only components - meshes with no town / arrival / spot /
       quest node; hub and spot ids stay as in nodes.txt)

Hunting spots ("zones by real spawn points", R1): the spawn territories (npcs.json spawns: x, y, z, r, count) of the zone's
monsters that lie in the zone, NOT inside a town / peace zone (zones\\*.xml PeaceZone + TownZone polygons), merged into
spots of radius <= SPOT_RADIUS weighted by monster count. A bot is "in the zone" when it is near a spot, not inside the
zone's circle (the circle of Orc Town zone #21 covered the town).
Only the standard library is used (Python 3.8+).
"""
import argparse
import json
import math
import os
import re
import sys
import time
import zipfile

SPOT_RADIUS = 1500        # spawn territories closer than this to a spot's center join it
MAX_SPOTS = 6             # per zone, the biggest ones
SPOT_ZONE_MARGIN = 1500   # territories up to zone radius + this belong to the zone
SPOT_MAX_DZ = 1500
HUB_LINKS = 3             # each zone's main spot is connected to this many nearest hubs...
HUB_MAX_DIST = 30000      # ...within this straight distance
HUB_HUB_DIST = 22000      # hubs closer than this are connected to each other
SPOT_SPOT_DIST = 12000    # spots of one zone are connected to its main spot
ZONE_ZONE_DIST = 9000     # main spots of different zones closer than this are connected
# --grid: the world rectangle by geodata regions (region = (x >> 15) + 20 _ (y >> 15) + 18), regions X 16..26, Y 10..25.
GRID_REGION_X = (16, 26)
GRID_REGION_Y = (10, 25)
REGION_SIZE = 32768       # world units per geodata region
SPOT_GRID_LINKS = 2       # each spot is paired with this many nearest grid nodes...
SPOT_GRID_DIST = 3000     # ...within this straight distance
HUB_GRID_LINKS = 4        # each hub (town / arrival) is paired with this many nearest grid nodes...
HUB_GRID_DIST = 4500      # ...within this straight distance
QUEST_MERGE_DIST = 400    # quest points closer than this (3D) are one node
QUEST_NEAR_NODE = 700     # quest points closer than this (3D) to a hub / spot need no node of their own
QUEST_LINKS = 3           # each quest node is paired with this many nearest grid / hub / spot nodes...
QUEST_LINK_DIST = 4500    # ...within this straight distance


def load_json(path):
    with open(path, encoding='utf-8') as f:
        return json.load(f)


def peace_polygons(datapack):
    """PeaceZone / TownZone polygons from zones/*.xml: (name, minZ, maxZ, [(x, y)...])."""
    polys = []
    zone_re = re.compile(r'<zone\b([^>]*)>(.*?)</zone>', re.S)
    attr_re = re.compile(r'(\w+)="([^"]*)"')
    node_re = re.compile(r'<node\s+X="(-?\d+)"\s+Y="(-?\d+)"')
    with zipfile.ZipFile(datapack) as z:
        for name in z.namelist():
            if not (name.startswith('zones/') and name.endswith('.xml')):
                continue
            text = z.read(name).decode('utf-8', 'replace')
            text = re.sub(r'<!--.*?-->', '', text, flags=re.S)
            for m in zone_re.finditer(text):
                attrs = dict(attr_re.findall(m.group(1)))
                if attrs.get('type') not in ('PeaceZone', 'TownZone') or attrs.get('shape') != 'NPoly':
                    continue
                pts = [(int(x), int(y)) for x, y in node_re.findall(m.group(2))]
                if len(pts) >= 3:
                    polys.append((attrs.get('name', '?'), int(attrs.get('minZ', '-99999')), int(attrs.get('maxZ', '99999')), pts, name))
    return polys


def water_cuboids(datapack):
    """WaterZone cuboids from zones/*.xml: (x1, y1, x2, y2, minZ, maxZ)."""
    out = []
    zone_re = re.compile(r'<zone\b([^>]*)>(.*?)</zone>', re.S)
    attr_re = re.compile(r'(\w+)="([^"]*)"')
    node_re = re.compile(r'<node\s+X="(-?\d+)"\s+Y="(-?\d+)"')
    with zipfile.ZipFile(datapack) as z:
        for name in z.namelist():
            if not (name.startswith('zones/') and name.endswith('.xml')):
                continue
            text = re.sub(r'<!--.*?-->', '', z.read(name).decode('utf-8', 'replace'), flags=re.S)
            for m in zone_re.finditer(text):
                attrs = dict(attr_re.findall(m.group(1)))
                if attrs.get('type') != 'WaterZone' or attrs.get('shape') != 'Cuboid':
                    continue
                pts = node_re.findall(m.group(2))
                if len(pts) >= 2:
                    out.append((int(pts[0][0]), int(pts[0][1]), int(pts[1][0]), int(pts[1][1]), int(attrs.get('minZ', '-99999')), int(attrs.get('maxZ', '99999'))))
    return out


def in_poly(x, y, pts):
    inside = False
    j = len(pts) - 1
    for i in range(len(pts)):
        xi, yi = pts[i]
        xj, yj = pts[j]
        if ((yi > y) != (yj > y)) and (x < (xj - xi) * (y - yi) / float(yj - yi) + xi):
            inside = not inside
        j = i
    return inside


class Peace:
    def __init__(self, polys):
        self.polys = []
        for name, zmin, zmax, pts, src in polys:
            xs = [p[0] for p in pts]
            ys = [p[1] for p in pts]
            self.polys.append((min(xs), max(xs), min(ys), max(ys), zmin - 300, zmax + 300, pts, name))

    def at(self, x, y, z):
        for x0, x1, y0, y1, z0, z1, pts, name in self.polys:
            if x0 <= x <= x1 and y0 <= y <= y1 and z0 <= z <= z1 and in_poly(x, y, pts):
                return name
        return None

    def at_xy(self, x, y):
        """Any town / peace polygon over (x, y) at any height (a grid candidate has no z yet)."""
        for x0, x1, y0, y1, z0, z1, pts, name in self.polys:
            if x0 <= x <= x1 and y0 <= y <= y1 and in_poly(x, y, pts):
                return name
        return None


def in_water_xy(x, y, cuboids):
    """(x, y) inside a water cuboid by X / Y (the depth is unknown before the z snap: conservative)."""
    for x1, y1, x2, y2, zmin, zmax in cuboids:
        if min(x1, x2) <= x <= max(x1, x2) and min(y1, y2) <= y <= max(y1, y2):
            return True
    return False


class Buckets:
    """Square buckets of node ids for the nearest-node queries of --grid."""
    def __init__(self, size):
        self.size = size
        self.cells = {}

    def add(self, nid, x, y):
        self.cells.setdefault((x // self.size, y // self.size), []).append((nid, x, y))

    def near(self, x, y, radius):
        """[(distance, id)] of the nodes within radius of (x, y), nearest first."""
        k = int(math.ceil(radius / float(self.size)))
        cx, cy = x // self.size, y // self.size
        out = []
        for i in range(cx - k, cx + k + 1):
            for j in range(cy - k, cy + k + 1):
                for nid, nx, ny in self.cells.get((i, j), ()):
                    d = math.hypot(nx - x, ny - y)
                    if d <= radius:
                        out.append((d, nid))
        out.sort()
        return out


def quest_points(plan):
    """Quest NPC points of quest_plan.json in file order: (x, y, z, quest id) of each quest's start and of its steps with xyz."""
    out = []
    for q in plan.get('quests', []):
        places = [(q.get('start') or {}).get('xyz')] + [s.get('xyz') for s in q.get('steps') or []]
        for xyz in places:
            if isinstance(xyz, list) and len(xyz) >= 3:
                out.append((int(xyz[0]), int(xyz[1]), int(xyz[2]), q['id']))
    return out


def zone_spots(zone, npcs_by_id, peace, stats):
    cx, cy, cz = zone['center']
    terr = []
    for mob in zone.get('mobs', []):
        npc = npcs_by_id.get(mob['id'])
        if not npc:
            continue
        for s in npc.get('spawns') or []:
            d = math.hypot(s['x'] - cx, s['y'] - cy)
            if d > zone['radius'] + SPOT_ZONE_MARGIN or abs(s['z'] - cz) > SPOT_MAX_DZ:
                continue
            if peace.at(s['x'], s['y'], s['z']):
                stats['peace_territories'] += 1
                continue
            terr.append([s['x'], s['y'], s['z'], max(1, s.get('count', 1)), mob['id']])
    terr.sort(key=lambda t: -t[3])
    spots = []  # [sum_x*w, sum_y*w, sum_z*w, w, set(mob ids)]
    for x, y, z, w, mid in terr:
        best = None
        for sp in spots:
            sx, sy, sz = sp[0] / sp[3], sp[1] / sp[3], sp[2] / sp[3]
            if math.hypot(x - sx, y - sy) <= SPOT_RADIUS and abs(z - sz) <= 600:
                best = sp
                break
        if best is None:
            spots.append([x * w, y * w, z * w, w, {mid}])
        else:
            best[0] += x * w
            best[1] += y * w
            best[2] += z * w
            best[3] += w
            best[4].add(mid)
    spots.sort(key=lambda s: -s[3])
    out = []
    for s in spots[:MAX_SPOTS]:
        out.append([int(s[0] / s[3]), int(s[1] / s[3]), int(s[2] / s[3]), int(s[3])])
    return out


def prepare(a):
    t0 = time.time()
    kb = a.kb
    zones = load_json(os.path.join(kb, 'hunting_zones.json'))['zones']
    npcs = load_json(os.path.join(kb, 'npcs.json'))['npcs']
    travel = load_json(os.path.join(kb, 'travel.json'))
    npcs_by_id = {n['id']: n for n in npcs}
    peace = Peace(peace_polygons(a.datapack))
    stats = {'peace_territories': 0, 'zones_without_spots': 0, 'zones_center_in_peace': 0}

    nodes = []  # (id, kind, x, y, z, ref, name)

    def add(kind, x, y, z, ref, name):
        nodes.append((len(nodes), kind, int(x), int(y), int(z), ref, name))
        return len(nodes) - 1

    town_nodes = {}
    arrival_nodes = {}
    for ti, t in enumerate(travel['towns']):
        town_nodes[ti] = add('town', t['x'], t['y'], t['z'], ti, t.get('name', str(t['gk'])))
    for ti, t in enumerate(travel['towns']):
        for e in t['edges']:
            if e['to'] >= 0:
                continue
            key = (e['x'] // 200, e['y'] // 200)
            if key not in arrival_nodes:
                arrival_nodes[key] = add('arrival', e['x'], e['y'], e['z'], -1, e['name'])
    spots_by_zone = {}
    zone_main = {}
    for z in zones:
        cx, cy, cz = z['center']
        if peace.at(cx, cy, cz):
            stats['zones_center_in_peace'] += 1
        spots = zone_spots(z, npcs_by_id, peace, stats)
        if not spots:
            stats['zones_without_spots'] += 1
            continue
        spots_by_zone[z['id']] = spots
        ids = [add('spot', s[0], s[1], s[2], z['id'], '%s #%d' % (z['name'], i)) for i, s in enumerate(spots)]
        zone_main[z['id']] = ids

    hubs = [n for n in nodes if n[1] in ('town', 'arrival')]
    pairs = set()

    def pair(a_, b_):
        if a_ != b_:
            pairs.add((min(a_, b_), max(a_, b_)))

    for zid, ids in zone_main.items():
        main = nodes[ids[0]]
        for other in ids[1:]:
            if math.hypot(nodes[other][2] - main[2], nodes[other][3] - main[3]) <= SPOT_SPOT_DIST:
                pair(main[0], other)
        near = sorted(hubs, key=lambda h: math.hypot(h[2] - main[2], h[3] - main[3]))
        for h in near[:HUB_LINKS]:
            if math.hypot(h[2] - main[2], h[3] - main[3]) <= HUB_MAX_DIST:
                pair(main[0], h[0])
    for i, h in enumerate(hubs):
        for g in hubs[i + 1:]:
            if math.hypot(h[2] - g[2], h[3] - g[3]) <= HUB_HUB_DIST:
                pair(h[0], g[0])
    mains = [nodes[ids[0]] for ids in zone_main.values()]
    for i, m in enumerate(mains):
        for n in mains[i + 1:]:
            if math.hypot(m[2] - n[2], m[3] - n[3]) <= ZONE_ZONE_DIST:
                pair(m[0], n[0])

    water = water_cuboids(a.datapack)
    gstats = {'grid_candidates': 0, 'grid_in_peace': 0, 'grid_in_water': 0, 'grid_nodes': 0, 'grid_pairs': 0,
              'spot_grid_pairs': 0, 'hub_grid_pairs': 0, 'quest_points': 0, 'quest_merged': 0, 'quest_near_node': 0,
              'quest_nodes': 0, 'quest_pairs': 0, 'quest_unlinked': 0}
    if a.grid > 0:
        step = a.grid
        old = [n for n in nodes]  # hubs and spots, before the grid
        x0 = (GRID_REGION_X[0] - 20) * REGION_SIZE
        x_max = (GRID_REGION_X[1] + 1 - 20) * REGION_SIZE - 1
        y0 = (GRID_REGION_Y[0] - 18) * REGION_SIZE
        y_max = (GRID_REGION_Y[1] + 1 - 18) * REGION_SIZE - 1
        grid = {}  # (i, j) -> node id
        grid_buckets = Buckets(step)
        i = 0
        while x0 + i * step <= x_max:
            x = x0 + i * step
            j = 0
            while y0 + j * step <= y_max:
                y = y0 + j * step
                gstats['grid_candidates'] += 1
                if peace.at_xy(x, y):
                    gstats['grid_in_peace'] += 1
                elif in_water_xy(x, y, water):
                    gstats['grid_in_water'] += 1
                else:
                    nid = add('grid', x, y, 0, 0, '')
                    grid[(i, j)] = nid
                    grid_buckets.add(nid, x, y)
                j += 1
            i += 1
        gstats['grid_nodes'] = len(grid)

        def pair_counted(a_, b_, key):
            before = len(pairs)
            pair(a_, b_)
            gstats[key] += len(pairs) - before

        for (i, j), nid in grid.items():
            for di, dj in ((1, 0), (0, 1), (1, 1), (1, -1)):
                other = grid.get((i + di, j + dj))
                if other is not None:
                    pair_counted(nid, other, 'grid_pairs')
        for n in old:
            if n[1] == 'spot':
                links, dist, key = SPOT_GRID_LINKS, SPOT_GRID_DIST, 'spot_grid_pairs'
            else:
                links, dist, key = HUB_GRID_LINKS, HUB_GRID_DIST, 'hub_grid_pairs'
            for d, gid in grid_buckets.near(n[2], n[3], dist)[:links]:
                pair_counted(n[0], gid, key)

        # Quest nodes: quest NPC points away from the hubs / spots, merged within QUEST_MERGE_DIST.
        old_buckets = Buckets(QUEST_NEAR_NODE)
        for n in old:
            old_buckets.add(n[0], n[2], n[3])
        merged = Buckets(QUEST_MERGE_DIST)
        kept = []
        for x, y, z, qid in quest_points(load_json(os.path.join(kb, 'quest_plan.json'))):
            gstats['quest_points'] += 1
            if any(math.hypot(d, nodes[nid][4] - z) < QUEST_MERGE_DIST for d, nid in merged.near(x, y, QUEST_MERGE_DIST)):
                gstats['quest_merged'] += 1
                continue
            if any(math.hypot(d, nodes[nid][4] - z) < QUEST_NEAR_NODE for d, nid in old_buckets.near(x, y, QUEST_NEAR_NODE)):
                gstats['quest_near_node'] += 1
                continue
            nid = add('quest', x, y, z, 0, 'q%d' % qid)
            merged.add(nid, x, y)
            kept.append(nodes[nid])
        gstats['quest_nodes'] = len(kept)
        link_buckets = Buckets(QUEST_LINK_DIST)
        for n in old:
            link_buckets.add(n[0], n[2], n[3])
        for nid in grid.values():
            link_buckets.add(nid, nodes[nid][2], nodes[nid][3])
        for q in kept:
            near = link_buckets.near(q[2], q[3], QUEST_LINK_DIST)[:QUEST_LINKS]
            if not near:
                gstats['quest_unlinked'] += 1
            for d, other in near:
                pair_counted(q[0], other, 'quest_pairs')

    os.makedirs(a.out, exist_ok=True)
    with open(os.path.join(a.out, 'nodes.txt'), 'w', encoding='utf-8') as f:
        for n in nodes:
            f.write('%d %s %d %d %d %d\n' % n[:6])
    with open(os.path.join(a.out, 'nodes_meta.json'), 'w', encoding='utf-8') as f:
        json.dump([{'id': n[0], 'kind': n[1], 'x': n[2], 'y': n[3], 'z': n[4], 'ref': n[5], 'name': n[6]} for n in nodes], f, ensure_ascii=False)
    with open(os.path.join(a.out, 'pairs.txt'), 'w', encoding='utf-8') as f:
        for p in sorted(pairs, key=lambda p: math.hypot(nodes[p[0]][2] - nodes[p[1]][2], nodes[p[0]][3] - nodes[p[1]][3])):
            f.write('%d %d\n' % p)
    with open(os.path.join(a.out, 'water.txt'), 'w', encoding='utf-8') as f:
        for c in water:
            f.write('%d %d %d %d %d %d\n' % c)
    with open(os.path.join(a.out, 'spots.json'), 'w', encoding='utf-8') as f:
        json.dump({'spots': {str(k): v for k, v in spots_by_zone.items()}, 'stats': stats}, f)
    print('nodes %d (towns %d, arrivals %d, spots %d), pairs %d, zones with spots %d/%d, %s, %.1f s' % (
        len(nodes), len(town_nodes), len(arrival_nodes), sum(len(v) for v in zone_main.values()), len(pairs),
        len(spots_by_zone), len(zones), stats, time.time() - t0))
    if a.grid > 0:
        print('grid %d: candidates %d (in towns / peace %d, in water %d, nodes %d); pairs: grid %d, spot-grid %d, hub-grid %d; '
              'quest points %d (merged %d, near a hub / spot %d, nodes %d, pairs %d, no node within %d: %d); pairs total %d' % (
                  a.grid, gstats['grid_candidates'], gstats['grid_in_peace'], gstats['grid_in_water'], gstats['grid_nodes'],
                  gstats['grid_pairs'], gstats['spot_grid_pairs'], gstats['hub_grid_pairs'], gstats['quest_points'],
                  gstats['quest_merged'], gstats['quest_near_node'], gstats['quest_nodes'], gstats['quest_pairs'],
                  QUEST_LINK_DIST, gstats['quest_unlinked'], len(pairs)))


def assemble(a):
    meta = load_json(os.path.join(a.work, 'nodes_meta.json'))
    spots = load_json(os.path.join(a.work, 'spots.json'))
    edges = []
    tried = ok = 0
    with open(os.path.join(a.work, 'edges.txt'), encoding='utf-8') as f:
        for line in f:
            p = line.split()
            if len(p) < 4:
                continue
            tried += 1
            na, nb, status = int(p[0]), int(p[1]), p[2]
            if status not in ('OK', 'ONEWAY'):
                continue
            ok += 1
            length = int(p[3])
            rest = p[4:]
            cut = rest.index('|') if '|' in rest else len(rest)
            pts = [[int(v) for v in t.split(',')] for t in rest[:cut]]
            back = [[int(v) for v in t.split(',')] for t in rest[cut + 1:]]
            edge ={'a': na, 'b': nb, 'len': length, 'pts': pts}
            if status == 'ONEWAY':
                edge['oneway'] = True
            else:
                edge['back'] = back
            edges.append(edge)
    # Connected components (both directions for the count).
    parent = list(range(len(meta)))

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x
    for e in edges:
        ra, rb = find(e['a']), find(e['b'])
        if ra != rb:
            parent[ra] = rb
    linked = set()
    for e in edges:
        linked.add(e['a'])
        linked.add(e['b'])
    comps = {}
    for n in meta:
        if n['id'] in linked:
            comps.setdefault(find(n['id']), []).append(n['id'])
    # Dropped (entry poisoners: a bot's entry search in AiRoutes takes the nearest nodes, and a node it cannot leave by the
    # graph hides the real entries): grid and quest nodes without a single edge, and grid-only components - meshes of
    # grid nodes without one anchor (town / arrival / spot / quest), so no road leads into them. Their edges go too
    # (both ends of such an edge lie inside the component). The rest are renumbered densely (the loader indexes nodes by
    # id). Hubs and spots come first in nodes_meta.json and are all kept, so their ids do not change.
    kind_of = {n['id']: n['kind'] for n in meta}
    islands = {r for r, ids in comps.items() if all(kind_of[i] == 'grid' for i in ids)}
    island_nodes = {i for r in islands for i in comps[r]}
    edges = [e for e in edges if find(e['a']) not in islands]
    comps = {r: ids for r, ids in comps.items() if r not in islands}
    quest_dropped = sum(1 for n in meta if n['kind'] == 'quest' and n['id'] not in linked)
    kept = [n for n in meta
            if (n['kind'] not in ('grid', 'quest') or n['id'] in linked) and n['id'] not in island_nodes]
    # Grid nodes come out of prepare with z = 0 (RouteGen snaps them to the geodata only in memory), but the loader's graph
    # entry (AiRoutes dz tolerance) and the map editor's node snap compare z. Each kept grid node takes the z of the edge
    # point nearest to it by XY: as an edge's a - the first / last 2 points of pts, as b - of back (pts of a oneway edge).
    near = {}

    def offer(nid, chain):
        for p in chain[:2] + chain[-2:]:
            near.setdefault(nid, []).append(p)
    for e in edges:
        offer(e['a'], e['pts'])
        offer(e['b'], e['pts'] if e.get('oneway') else e.get('back', []))
    grid_z_fixed = grid_z_missing = 0
    grid_z_far = 0
    for n in kept:
        if n['kind'] != 'grid':
            continue
        cands = near.get(n['id'])
        if not cands:
            grid_z_missing += 1
            continue
        best = min(cands, key=lambda p: (p[0] - n['x']) ** 2 + (p[1] - n['y']) ** 2)
        grid_z_far = max(grid_z_far, int(math.hypot(best[0] - n['x'], best[1] - n['y'])))
        n['z'] = best[2]
        grid_z_fixed += 1
    renum = {n['id']: i for i, n in enumerate(kept)}
    # The loader (AiRoutes) relies on hubs and spots keeping their ids: they come first in nodes_meta.json and none is dropped.
    moved = [(n['kind'], n['id'], renum[n['id']]) for n in kept
             if n['kind'] in ('town', 'arrival', 'spot') and renum[n['id']] != n['id']]
    if moved:
        raise RuntimeError('renumbering moved %d town / arrival / spot nodes (kind, old id, new id), first %s: hubs and spots '
                           'must come first in nodes_meta.json and must all be kept - AiRoutes keeps their ids fixed'
                           % (len(moved), moved[:5]))
    for e in edges:
        e['a'] = renum[e['a']]
        e['b'] = renum[e['b']]
    # Counted on the final edge list: edges of dropped grid-only components are gone.
    oneway = sum(1 for e in edges if e.get('oneway'))
    comps = {k: [renum[i] for i in v] for k, v in comps.items()}
    kinds = {}
    for n in meta:
        k = kinds.setdefault(n['kind'], [0, 0])
        k[0] += 1
        if n['id'] in linked:
            k[1] += 1
    grid_total, grid_linked = kinds.get('grid', [0, 0])
    grid_kept = sum(1 for n in kept if n['kind'] == 'grid')
    meta = [dict(n, id=renum[n['id']]) for n in kept]
    out = {
        '_meta': {
            'generator': 'kb/tools/kb_routes.py + kb/tools/routegen/RouteGen.java',
            'built': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
            'note': 'nodes: town = gatekeeper of travel.json towns[ref], arrival = gatekeeper teleport target, spot = hunting spot of zone ref '
                    '(spawn territories outside towns); edges: walkable chains of hops a->b (pts) and b->a (back), every hop passes the GeoEngine '
                    'move check (doors not checked); oneway = no back (a cliff to climb), len = path length; '
                    'zones: spots [x, y, z, monsters] per hunting zone id, biggest first; '
                    'grid = mesh node of prepare --grid, quest = quest NPC point (name q<quest id>); grid and quest nodes only with an '
                    'edge, grid-only components (no town / arrival / spot / quest node) dropped; '
                    'grid_dropped = grid nodes without an edge, quest_dropped = quest nodes without an edge, '
                    'grid_z_fixed = grid nodes whose z is taken from the nearest point of their edges',
            'nodes': len(meta), 'edges': len(edges), 'pairs_tried': tried, 'oneway': oneway, 'components': len(comps),
            'spot_stats': spots.get('stats'),
            'grid_nodes': grid_kept, 'grid_dropped': grid_total - grid_linked, 'grid_z_fixed': grid_z_fixed,
            'quest_dropped': quest_dropped,
            'grid_islands_dropped': {'components': len(islands), 'nodes': len(island_nodes)},
        },
        'nodes': [[n['id'], n['kind'], n['x'], n['y'], n['z'], n['ref'], n['name']] for n in meta],
        'edges': edges,
        'zones': spots['spots'],
    }
    path = os.path.join(a.out, 'routes.json')
    with open(path, 'w', encoding='utf-8') as f:
        f.write('{"_meta": ' + json.dumps(out['_meta'], ensure_ascii=False) + ',\n"nodes": [\n')
        f.write(',\n'.join(json.dumps(n, ensure_ascii=False) for n in out['nodes']))
        f.write('\n],\n"edges": [\n')
        f.write(',\n'.join(json.dumps(e, separators=(',', ':')) for e in out['edges']))
        f.write('\n],\n"zones": ' + json.dumps(out['zones'], separators=(',', ':')) + '\n}\n')
    biggest = sorted(comps.values(), key=len, reverse=True)
    with open(os.path.join(a.out, 'build_routes.log'), 'w', encoding='utf-8') as f:
        f.write('routes.json: nodes %d, edges %d of %d pairs (%d one-way), components %d, biggest %s\n' % (
            len(meta), len(edges), tried, oneway, len(comps), [len(c) for c in biggest[:8]]))
        f.write('spot stats: %s\n' % spots.get('stats'))
        f.write('grid nodes: %d of %d kept, %d dropped without an edge, %d dropped in grid-only components\n' % (
            grid_kept, grid_total, grid_total - grid_linked, len(island_nodes)))
        f.write('grid z from edge points: %d fixed, %d without an edge point (z left as is), farthest point %d\n' % (
            grid_z_fixed, grid_z_missing, grid_z_far))
        f.write('quest nodes without an edge dropped: %d\n' % quest_dropped)
        f.write('grid-only components dropped: %d (%d nodes)\n' % (len(islands), len(island_nodes)))
        f.write('nodes with an edge by kind: %s\n' % ', '.join('%s %d/%d' % (k, v[1], v[0]) for k, v in sorted(kinds.items())))
        relinked = {i for e in edges for i in (e['a'], e['b'])}
        unlinked_towns = [n['name'] for n in meta if n['kind'] == 'town' and n['id'] not in relinked]
        f.write('towns without a walking edge: %s\n' % unlinked_towns)
    print(open(os.path.join(a.out, 'build_routes.log'), encoding='utf-8').read())


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest='cmd', required=True)
    p = sub.add_parser('prepare')
    p.add_argument('--kb', required=True)
    p.add_argument('--datapack', required=True)
    p.add_argument('--out', required=True)
    p.add_argument('--grid', type=int, default=0, help='grid step in world units (0 = no grid and no quest nodes)')
    s = sub.add_parser('assemble')
    s.add_argument('--kb', required=True)
    s.add_argument('--work', required=True)
    s.add_argument('--out', required=True)
    a = ap.parse_args()
    prepare(a) if a.cmd == 'prepare' else assemble(a)
    return 0


if __name__ == '__main__':
    sys.exit(main())
