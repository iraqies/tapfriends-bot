"""Test masked NCC: correlate only over the template's object pixels."""
import os
import sys
import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cv_prototype import find_holes, extract_roi, make_ref_roi, FRAMES_DIR

cal = cv2.imread(os.path.join(FRAMES_DIR, "frame_05.jpg"))
holes = find_holes(cal)
refs = [make_ref_roi(cal, h) for h in holes]


def load(f, i):
    return extract_roi(cv2.imread(os.path.join(FRAMES_DIR, f)), holes[i])


def obj_mask(roi, ref, thr=90):
    a = cv2.resize(roi, (40, 40)).astype(np.int32)
    b = cv2.resize(ref, (40, 40)).astype(np.int32)
    return np.abs(a - b).sum(axis=2) > thr


def masked_ncc(roi, tpl, mask):
    small = cv2.resize(roi, (40, 40)).astype(np.float32)
    x = small[mask].ravel()
    y = tpl[mask].ravel().astype(np.float32)
    x -= x.mean()
    y -= y.mean()
    d = np.linalg.norm(x) * np.linalg.norm(y)
    return float(x @ y / d) if d > 0 else 0.0


# Build union masks from multiple instances of each sprite
BOMB_INSTANCES = [("frame_20.jpg", 6), ("frame_21.jpg", 6), ("frame_25.jpg", 4)]
SKULL_INSTANCES = [("frame_23.jpg", 8)]

bomb_mask = np.zeros((40, 40), bool)
bomb_tpls = []
for f, i in BOMB_INSTANCES:
    roi = load(f, i)
    m = obj_mask(roi, refs[i])
    bomb_mask |= m
    bomb_tpls.append(roi)

skull_mask = np.zeros((40, 40), bool)
skull_tpls = []
for f, i in SKULL_INSTANCES:
    roi = load(f, i)
    m = obj_mask(roi, refs[i])
    skull_mask |= m
    skull_tpls.append(roi)

# average templates over their instances (resize to 40x40 for masking)
bomb_tpl = np.mean([cv2.resize(t, (40, 40)).astype(np.float32) for t in bomb_tpls], axis=0)
skull_tpl = np.mean([cv2.resize(t, (40, 40)).astype(np.float32) for t in skull_tpls], axis=0)

CASES = [
    ("frame_20.jpg", 6, "BOMB"), ("frame_21.jpg", 6, "BOMB"), ("frame_25.jpg", 4, "BOMB"),
    ("frame_25.jpg", 2, "SUNSET_AVATAR"), ("frame_24.jpg", 1, "SUNSET_AVATAR"),
    ("frame_11.jpg", 2, "SUNSET_HIT"), ("frame_16.jpg", 6, "SUNSET"),
    ("frame_18.jpg", 7, "SUNSET"), ("frame_07.jpg", 0, "SUNSET"),
    ("frame_23.jpg", 8, "SKULL"),
    ("frame_19.jpg", 8, "COW_AVATAR"), ("frame_22.jpg", 7, "COW_AVATAR"),
    ("frame_23.jpg", 0, "COW_AVATAR"), ("frame_27.jpg", 0, "COW_AVATAR"),
    ("frame_29.jpg", 3, "COW_AVATAR"),
    ("frame_17.jpg", 3, "MOUSE"), ("frame_12.jpg", 0, "SUNSET_HIT"),
    ("frame_05.jpg", 0, "EMPTY"), ("frame_05.jpg", 4, "EMPTY"), ("frame_06.jpg", 7, "EMPTY"),
    ("frame_15.jpg", 6, "SUNSET_PARTIAL"), ("frame_13.jpg", 8, "SUNSET_PARTIAL"),
]

print(f"{'frame':14} {'idx':>3} {'truth':15} {'bombM':>7} {'skullM':>7} {'objArea':>7}")
for f, i, truth in CASES:
    roi = load(f, i)
    bm = masked_ncc(roi, bomb_tpl, bomb_mask)
    sm = masked_ncc(roi, skull_tpl, skull_mask)
    area = float(np.mean(obj_mask(roi, refs[i])))
    print(f"{f:14} {i:3} {truth:15} {bm:7.3f} {sm:7.3f} {area:7.2f}")

print()
print(f"bomb mask px: {bomb_mask.sum()}, skull mask px: {skull_mask.sum()}")
