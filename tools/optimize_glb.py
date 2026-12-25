#!/usr/bin/env python3
"""Optimize the racing game's GLB assets (local only, re-runnable).

Reads the original GLBs from ~/workspace/user/files/ and writes cleaned,
optimized copies to render/src/main/assets/models/, plus a results table
in assets/OPTIMIZED.md.

What it does
------------
1. Embedded textures: downscale to max 512 px on the long side and
   re-encode. Opaque color/data maps -> JPEG q82; images with a real
   alpha channel (transparency or a data channel, e.g. specular alpha)
   and normal maps -> PNG so alpha/normal data survives. JPEG/PNG are
   the only core-glTF image types (WebP would need EXT_texture_webp,
   which the current loader does not declare), so no WebP.
   If re-encoding would not shrink an already-small image, the original
   bytes are kept.
2. Extracts individual vehicles from free_low_poly_vehicles_pack into
   standalone GLBs containing only that vehicle's nodes (body + its
   wheel sibling nodes), recentered so XZ is centered on the origin and
   the lowest point sits at Y=0. Wheel nodes keep their names so the
   renderer can spin/steer them later.
3. porsche_911 (652k tris, garage only): vertex-clustering decimation
   down to ~60k tris (the garage HIGH budget in docs/ASSETS.md), since
   no blender/gltfpack is available here. Normals are averaged per
   cluster, positions become cluster centroids.
4. Validates every output: GLB header/chunks, bufferView/accessor
   bounds, index ranges, image decodability, triangle counts.

Usage:  python3 tools/optimize_glb.py [--src DIR] [--out DIR]
Deps:   Pillow, numpy (both already on this machine).
"""

import argparse
import copy
import io
import json
import math
import os
import struct
import sys

import numpy as np
from PIL import Image

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_SRC = os.path.expanduser("~/workspace/user/files")
DEFAULT_OUT = os.path.join(REPO, "render/src/main/assets/models")
REPORT = os.path.join(REPO, "assets/OPTIMIZED.md")

MAX_TEX = 512          # px, long side, cars + environment (per task)
JPEG_QUALITY = 82
PORSCHE_TARGET_TRIS = 60_000

# output name -> source filename in --src
WHOLE_FILES = {
    # cars
    "sports_car": "sports_car_10_xcz4.glb",
    "sports_car_lowpoly": "low-poly_sports_car_free_12_p8ju.glb",
    "sedan": "low-poly_sedan_car_23_am56.glb",
    "audi_r8": "low_poly_audi_r8_11_cl3v.glb",
    "phoenix": "phoenix_455_71_-_low_poly_model_16_kjpm.glb",
    "porsche_911": "free_porsche_911_carrera_4s_19_z034.glb",
    # environment
    "tree": "low_poly_tree_-_game-ready__free_download_25_yle8.glb",
    "city_lights": "low_poly_city_lights_13_cpkj.glb",
    "tunnel": "tunnel_road_14_x5kb.glb",
    "gas_station": "low-poly_gas_station__game-ready_3d_environment_22_kyfj.glb",
    "police_station": "police_station_21_ixsu.glb",
    "storefront": "free_simple_storefront_interior_pack_20_rlli.glb",
    "night_city": "low_poly_night_city_building_skyline_17_gq1m.glb",
    "office_building": "modern_office_building_26_593s.glb",
    "road_signs": "road_signs_27_oiew.glb",
    "bridge": "american_road_bridge_29_faqc.glb",
    "city_roads": "modular_city_road_pack__game_ready_24_96g5.glb",
}

PACK_FILE = "free_low_poly_vehicles_pack_15_t7pm.glb"
# output name -> body node name inside the pack (wheels are siblings
# named "<body> wheel ...", not children of the body)
PACK_VEHICLES = {
    "sedan_pack": "Sedan",
    "hatchback": "Hatchback",
    "suv": "SUV",
    "pickup": "Pickup",
    "muscle": "Muscle",
    "muscle_2": "Muscle 2",
    "roadster": "Roadster",
    "monster_truck": "Monster Truck",
    "police_sports": "Police Sports",
}

# Proposed mapping of the 12 catalog cars onto output files.
CATALOG = [
    ("starter", "hatchback", "خفيفة جدًا، بداية مناسبة"),
    ("hatch", "sedan_pack", "من الحزمة؛ أو تبادل مع starter"),
    ("sedan", "sedan", "السيدان المفصلة"),
    ("sport", "sports_car", ""),
    ("drift", "muscle_2", "عضلات خفيفة تنفع دريفت"),
    ("muscle", "phoenix", "الأقوى بصريًا؛ LOD على المتوسط (26k)"),
    ("classic", "muscle", "شكل كلاسيكي من الحزمة"),
    ("rally", "pickup", "أو suv / monster_truck لوضع أوف-رود"),
    ("gt", "sports_car_lowpoly", "خامات مضغوطة الآن"),
    ("drift_pro", "roadster", ""),
    ("supercar", "audi_r8", "33k: لاعب HIGH أو LOD 12k متوسط"),
    ("hyper", "porsche_911", "جراج فقط حتى بعد التخفيف (~60k)؛ لا تدخل سباقًا"),
]

# ---------------------------------------------------------------- GLB IO

def read_glb(path):
    data = open(path, "rb").read()
    if data[:4] != b"glTF":
        raise ValueError(f"{path}: not a GLB")
    version, length = struct.unpack("<II", data[4:12])
    if version != 2 or length != len(data):
        raise ValueError(f"{path}: bad header v{version} len {length}/{len(data)}")
    jlen, jtype = struct.unpack("<I4s", data[12:20])
    if jtype != b"JSON":
        raise ValueError(f"{path}: first chunk is not JSON")
    gltf = json.loads(data[20:20 + jlen])
    rest = data[20 + jlen:]
    bin_chunk = b""
    if rest:
        blen, btype = struct.unpack("<I4s", rest[:8])
        if btype != b"BIN\x00":
            raise ValueError(f"{path}: second chunk is not BIN")
        bin_chunk = rest[8:8 + blen]
    return gltf, bin_chunk, len(data)


def write_glb(path, gltf, bin_chunk):
    js = json.dumps(gltf, separators=(",", ":"), ensure_ascii=False).encode()
    js += b" " * (-len(js) % 4)
    bin_chunk = bin_chunk + b"\x00" * (-len(bin_chunk) % 4)
    total = 12 + 8 + len(js) + 8 + len(bin_chunk)
    with open(path, "wb") as f:
        f.write(struct.pack("<4sII", b"glTF", 2, total))
        f.write(struct.pack("<I4s", len(js), b"JSON") + js)
        f.write(struct.pack("<I4s", len(bin_chunk), b"BIN\x00") + bin_chunk)
    return total


def rebuild_bin(gltf, blobs):
    """blobs: {old bufferView index: bytes}. Rewrites offsets in place
    (bufferViews not in blobs are dropped by caller beforehand) and
    returns the new BIN chunk. bufferViews list order is preserved."""
    out = bytearray()
    for i, bv in enumerate(gltf["bufferViews"]):
        blob = blobs[i]
        out += b"\x00" * (-len(out) % 4)
        bv["byteOffset"] = len(out)
        bv["byteLength"] = len(blob)
        out += blob
    gltf["buffers"] = [{"byteLength": len(out)}]
    return bytes(out)


def bv_bytes(gltf, bin_chunk, index):
    bv = gltf["bufferViews"][index]
    off = bv.get("byteOffset", 0)
    return bin_chunk[off:off + bv["byteLength"]]


def all_blobs(gltf, bin_chunk):
    return {i: bv_bytes(gltf, bin_chunk, i)
            for i in range(len(gltf.get("bufferViews", [])))}


def tri_count(gltf):
    total = 0
    for mesh in gltf.get("meshes", []):
        for prim in mesh["primitives"]:
            if prim.get("mode", 4) != 4:
                continue
            if "indices" in prim:
                total += gltf["accessors"][prim["indices"]]["count"] // 3
            else:
                total += gltf["accessors"][prim["attributes"]["POSITION"]]["count"] // 3
    return total

# ---------------------------------------------------------------- images

def image_roles(gltf):
    """image index -> set of texture slot names referencing it."""
    tex_roles = {}

    def walk(obj):
        if isinstance(obj, dict):
            for k, v in obj.items():
                if k.endswith("Texture") and isinstance(v, dict) and "index" in v:
                    tex_roles.setdefault(v["index"], set()).add(k)
                walk(v)
        elif isinstance(obj, list):
            for v in obj:
                walk(v)

    walk(gltf.get("materials", []))
    roles = {}
    for ti, slots in tex_roles.items():
        if ti < len(gltf.get("textures", [])):
            src = gltf["textures"][ti].get("source")
            if src is not None:
                roles.setdefault(src, set()).update(slots)
    return roles


def has_alpha_channel(pic):
    return pic.mode in ("RGBA", "LA", "PA") or (
        pic.mode == "P" and "transparency" in pic.info)


def optimize_images(gltf, blobs):
    """Re-encode embedded images in place (blobs dict). Returns stats."""
    roles = image_roles(gltf)
    stats = {"images": 0, "resized": 0, "jpeg": 0, "png": 0, "kept": 0}
    for i, img in enumerate(gltf.get("images", [])):
        if "bufferView" not in img:
            continue  # external URI image; none in our assets
        raw = blobs[img["bufferView"]]
        pic = Image.open(io.BytesIO(raw))
        pic.load()
        stats["images"] += 1
        resized = max(pic.size) > MAX_TEX
        if resized:
            scale = MAX_TEX / max(pic.size)
            new_size = (max(1, round(pic.width * scale)),
                        max(1, round(pic.height * scale)))
            pic = pic.resize(new_size, Image.LANCZOS)
            stats["resized"] += 1
        slots = roles.get(i, set())
        keep_alpha = has_alpha_channel(pic)
        is_normal = any("normalTexture" in s.lower() or s == "normalTexture"
                        for s in slots)
        buf = io.BytesIO()
        if keep_alpha:
            rgba = pic.convert("RGBA")
            rgba.save(buf, "PNG", optimize=True)
            # palette-quantized variant is usually far smaller; keep the
            # smaller of the two (256 colors incl. alpha levels)
            qbuf = io.BytesIO()
            rgba.quantize(colors=256, method=Image.FASTOCTREE).save(
                qbuf, "PNG", optimize=True)
            if len(qbuf.getvalue()) < len(buf.getvalue()):
                buf = qbuf
            mime = "image/png"
        elif is_normal:
            pic.convert("RGB").save(buf, "PNG", optimize=True)
            mime = "image/png"
        else:
            pic.convert("RGB").save(buf, "JPEG", quality=JPEG_QUALITY,
                                    optimize=True)
            mime = "image/jpeg"
        new = buf.getvalue()
        if not resized and len(new) >= len(raw):
            stats["kept"] += 1
            continue
        blobs[img["bufferView"]] = new
        img["mimeType"] = mime
        stats["jpeg" if mime == "image/jpeg" else "png"] += 1
    return stats

# ---------------------------------------------------------------- matrices
# Row-major 4x4 as nested lists internally; glTF matrices are column-major.

def mat_from_column_major(m):
    return [[m[c * 4 + r] for c in range(4)] for r in range(4)]


def mat_to_column_major(m):
    return [m[r][c] for c in range(4) for r in range(4)]


def mat_mul(a, b):
    return [[sum(a[r][k] * b[k][c] for k in range(4)) for c in range(4)]
            for r in range(4)]


def node_local_matrix(node):
    if "matrix" in node:
        return mat_from_column_major(node["matrix"])
    t = node.get("translation", [0, 0, 0])
    q = node.get("rotation", [0, 0, 0, 1])
    s = node.get("scale", [1, 1, 1])
    x, y, z, w = q
    r = [
        [1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
        [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
        [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)],
    ]
    return [[r[0][0] * s[0], r[0][1] * s[1], r[0][2] * s[2], t[0]],
            [r[1][0] * s[0], r[1][1] * s[1], r[1][2] * s[2], t[1]],
            [r[2][0] * s[0], r[2][1] * s[1], r[2][2] * s[2], t[2]],
            [0, 0, 0, 1]]


def transform_point(m, p):
    return [m[r][0] * p[0] + m[r][1] * p[1] + m[r][2] * p[2] + m[r][3]
            for r in range(3)]

# ---------------------------------------------------------------- extraction

def extract_vehicle(gltf, bin_chunk, body_name):
    """Return a new glTF dict + blobs containing only one pack vehicle,
    recentered (XZ centered, min Y = 0)."""
    nodes = gltf["nodes"]
    # find the body node and its wheel siblings (same parent)
    parent = {}
    for i, n in enumerate(nodes):
        for c in n.get("children", []):
            parent[c] = i
    body = next((i for i, n in enumerate(nodes) if n.get("name") == body_name),
                None)
    if body is None:
        raise ValueError(f"vehicle {body_name!r} not found in pack")
    siblings = nodes[parent[body]].get("children", []) if body in parent else [body]
    parts = [body] + [i for i in siblings
                      if i != body and (nodes[i].get("name") or "")
                      .startswith(body_name + " wheel")]
    if len(parts) < 5:
        raise ValueError(f"{body_name}: expected body + 4 wheels, got {len(parts)}")

    # ancestor chain matrix (Sketchfab wrappers: rotation + 0.01 scale)
    chain = []
    cur = parent.get(body)
    while cur is not None:
        chain.append(cur)
        cur = parent.get(cur)
    ancestor = [[1 if r == c else 0 for c in range(4)] for r in range(4)]
    for idx in reversed(chain):
        ancestor = mat_mul(ancestor, node_local_matrix(nodes[idx]))

    # world bbox over all part subtrees (POSITION min/max corners)
    part_world = {p: mat_mul(ancestor, node_local_matrix(nodes[p])) for p in parts}

    def subtree(root):
        order, stack = [], [root]
        while stack:
            i = stack.pop()
            order.append(i)
            stack.extend(reversed(nodes[i].get("children", [])))
        return order

    mn = [math.inf] * 3
    mx = [-math.inf] * 3
    for p in parts:
        for i in subtree(p):
            if "mesh" not in nodes[i]:
                continue
            # child mesh nodes in this pack carry no own transform, but
            # compose properly anyway relative to the part root
            rel = [[1 if r == c else 0 for c in range(4)] for r in range(4)]
            path, cur = [], i
            while cur != p:
                path.append(cur)
                cur = parent[cur]
            for idx in reversed(path):
                rel = mat_mul(rel, node_local_matrix(nodes[idx]))
            world = mat_mul(part_world[p], rel)
            for prim in gltf["meshes"][nodes[i]["mesh"]]["primitives"]:
                acc = gltf["accessors"][prim["attributes"]["POSITION"]]
                for cx in (acc["min"][0], acc["max"][0]):
                    for cy in (acc["min"][1], acc["max"][1]):
                        for cz in (acc["min"][2], acc["max"][2]):
                            w = transform_point(world, [cx, cy, cz])
                            for k in range(3):
                                mn[k] = min(mn[k], w[k])
                                mx[k] = max(mx[k], w[k])
    offset = [-(mn[0] + mx[0]) / 2, -mn[1], -(mn[2] + mx[2]) / 2]

    # collect everything reachable from the parts
    keep_nodes = []
    for p in parts:
        keep_nodes.extend(subtree(p))
    node_map = {old: new for new, old in enumerate(keep_nodes)}

    mesh_ids, mat_ids, acc_ids = [], [], []
    for i in keep_nodes:
        if "mesh" in nodes[i] and nodes[i]["mesh"] not in mesh_ids:
            mesh_ids.append(nodes[i]["mesh"])
    for mid in mesh_ids:
        for prim in gltf["meshes"][mid]["primitives"]:
            if "material" in prim and prim["material"] not in mat_ids:
                mat_ids.append(prim["material"])
            for acc in list(prim["attributes"].values()) + \
                    ([prim["indices"]] if "indices" in prim else []):
                if acc not in acc_ids:
                    acc_ids.append(acc)
            for target in prim.get("targets", []):
                for acc in target.values():
                    if acc not in acc_ids:
                        acc_ids.append(acc)
    mesh_map = {o: n for n, o in enumerate(mesh_ids)}
    mat_map = {o: n for n, o in enumerate(mat_ids)}
    acc_map = {o: n for n, o in enumerate(acc_ids)}

    # textures/images/samplers referenced by kept materials
    tex_ids = []

    def collect_tex(obj):
        if isinstance(obj, dict):
            for k, v in obj.items():
                if k.endswith("Texture") and isinstance(v, dict) and "index" in v:
                    if v["index"] not in tex_ids:
                        tex_ids.append(v["index"])
                collect_tex(v)
        elif isinstance(obj, list):
            for v in obj:
                collect_tex(v)

    for mid in mat_ids:
        collect_tex(gltf["materials"][mid])
    tex_map = {o: n for n, o in enumerate(tex_ids)}
    img_ids, sampler_ids = [], []
    for t in tex_ids:
        tex = gltf["textures"][t]
        if "source" in tex and tex["source"] not in img_ids:
            img_ids.append(tex["source"])
        if "sampler" in tex and tex["sampler"] not in sampler_ids:
            sampler_ids.append(tex["sampler"])
    img_map = {o: n for n, o in enumerate(img_ids)}
    sampler_map = {o: n for n, o in enumerate(sampler_ids)}

    # Accessors in the pack share a few huge interleaved bufferViews with
    # every other vehicle, so each kept accessor is repacked tightly into
    # its own bufferView instead of copying the shared blob.
    for a in acc_ids:
        if "sparse" in gltf["accessors"][a]:
            raise ValueError("sparse accessors not supported in extraction")
    img_bv_ids = []
    for im in img_ids:
        bv = gltf["images"][im].get("bufferView")
        if bv is not None and bv not in img_bv_ids:
            img_bv_ids.append(bv)
    bv_map = {o: len(acc_ids) + n for n, o in enumerate(img_bv_ids)}

    def remap_textures(obj):
        if isinstance(obj, dict):
            return {k: ({"index": tex_map[v["index"]],
                         **{kk: vv for kk, vv in v.items() if kk != "index"}}
                        if k.endswith("Texture") and isinstance(v, dict)
                        and "index" in v else remap_textures(v))
                    for k, v in obj.items()}
        if isinstance(obj, list):
            return [remap_textures(v) for v in obj]
        return obj

    new = {"asset": copy.deepcopy(gltf["asset"]), "scene": 0,
           "scenes": [{"name": body_name,
                       "nodes": [node_map[p] for p in parts]}]}
    for key in ("extensionsUsed", "extensionsRequired"):
        if key in gltf:
            new[key] = copy.deepcopy(gltf[key])

    new_nodes = []
    for old in keep_nodes:
        n = copy.deepcopy(nodes[old])
        n.pop("skin", None)
        n.pop("camera", None)
        if "children" in n:
            n["children"] = [node_map[c] for c in n["children"]]
        if "mesh" in n:
            n["mesh"] = mesh_map[n["mesh"]]
        if old in part_world:
            m = copy.deepcopy(part_world[old])
            for r in range(3):
                m[r][3] += offset[r]
            for k in ("translation", "rotation", "scale"):
                n.pop(k, None)
            n["matrix"] = mat_to_column_major(m)
        new_nodes.append(n)
    new["nodes"] = new_nodes

    new_meshes = []
    for old in mesh_ids:
        mesh = copy.deepcopy(gltf["meshes"][old])
        for prim in mesh["primitives"]:
            prim["attributes"] = {k: acc_map[v]
                                  for k, v in prim["attributes"].items()}
            if "indices" in prim:
                prim["indices"] = acc_map[prim["indices"]]
            if "material" in prim:
                prim["material"] = mat_map[prim["material"]]
            for target in prim.get("targets", []):
                for k in target:
                    target[k] = acc_map[target[k]]
        new_meshes.append(mesh)
    new["meshes"] = new_meshes

    if mat_ids:
        new["materials"] = [remap_textures(copy.deepcopy(gltf["materials"][m]))
                            for m in mat_ids]
    if tex_ids:
        new_tex = []
        for t in tex_ids:
            tex = copy.deepcopy(gltf["textures"][t])
            if "source" in tex:
                tex["source"] = img_map[tex["source"]]
            if "sampler" in tex:
                tex["sampler"] = sampler_map[tex["sampler"]]
            new_tex.append(tex)
        new["textures"] = new_tex
    if img_ids:
        new_img = []
        for im in img_ids:
            img = copy.deepcopy(gltf["images"][im])
            if "bufferView" in img:
                img["bufferView"] = bv_map[img["bufferView"]]
            new_img.append(img)
        new["images"] = new_img
    if sampler_ids:
        new["samplers"] = [copy.deepcopy(gltf["samplers"][s])
                           for s in sampler_ids]

    new_acc = []
    new_bvs = []
    blobs = {}
    for n, a in enumerate(acc_ids):
        acc = copy.deepcopy(gltf["accessors"][a])
        data = read_accessor(gltf, bin_chunk, a)
        blob = data.tobytes()
        acc["bufferView"] = n
        acc.pop("byteOffset", None)
        new_acc.append(acc)
        new_bvs.append({"buffer": 0, "byteLength": len(blob)})
        blobs[n] = blob
    new["accessors"] = new_acc
    for b in img_bv_ids:
        new_bvs.append(copy.deepcopy(gltf["bufferViews"][b]))
        blobs[bv_map[b]] = bv_bytes(gltf, bin_chunk, b)
    new["bufferViews"] = new_bvs
    size = [mx[k] - mn[k] for k in range(3)]
    return new, blobs, size

# ---------------------------------------------------------------- decimation

COMP = {5120: ("b", 1), 5121: ("B", 1), 5122: ("h", 2), 5123: ("H", 2),
        5125: ("I", 4), 5126: ("f", 4)}
TYPE_N = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4, "MAT4": 16}


def read_accessor(gltf, bin_chunk, index):
    acc = gltf["accessors"][index]
    fmt, size = COMP[acc["componentType"]]
    n = TYPE_N[acc["type"]]
    bv = gltf["bufferViews"][acc["bufferView"]]
    stride = bv.get("byteStride", size * n)
    base = bv.get("byteOffset", 0) + acc.get("byteOffset", 0)
    dt = np.dtype("<" + fmt)
    raw = np.frombuffer(bin_chunk, dtype=np.uint8,
                        count=stride * (acc["count"] - 1) + size * n,
                        offset=base)
    view = np.lib.stride_tricks.as_strided(
        raw, shape=(acc["count"], size * n), strides=(stride, 1))
    return view.copy().view(dt).reshape(acc["count"], n)


def decimate(gltf, bin_chunk, blobs, target_tris):
    """Vertex-clustering decimation of every primitive. Appends new
    accessors/bufferViews; returns (tris_before, tris_after)."""
    prims = [(mi, pi, prim) for mi, mesh in enumerate(gltf["meshes"])
             for pi, prim in enumerate(mesh["primitives"])]
    data = []
    mn = np.array([math.inf] * 3)
    mx = np.array([-math.inf] * 3)
    for _, _, prim in prims:
        pos = read_accessor(gltf, bin_chunk,
                            prim["attributes"]["POSITION"]).astype(np.float64)
        idx = read_accessor(gltf, bin_chunk, prim["indices"]).ravel().astype(np.int64)
        attrs = {}
        for name, ai in prim["attributes"].items():
            acc = gltf["accessors"][ai]
            if acc["componentType"] != 5126:
                raise ValueError(f"decimation: attribute {name} not float32")
            attrs[name] = read_accessor(gltf, bin_chunk, ai).astype(np.float64)
        data.append((pos, idx, attrs))
        mn = np.minimum(mn, pos.min(axis=0))
        mx = np.maximum(mx, pos.max(axis=0))
    diag = float(np.linalg.norm(mx - mn))

    def cluster(pos, idx, attrs, cell):
        keys = np.floor((pos - mn) / cell).astype(np.int64)
        _, first, inverse = np.unique(keys, axis=0, return_index=True,
                                      return_inverse=True)
        n_cells = len(first)
        counts = np.bincount(inverse, minlength=n_cells).astype(np.float64)
        new_attrs = {}
        for name, arr in attrs.items():
            if name == "POSITION":
                summed = np.zeros((n_cells, 3))
                np.add.at(summed, inverse, arr)
                new_attrs[name] = summed / counts[:, None]
            elif name == "NORMAL":
                summed = np.zeros((n_cells, 3))
                np.add.at(summed, inverse, arr)
                lens = np.linalg.norm(summed, axis=1, keepdims=True)
                lens[lens == 0] = 1
                new_attrs[name] = summed / lens
            else:
                new_attrs[name] = arr[first]
        tris = inverse[idx].reshape(-1, 3)
        tris = tris[(tris[:, 0] != tris[:, 1]) & (tris[:, 1] != tris[:, 2])
                    & (tris[:, 0] != tris[:, 2])]
        tris = np.unique(np.sort(tris, axis=1), axis=0)
        # keep only referenced cells
        used, remap = np.unique(tris, return_inverse=True)
        tris = remap.reshape(-1, 3)
        new_attrs = {k: v[used] for k, v in new_attrs.items()}
        return new_attrs, tris

    def total_tris(cell):
        total = 0
        for pos, idx, _ in data:
            keys = np.floor((pos - mn) / cell).astype(np.int64)
            _, inverse = np.unique(keys, axis=0, return_inverse=True)
            tris = inverse[idx].reshape(-1, 3)
            tris = tris[(tris[:, 0] != tris[:, 1]) & (tris[:, 1] != tris[:, 2])
                        & (tris[:, 0] != tris[:, 2])]
            total += len(np.unique(np.sort(tris, axis=1), axis=0))
        return total

    lo, hi = diag * 1e-5, diag * 0.2  # cell size bounds
    for _ in range(20):
        mid = math.sqrt(lo * hi)
        if total_tris(mid) > target_tris:
            lo = mid
        else:
            hi = mid
    cell = hi

    tris_after = 0
    for (mi, pi, prim), (pos, idx, attrs) in zip(prims, data):
        new_attrs, tris = cluster(pos, idx, attrs, cell)
        tris_after += len(tris)
        for name, arr in new_attrs.items():
            blob = arr.astype("<f4").tobytes()
            bv_i = len(gltf["bufferViews"])
            gltf["bufferViews"].append({"buffer": 0, "byteLength": len(blob)})
            blobs[bv_i] = blob
            old = gltf["accessors"][prim["attributes"][name]]
            acc = {"bufferView": bv_i, "componentType": 5126,
                   "count": len(arr), "type": old["type"]}
            if name == "POSITION":
                acc["min"] = arr.min(axis=0).tolist()
                acc["max"] = arr.max(axis=0).tolist()
            if old.get("normalized"):
                acc["normalized"] = True
            prim["attributes"][name] = len(gltf["accessors"])
            gltf["accessors"].append(acc)
        blob = tris.astype("<u4").tobytes()
        bv_i = len(gltf["bufferViews"])
        gltf["bufferViews"].append({"buffer": 0, "byteLength": len(blob)})
        blobs[bv_i] = blob
        prim["indices"] = len(gltf["accessors"])
        gltf["accessors"].append({"bufferView": bv_i, "componentType": 5125,
                                  "count": int(tris.size), "type": "SCALAR"})
    return tris_after

def prune_unused(gltf, blobs):
    """Drop accessors/bufferViews nothing references (e.g. the original
    geometry after decimation) and remap indices. Returns new blobs."""
    used_acc = set()
    for mesh in gltf.get("meshes", []):
        for prim in mesh["primitives"]:
            used_acc.update(prim["attributes"].values())
            if "indices" in prim:
                used_acc.add(prim["indices"])
            for target in prim.get("targets", []):
                used_acc.update(target.values())
    for skin in gltf.get("skins", []):
        if "inverseBindMatrices" in skin:
            used_acc.add(skin["inverseBindMatrices"])
    for anim in gltf.get("animations", []):
        for sampler in anim.get("samplers", []):
            used_acc.add(sampler["input"])
            used_acc.add(sampler["output"])
    for node in gltf.get("nodes", []):
        inst = node.get("extensions", {}).get("EXT_mesh_gpu_instancing", {})
        used_acc.update(inst.get("attributes", {}).values())
    acc_ids = sorted(used_acc)
    acc_map = {o: n for n, o in enumerate(acc_ids)}

    used_bv = set()
    for a in acc_ids:
        acc = gltf["accessors"][a]
        if "bufferView" in acc:
            used_bv.add(acc["bufferView"])
        if "sparse" in acc:
            used_bv.add(acc["sparse"]["indices"]["bufferView"])
            used_bv.add(acc["sparse"]["values"]["bufferView"])
    for img in gltf.get("images", []):
        if "bufferView" in img:
            used_bv.add(img["bufferView"])
    bv_ids = sorted(used_bv)
    bv_map = {o: n for n, o in enumerate(bv_ids)}

    for mesh in gltf.get("meshes", []):
        for prim in mesh["primitives"]:
            prim["attributes"] = {k: acc_map[v]
                                  for k, v in prim["attributes"].items()}
            if "indices" in prim:
                prim["indices"] = acc_map[prim["indices"]]
            for target in prim.get("targets", []):
                for k in target:
                    target[k] = acc_map[target[k]]
    for skin in gltf.get("skins", []):
        if "inverseBindMatrices" in skin:
            skin["inverseBindMatrices"] = acc_map[skin["inverseBindMatrices"]]
    for anim in gltf.get("animations", []):
        for sampler in anim.get("samplers", []):
            sampler["input"] = acc_map[sampler["input"]]
            sampler["output"] = acc_map[sampler["output"]]
    for node in gltf.get("nodes", []):
        inst = node.get("extensions", {}).get("EXT_mesh_gpu_instancing", {})
        if "attributes" in inst:
            inst["attributes"] = {k: acc_map[v]
                                  for k, v in inst["attributes"].items()}
    for img in gltf.get("images", []):
        if "bufferView" in img:
            img["bufferView"] = bv_map[img["bufferView"]]
    new_acc = []
    for a in acc_ids:
        acc = gltf["accessors"][a]
        if "bufferView" in acc:
            acc["bufferView"] = bv_map[acc["bufferView"]]
        if "sparse" in acc:
            acc["sparse"]["indices"]["bufferView"] = \
                bv_map[acc["sparse"]["indices"]["bufferView"]]
            acc["sparse"]["values"]["bufferView"] = \
                bv_map[acc["sparse"]["values"]["bufferView"]]
        new_acc.append(acc)
    gltf["accessors"] = new_acc
    gltf["bufferViews"] = [gltf["bufferViews"][b] for b in bv_ids]
    return {bv_map[b]: blobs[b] for b in bv_ids}


# ---------------------------------------------------------------- validation

def validate(path):
    gltf, bin_chunk, size = read_glb(path)
    for i, bv in enumerate(gltf.get("bufferViews", [])):
        assert bv.get("buffer", 0) == 0, f"{path} bv{i} buffer"
        assert bv.get("byteOffset", 0) + bv["byteLength"] <= len(bin_chunk), \
            f"{path} bv{i} out of BIN range"
    for i, acc in enumerate(gltf.get("accessors", [])):
        if "bufferView" not in acc:
            continue
        bv = gltf["bufferViews"][acc["bufferView"]]
        fmt_size = COMP[acc["componentType"]][1] * TYPE_N[acc["type"]]
        stride = bv.get("byteStride", fmt_size)
        need = acc.get("byteOffset", 0) + stride * (acc["count"] - 1) + fmt_size \
            if acc["count"] else 0
        assert need <= bv["byteLength"], f"{path} accessor{i} exceeds bufferView"
    for mesh in gltf.get("meshes", []):
        for prim in mesh["primitives"]:
            nverts = gltf["accessors"][prim["attributes"]["POSITION"]]["count"]
            if "indices" in prim:
                idx = read_accessor(gltf, bin_chunk, prim["indices"])
                assert idx.size == 0 or int(idx.max()) < nverts, \
                    f"{path} index out of range"
            if "material" in prim:
                assert prim["material"] < len(gltf.get("materials", []))
    for node in gltf.get("nodes", []):
        for c in node.get("children", []):
            assert c < len(gltf["nodes"]), f"{path} child node out of range"
        if "mesh" in node:
            assert node["mesh"] < len(gltf["meshes"])
    for scene in gltf.get("scenes", []):
        for n in scene["nodes"]:
            assert n < len(gltf["nodes"])
    for img in gltf.get("images", []):
        if "bufferView" in img:
            raw = bv_bytes(gltf, bin_chunk, img["bufferView"])
            pic = Image.open(io.BytesIO(raw))
            pic.verify()
            assert img["mimeType"] in ("image/jpeg", "image/png"), img
    return gltf, size, tri_count(gltf)

# ---------------------------------------------------------------- main

def fmt_kb(n):
    return f"{n / 1024:,.0f} KB" if n < 1024 * 1024 else f"{n / 1048576:.2f} MB"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", default=DEFAULT_SRC)
    ap.add_argument("--out", default=DEFAULT_OUT)
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)
    rows = []  # (name, source, size_before, size_after, tris_before, tris_after, note)

    for name, src_name in WHOLE_FILES.items():
        src = os.path.join(args.src, src_name)
        gltf, bin_chunk, size_before = read_glb(src)
        tris_before = tri_count(gltf)
        blobs = all_blobs(gltf, bin_chunk)
        note = ""
        if name == "porsche_911":
            tris_after = decimate(gltf, bin_chunk, blobs, PORSCHE_TARGET_TRIS)
            note = f"تخفيف vertex-clustering من {tris_before:,} مثلث (جراج فقط)"
        stats = optimize_images(gltf, blobs)
        blobs = prune_unused(gltf, blobs)
        if stats["images"]:
            note = (note + " " if note else "") + \
                f"صور {stats['images']} (تصغير {stats['resized']}، " \
                f"JPEG {stats['jpeg']}، PNG {stats['png']}، كما هي {stats['kept']})"
        out_bin = rebuild_bin(gltf, blobs)
        out_path = os.path.join(args.out, name + ".glb")
        write_glb(out_path, gltf, out_bin)
        _, size_after, tris_after = validate(out_path)
        rows.append((name, src_name, size_before, size_after,
                     tris_before, tris_after, note))
        print(f"{name:18s} {fmt_kb(size_before):>10s} -> {fmt_kb(size_after):>10s}"
              f"  tris {tris_before:,} -> {tris_after:,}")

    pack_path = os.path.join(args.src, PACK_FILE)
    pack, pack_bin, pack_size = read_glb(pack_path)
    for name, body_name in PACK_VEHICLES.items():
        gltf, blobs, dims = extract_vehicle(pack, pack_bin, body_name)
        tris_before = tri_count(gltf)
        optimize_images(gltf, blobs)
        out_bin = rebuild_bin(gltf, blobs)
        out_path = os.path.join(args.out, name + ".glb")
        write_glb(out_path, gltf, out_bin)
        _, size_after, tris_after = validate(out_path)
        note = (f"مستخرجة من الحزمة «{body_name}» + عجلاتها، متمركزة عند الأصل؛ "
                f"الأبعاد {dims[0]:.2f}×{dims[1]:.2f}×{dims[2]:.2f}م")
        rows.append((name, PACK_FILE, None, size_after,
                     tris_before, tris_after, note))
        print(f"{name:18s} {'(pack)':>10s} -> {fmt_kb(size_after):>10s}"
              f"  tris {tris_after:,}  dims {dims[0]:.2f}x{dims[1]:.2f}x{dims[2]:.2f}")

    total_after = sum(r[3] for r in rows)
    total_before = sum(r[2] for r in rows if r[2]) + pack_size
    by_name = {r[0]: r for r in rows}

    lines = [
        "# الأصول المحسّنة — نتائج tools/optimize_glb.py",
        "",
        "تُولّد تلقائيًا بتشغيل `python3 tools/optimize_glb.py` (قابل لإعادة التشغيل؛",
        "يقرأ الأصول الأصلية من `~/workspace/user/files/` ويكتب في",
        "`render/src/main/assets/models/`). لا تُحرّر يدويًا.",
        "",
        "## ما تم",
        "",
        f"- الصور المدمجة: تصغير لحد أقصى {MAX_TEX}px للضلع الطويل (عربيات وبيئة).",
        f"  المعتمة -> JPEG بجودة {JPEG_QUALITY}؛ ذات قناة ألفا (شفافية أو قناة بيانات",
        "  مثل specular) وخرائط الـnormal -> PNG حفاظًا على البيانات. لا WebP:",
        "  glTF الأساسي لا يعرف إلا JPEG/PNG وWebP يحتاج EXT_texture_webp",
        "  غير معلن في المحمّل الحالي. صورة صغيرة أصلًا لا تُستبدل إن لم تصغر.",
        "- حزمة العربيات: كل عربية ملف مستقل بعقدها فقط (الجسم + عقد العجلات",
        "  الأربع بأسمائها، كانت إخوات للجسم لا أولاده)، متمركزة: XZ عند الأصل",
        "  وأدنى نقطة عند Y=0.",
        f"- porsche_911: تخفيف vertex-clustering من 652,660 إلى ~{PORSCHE_TARGET_TRIS:,}",
        "  مثلث (ميزانية جراج HIGH في docs/ASSETS.md)؛ لا blender/gltfpack على",
        "  الجهاز. تبقى جراج فقط، لا سباق.",
        "- كل ملف ناتج تم التحقق منه: ترويسة GLB وقطعها، حدود bufferViews/",
        "  accessors، مدى الفهارس، وفك كل صورة مدمجة.",
        "",
        "## النتائج",
        "",
        "| الملف | المصدر | الحجم قبل | بعد | مثلثات قبل | بعد | ملحوظة |",
        "|---|---|---|---|---|---|---|",
    ]
    for name, src_name, sb, sa, tb, ta, note in rows:
        lines.append(
            f"| `{name}.glb` | {src_name} | "
            f"{fmt_kb(sb) if sb else 'جزء من حزمة ' + fmt_kb(pack_size)} | "
            f"{fmt_kb(sa)} | {tb:,} | {ta:,} | {note} |")
    lines += [
        "",
        f"**المجموع: {fmt_kb(total_before)} قبل (الملفات الكاملة + الحزمة مرة واحدة) "
        f"-> {fmt_kb(total_after)} بعد** "
        f"({len(rows)} ملفًا في `render/src/main/assets/models/`).",
        "",
        "## خريطة مقترحة لعربيات الكتالوج الـ12",
        "",
        "| الكتالوج | الملف | مثلثات | ملحوظة |",
        "|---|---|---|---|",
    ]
    for slot, fname, note in CATALOG:
        lines.append(f"| {slot} | `{fname}.glb` | {by_name[fname][5]:,} | {note} |")
    lines += [
        "",
        "إضافات خارج الكتالوج (ترافيك/أوضاع خاصة): `suv.glb`، `monster_truck.glb`،",
        "`police_sports.glb` (مطاردة/ترافيك شرطة).",
        "",
        "## حدود معروفة",
        "",
        "- التخفيف clustering يفقد تفاصيل دقيقة (حواف حادة، شعارات)؛ البورش",
        "  للجراج فقط ولا تُحكم جودتها البصرية إلا على الجهاز.",
        "- JPEG على خرائط metallicRoughness/occlusion يحرّك القيم قليلًا؛",
        "  مقبول عند ميزانية 512px، والـnormal/الألفا محفوظة PNG.",
        "- الرندر الحالي لا يفك الخامات أصلًا (لون خامة + إضاءة)؛ الخامات",
        "  المضغوطة جاهزة لرندر OpenGL ES لاحقًا.",
        "- لم يُختبر أي ملف على الجهاز بعد؛ التحقق هنا بنيوي (GLB سليم،",
        "  فهارس وصور سليمة) لا بصري.",
        "- عربيات الحزمة أبعادها كبيرة/عريضة (عرض ~2.8م) كما في المصدر؛",
        "  لم تُعد تحجيمها هنا — التحجيم قرار الرندر/الكتالوج.",
        "- bridge فيه primitive خطوط (LINES، 118 رأسًا) بجانب المثلثات؛",
        "  عدد المثلثات أعلاه لا يشمله (MANIFEST القديم حسبه مثلثات).",
        "",
    ]
    with open(REPORT, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))
    print(f"\nTOTAL {fmt_kb(total_before)} -> {fmt_kb(total_after)} "
          f"({len(rows)} files); report: {REPORT}")


if __name__ == "__main__":
    sys.exit(main())
