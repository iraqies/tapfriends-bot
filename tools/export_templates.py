"""Export bomb/skull templates + masks as raw binary files for the app.

Outputs (40x40 RGB, row-major):
  assets/bomb.tpl   assets/bomb.mask   assets/skull.tpl   assets/skull.mask
"""
import os
import sys
import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cv_prototype import find_holes, extract_roi, make_ref_roi, FRAMES_DIR

OUT = os.path.join(
    os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
    "app", "src", "main", "assets",
)
os.makedirs(OUT, exist_ok=True)

cal = cv2.imread(os.path.join(FRAMES_DIR, "frame_05.jpg"))
holes = find_holes(cal)
refs = [make_ref_roi(cal, h) for h in holes]


def load(f, i):
    return extract_roi(cv2.imread(os.path.join(FRAMES_DIR, f)), holes[i])


def obj_mask(roi, ref, thr=90):
    a = cv2.resize(roi, (40, 40)).astype(np.int32)
    b = cv2.resize(ref, (40, 40)).astype(np.int32)
    return np.abs(a - b).sum(axis=2) > thr


def export(name, instances):
    mask = np.zeros((40, 40), bool)
    tpls = []
    for f, i in instances:
        roi = load(f, i)
        mask |= obj_mask(roi, refs[i])
        tpls.append(cv2.resize(roi, (40, 40)))
    tpl = np.mean(tpls, axis=0)  # BGR float
    # convert BGR -> RGB for the Java side
    rgb = tpl[:, :, ::-1]
    with open(os.path.join(OUT, f"{name}.tpl"), "wb") as fh:
        fh.write(np.clip(rgb, 0, 255).astype(np.uint8).tobytes())
    with open(os.path.join(OUT, f"{name}.mask"), "wb") as fh:
        fh.write(mask.astype(np.uint8).tobytes())
    print(f"{name}: tpl {rgb.shape} mask px {mask.sum()}")


export("bomb", [("frame_20.jpg", 6), ("frame_21.jpg", 6), ("frame_25.jpg", 4)])
export("skull", [("frame_23.jpg", 8)])
print("written to", OUT)
