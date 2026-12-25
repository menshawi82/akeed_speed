"""Build the offline speed-limit pack from an OpenStreetMap PBF extract.

Usage:
    python build_speed_pack.py gcc-states-latest.osm.pbf --out speed_pack.bin.gz

Data © OpenStreetMap contributors, available under the Open Database License (ODbL).
"""

import argparse
import datetime
import gzip
import hashlib
import json
import math
import os
import re
import struct
import sys
from collections import defaultdict

import osmium

MAGIC = b"AKSP"
FORMAT_VERSION = 1
TILE_DEG = 0.01
TILE_MARGIN_DEG = 0.0004
SIMPLIFY_METERS = 2.5
METERS_PER_DEG = 111_320.0
MAX_POINTS_PER_CHUNK = 32
CELL_DEG = 0.5
CELL_BUFFER_METERS = 3000.0
COUNTRY_ISO = "SA"

BASE_CLASSES = {"motorway", "trunk", "primary", "secondary", "tertiary"}
REGION_CLASSES = {"unclassified", "residential", "living_street", "road"}
DRIVABLE_CLASSES = BASE_CLASSES | REGION_CLASSES

CLASS_CODES = {
    "motorway": 1, "trunk": 2, "primary": 3, "secondary": 4, "tertiary": 5,
    "unclassified": 6, "residential": 7, "living_street": 8, "service": 9, "road": 10,
}
BASE_CLASS_CODES = {CLASS_CODES[name] for name in BASE_CLASSES}
LINK_FLAG = 0x80

DIR_BOTH = 0
DIR_FORWARD = 1
DIR_BACKWARD = 2

SPEED_RE = re.compile(r"^\s*(\d{1,3})\s*(mph|km/h|kmh|kph)?\s*$", re.IGNORECASE)


def parse_speed(value):
    if not value:
        return 0
    match = SPEED_RE.match(value.split(";")[0])
    if not match:
        return 0
    speed = int(match.group(1))
    if match.group(2) and match.group(2).lower() == "mph":
        speed = round(speed * 1.609344)
    return speed if 1 <= speed <= 300 else 0


def direction_of(tags, highway):
    oneway = tags.get("oneway", "")
    if oneway in ("yes", "1", "true"):
        return DIR_FORWARD
    if oneway == "-1":
        return DIR_BACKWARD
    if oneway == "no":
        return DIR_BOTH
    if highway == "motorway" or tags.get("junction") in ("roundabout", "circular"):
        return DIR_FORWARD
    return DIR_BOTH


def simplify(points, tolerance):
    if len(points) <= 2:
        return points
    lat0 = math.radians(points[0][0])
    xy = [(lon * METERS_PER_DEG * math.cos(lat0), lat * METERS_PER_DEG) for lat, lon in points]
    keep = [False] * len(points)
    keep[0] = keep[-1] = True
    stack = [(0, len(points) - 1)]
    while stack:
        first, last = stack.pop()
        ax, ay = xy[first]
        bx, by = xy[last]
        dx, dy = bx - ax, by - ay
        length_sq = dx * dx + dy * dy
        best, best_index = -1.0, -1
        for i in range(first + 1, last):
            px, py = xy[i]
            if length_sq == 0:
                dist = math.hypot(px - ax, py - ay)
            else:
                t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / length_sq))
                dist = math.hypot(px - (ax + t * dx), py - (ay + t * dy))
            if dist > best:
                best, best_index = dist, i
        if best > tolerance:
            keep[best_index] = True
            stack.append((first, best_index))
            stack.append((best_index, last))
    return [p for p, k in zip(points, keep) if k]


def tile_of(lat, lon):
    return int(math.floor((lat + 90.0) / TILE_DEG)), int(math.floor((lon + 180.0) / TILE_DEG))


def tiles_for_segment(a, b):
    lat_min, lat_max = min(a[0], b[0]) - TILE_MARGIN_DEG, max(a[0], b[0]) + TILE_MARGIN_DEG
    lon_min, lon_max = min(a[1], b[1]) - TILE_MARGIN_DEG, max(a[1], b[1]) + TILE_MARGIN_DEG
    r0, c0 = tile_of(lat_min, lon_min)
    r1, c1 = tile_of(lat_max, lon_max)
    for r in range(r0, r1 + 1):
        for c in range(c0, c1 + 1):
            yield r, c


def road_name(tags):
    for key in ("name:ar", "name", "ref"):
        value = tags.get(key)
        if value:
            return value.strip()[:120]
    return ""


def load_country_rings(pbf_path, iso_code):
    rings = []
    processor = (
        osmium.FileProcessor(pbf_path)
        .with_areas(osmium.filter.TagFilter(("admin_level", "2")))
        .with_filter(osmium.filter.EntityFilter(osmium.osm.AREA))
    )
    for area in processor:
        if area.from_way() or area.tags.get("ISO3166-1") != iso_code:
            continue
        for outer in area.outer_rings():
            ring = simplify([(n.lat, n.lon) for n in outer], 300.0)
            if len(ring) >= 4:
                rings.append(ring)
    if not rings:
        sys.exit(f"Boundary for {iso_code} not found in {pbf_path}")
    return rings


def point_in_rings(lat, lon, rings):
    inside = False
    for ring in rings:
        j = len(ring) - 1
        for i in range(len(ring)):
            lat_i, lon_i = ring[i]
            lat_j, lon_j = ring[j]
            if (lat_i > lat) != (lat_j > lat):
                cross = lon_i + (lat - lat_i) * (lon_j - lon_i) / (lat_j - lat_i)
                if lon < cross:
                    inside = not inside
            j = i
    return inside


def collect_ways(pbf_path, rings):
    ways = []
    stats = defaultdict(int)
    tile_inside = {}
    processor = osmium.FileProcessor(pbf_path).with_locations().with_filter(osmium.filter.KeyFilter("highway"))
    for obj in processor:
        if not obj.is_way():
            continue
        tags = obj.tags
        raw_class = tags.get("highway", "")
        is_link = raw_class.endswith("_link")
        highway = raw_class.removesuffix("_link")
        if highway not in DRIVABLE_CLASSES:
            continue
        if tags.get("area") == "yes":
            continue

        direction = direction_of(tags, highway)
        common = parse_speed(tags.get("maxspeed"))
        forward = parse_speed(tags.get("maxspeed:forward")) or common
        backward = parse_speed(tags.get("maxspeed:backward")) or common
        if direction == DIR_FORWARD:
            backward = 0
        elif direction == DIR_BACKWARD:
            forward = 0
        tagged = forward > 0 or backward > 0

        try:
            points = [(n.location.lat, n.location.lon) for n in obj.nodes]
        except osmium.InvalidLocationError:
            stats["invalid_location"] += 1
            continue
        if len(points) < 2:
            continue
        tile = tile_of(*points[0])
        inside = tile_inside.get(tile)
        if inside is None:
            center_lat = (tile[0] + 0.5) * TILE_DEG - 90.0
            center_lon = (tile[1] + 0.5) * TILE_DEG - 180.0
            inside = point_in_rings(center_lat, center_lon, rings)
            tile_inside[tile] = inside
        if not inside:
            continue
        points = simplify(points, SIMPLIFY_METERS)
        code = CLASS_CODES[highway] | (LINK_FLAG if is_link else 0)
        name = road_name(tags)
        for start in range(0, len(points) - 1, MAX_POINTS_PER_CHUNK - 1):
            chunk = points[start:start + MAX_POINTS_PER_CHUNK]
            ways.append((forward, backward, direction, code, name, chunk))
        stats["tagged" if tagged else "untagged"] += 1
    return ways, stats


def zigzag_varint(value):
    value = (value << 1) ^ (value >> 63)
    out = bytearray()
    while True:
        byte = value & 0x7F
        value >>= 7
        if value:
            out.append(byte | 0x80)
        else:
            out.append(byte)
            return out


def encode(ways, version):
    names = {}
    name_list = []
    for way in ways:
        name = way[4]
        if name and name not in names:
            names[name] = len(name_list)
            name_list.append(name)

    tiles = defaultdict(set)
    points_blob = bytearray()
    ways_blob = bytearray()
    for way_id, (forward, backward, direction, code, name, points) in enumerate(ways):
        for a, b in zip(points, points[1:]):
            for tile in tiles_for_segment(a, b):
                tiles[tile].add(way_id)
        ways_blob += struct.pack(
            ">HHBBiiB",
            forward, backward, direction, code,
            names.get(name, -1) if name else -1,
            len(points_blob), len(points),
        )
        prev_lat = prev_lon = 0
        for lat, lon in points:
            lat_e6, lon_e6 = round(lat * 1e6), round(lon * 1e6)
            points_blob += zigzag_varint(lat_e6 - prev_lat) + zigzag_varint(lon_e6 - prev_lon)
            prev_lat, prev_lon = lat_e6, lon_e6

    names_blob = bytearray()
    for name in name_list:
        raw = name.encode("utf-8")
        names_blob += struct.pack(">H", len(raw)) + raw

    tile_blob = bytearray()
    tile_ids_blob = bytearray()
    id_cursor = 0
    for (row, col) in sorted(tiles):
        ids = sorted(tiles[(row, col)])
        tile_blob += struct.pack(">iiii", row, col, id_cursor, len(ids))
        for way_id in ids:
            tile_ids_blob += struct.pack(">i", way_id)
        id_cursor += len(ids)

    header = MAGIC + struct.pack(
        ">HiiiiiiI",
        FORMAT_VERSION, version, round(TILE_DEG * 1e6),
        len(name_list), len(ways), len(points_blob), len(tiles), id_cursor,
    )
    return bytes(header + names_blob + ways_blob + points_blob + tile_blob + tile_ids_blob)


def cells_for_way(points):
    lat_buffer = CELL_BUFFER_METERS / METERS_PER_DEG
    cells = set()
    for a, b in zip(points, points[1:]):
        lat_min = min(a[0], b[0]) - lat_buffer
        lat_max = max(a[0], b[0]) + lat_buffer
        mid_lat = (a[0] + b[0]) / 2.0
        lon_buffer = lat_buffer / max(0.05, math.cos(math.radians(mid_lat)))
        lon_min = min(a[1], b[1]) - lon_buffer
        lon_max = max(a[1], b[1]) + lon_buffer
        r0 = int(math.floor((lat_min + 90.0) / CELL_DEG))
        r1 = int(math.floor((lat_max + 90.0) / CELL_DEG))
        c0 = int(math.floor((lon_min + 180.0) / CELL_DEG))
        c1 = int(math.floor((lon_max + 180.0) / CELL_DEG))
        for r in range(r0, r1 + 1):
            for c in range(c0, c1 + 1):
                cells.add((r, c))
    return cells


def write_gzip(path, raw):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with open(path, "wb") as handle:
        handle.write(gzip.compress(raw, compresslevel=9, mtime=0))
    with open(path, "rb") as handle:
        sha = hashlib.sha256(handle.read()).hexdigest()
    return sha, os.path.getsize(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("pbf")
    parser.add_argument("--out", default="speed_pack.bin.gz")
    parser.add_argument("--version", type=int, default=int(datetime.datetime.now(datetime.UTC).strftime("%Y%m%d")))
    parser.add_argument("--url", default="", help="Public download URL written into the manifest")
    parser.add_argument("--cells-dir", default="", help="Split inner-street ways into per-cell packs in this directory")
    parser.add_argument("--cells-url-base", default="", help="Public base URL for cell pack files")
    parser.add_argument("--index", default="", help="Output path for speed_pack_index.json")
    args = parser.parse_args()

    rings = load_country_rings(args.pbf, COUNTRY_ISO)
    ways, stats = collect_ways(args.pbf, rings)
    if args.cells_dir:
        base_ways = [way for way in ways if (way[3] & 0x7F) in BASE_CLASS_CODES]
        region_ways = [way for way in ways if (way[3] & 0x7F) not in BASE_CLASS_CODES]
    else:
        base_ways = ways
        region_ways = []
    raw = encode(base_ways, args.version)
    sha, size = write_gzip(args.out, raw)
    base_tagged = sum(1 for way in base_ways if way[0] or way[1])
    manifest = {
        "version": args.version,
        "url": args.url,
        "sha256": sha,
        "bytes": size,
        "roads": len(base_ways),
        "taggedRoads": base_tagged,
    }
    manifest_path = os.path.join(os.path.dirname(os.path.abspath(args.out)), "speed_pack.json")
    with open(manifest_path, "w", encoding="utf-8") as handle:
        json.dump(manifest, handle, ensure_ascii=False, indent=2)

    print(f"base roads={len(base_ways)} tagged={base_tagged} untagged={len(base_ways) - base_tagged} "
          f"raw={len(raw) / 1e6:.1f}MB gz={size / 1e6:.1f}MB sha256={sha}")

    if args.cells_dir:
        cells_url_base = args.cells_url_base or (args.url.rsplit("/", 1)[0] if args.url else "")
        cell_ways = defaultdict(list)
        for way in region_ways:
            for cell in cells_for_way(way[5]):
                cell_ways[cell].append(way)
        os.makedirs(args.cells_dir, exist_ok=True)
        index_cells = []
        total_cell_bytes = 0
        for row, col in sorted(cell_ways):
            ways_in_cell = cell_ways[(row, col)]
            if not ways_in_cell:
                continue
            cell_raw = encode(ways_in_cell, args.version)
            filename = f"r{row}_c{col}.bin.gz"
            path = os.path.join(args.cells_dir, filename)
            cell_sha, cell_size = write_gzip(path, cell_raw)
            total_cell_bytes += cell_size
            tagged_count = sum(1 for way in ways_in_cell if way[0] or way[1])
            url = f"{cells_url_base.rstrip('/')}/{filename}" if cells_url_base else ""
            index_cells.append({
                "id": f"r{row}_c{col}",
                "row": row,
                "col": col,
                "version": args.version,
                "url": url,
                "sha256": cell_sha,
                "bytes": cell_size,
                "roads": len(ways_in_cell),
                "taggedRoads": tagged_count,
            })
        index = {"version": args.version, "gridDegrees": CELL_DEG, "cells": index_cells}
        index_path = args.index or os.path.join(
            os.path.dirname(os.path.abspath(args.out)), "speed_pack_index.json"
        )
        os.makedirs(os.path.dirname(os.path.abspath(index_path)), exist_ok=True)
        with open(index_path, "w", encoding="utf-8") as handle:
            json.dump(index, handle, ensure_ascii=False, indent=2)
        print(f"region ways={len(region_ways)} cells={len(index_cells)} "
              f"cellBytes={total_cell_bytes / 1e6:.1f}MB index={index_path}")


if __name__ == "__main__":
    main()
