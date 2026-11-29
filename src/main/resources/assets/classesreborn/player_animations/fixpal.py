#!/usr/bin/env python3
"""Usage: python3 fixpal.py <pal.animation.json> <offset_px>
Removes the leftover 'waist' bone and shifts the Y position of EVERY key on EVERY bone by offset_px.
Always starts from pal.animation.json.bak (your pristine export), so re-running with a new number is safe."""
import json, sys, shutil, os
path, off = sys.argv[1], float(sys.argv[2])
bak = path + ".bak"
if not os.path.exists(bak):
    shutil.copy(path, bak)
d = json.load(open(bak))
bones = d["animations"]["slide"]["bones"]
bones.pop("waist", None)
for ch in bones.values():
    for key in ch.get("position", {}).values():
        key["vector"][1] += off
json.dump(d, open(path, "w"), indent=2)
print("done: every position Y shifted by", off)
for t in sorted(bones["torso"]["position"], key=float):
    print(" torso", t, [round(v, 1) for v in bones["torso"]["position"][t]["vector"]])