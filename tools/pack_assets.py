#!/usr/bin/env python3
"""Pack optimized GLB models into the repo as base64 text chunks.

Why: the GitHub connector used for pushes accepts UTF-8 text only
(16 MiB per snapshot), and no Release-asset upload tool is available.
So the binary models live in assets/pack/ as .b64 chunks with a
SHA-256 manifest; render/build.gradle.kts decodes them into
render/src/main/assets/models/ before every build. Anyone cloning
the repo gets the real models with a normal Gradle build — no
manual step, nothing kept only on one machine.

Usage: python3 tools/pack_assets.py
Reads render/src/main/assets/models/*.glb, writes assets/pack/.
"""
import base64
import hashlib
import json
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MODELS = os.path.join(ROOT, "render/src/main/assets/models")
PACK = os.path.join(ROOT, "assets/pack")
CHUNK = 1_000_000  # push tooling rejects ~5MB+ request bodies (HTTP 413)  # bytes of base64 text per chunk file


def main() -> None:
    os.makedirs(PACK, exist_ok=True)
    for old in os.listdir(PACK):
        os.remove(os.path.join(PACK, old))
    manifest = {"version": 1, "files": []}
    total = 0
    for name in sorted(os.listdir(MODELS)):
        if not name.endswith(".glb"):
            continue
        data = open(os.path.join(MODELS, name), "rb").read()
        b64 = base64.b64encode(data).decode("ascii")
        chunks = []
        for i in range(0, len(b64), CHUNK):
            chunk_name = f"{name}.{i // CHUNK:02d}.b64"
            with open(os.path.join(PACK, chunk_name), "w") as fh:
                fh.write(b64[i:i + CHUNK] + "\n")
            chunks.append(chunk_name)
        manifest["files"].append({
            "name": name,
            "bytes": len(data),
            "sha256": hashlib.sha256(data).hexdigest(),
            "chunks": chunks,
        })
        total += len(data)
        print(f"{name}: {len(data)/1e6:.2f} MB -> {len(chunks)} chunk(s)")
    with open(os.path.join(PACK, "manifest.json"), "w") as fh:
        json.dump(manifest, fh, indent=1)
        fh.write("\n")
    print(f"total {total/1e6:.2f} MB in {len(manifest['files'])} models")


if __name__ == "__main__":
    main()
