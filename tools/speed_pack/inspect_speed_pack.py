"""Inspect a speed pack and look up the roads near given points.

Usage:
    python inspect_speed_pack.py speed_pack.bin.gz 21.5433,39.1728 21.4225,39.8262
"""

import gzip
import math
import struct
import sys

HEADER = ">4sHiiiiiiI"
WAY = ">HHBBiiB"


def read_varint(data, pos):
    shift = result = 0
    while True:
        byte = data[pos]
        pos += 1
        result |= (byte & 0x7F) << shift
        if not byte & 0x80:
            break
        shift += 7
    return (result >> 1) ^ -(result & 1), pos


class Pack:
    def __init__(self, path):
        data = gzip.decompress(open(path, "rb").read())
        (magic, fmt, self.version, tile_e6, name_count, way_count,
         point_bytes, tile_count, id_count) = struct.unpack_from(HEADER, data, 0)
        assert magic == b"AKSP" and fmt == 1, (magic, fmt)
        self.tile_deg = tile_e6 / 1e6
        pos = struct.calcsize(HEADER)
        self.names = []
        for _ in range(name_count):
            (length,) = struct.unpack_from(">H", data, pos)
            self.names.append(data[pos + 2:pos + 2 + length].decode("utf-8"))
            pos += 2 + length
        way_size = struct.calcsize(WAY)
        self.ways = [struct.unpack_from(WAY, data, pos + i * way_size) for i in range(way_count)]
        pos += way_count * way_size
        self.points = data[pos:pos + point_bytes]
        pos += point_bytes
        self.tiles = {}
        for i in range(tile_count):
            row, col, start, count = struct.unpack_from(">iiii", data, pos + i * 16)
            self.tiles[(row, col)] = (start, count)
        pos += tile_count * 16
        self.tile_ids = struct.unpack_from(f">{id_count}i", data, pos)
        print(f"version={self.version} names={name_count} ways={way_count} tiles={tile_count} "
              f"tagged={sum(1 for w in self.ways if w[0] or w[1])}")

    def way_points(self, way):
        pos, count = way[5], way[6]
        lat = lon = 0
        out = []
        for _ in range(count):
            d_lat, pos = read_varint(self.points, pos)
            d_lon, pos = read_varint(self.points, pos)
            lat += d_lat
            lon += d_lon
            out.append((lat / 1e6, lon / 1e6))
        return out

    def nearby(self, lat, lon, radius=40.0):
        key = (int(math.floor((lat + 90) / self.tile_deg)), int(math.floor((lon + 180) / self.tile_deg)))
        start, count = self.tiles.get(key, (0, 0))
        found = []
        for way_id in self.tile_ids[start:start + count]:
            way = self.ways[way_id]
            dist = min(segment_distance(lat, lon, a, b) for a, b in zip(self.way_points(way), self.way_points(way)[1:]))
            if dist <= radius:
                name = self.names[way[4]] if way[4] >= 0 else ""
                found.append((round(dist, 1), way[0], way[1], way[2], way[3], name))
        return sorted(found)


def segment_distance(lat, lon, a, b):
    k = 111_320.0
    kx = k * math.cos(math.radians(lat))
    ax, ay = (a[1] - lon) * kx, (a[0] - lat) * k
    bx, by = (b[1] - lon) * kx, (b[0] - lat) * k
    dx, dy = bx - ax, by - ay
    length_sq = dx * dx + dy * dy
    t = 0.0 if length_sq == 0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / length_sq))
    return math.hypot(ax + t * dx, ay + t * dy)


if __name__ == "__main__":
    pack = Pack(sys.argv[1])
    for arg in sys.argv[2:]:
        lat, lon = map(float, arg.split(","))
        print(f"{lat},{lon}:")
        for row in pack.nearby(lat, lon):
            print("   dist={} fwd={} bwd={} dir={} class={} name={}".format(*row))
