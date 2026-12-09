"""Test template matching for bomb & skull sprites vs color heuristics.

Templates are ROIs cropped from frames with a known single object.
Score = normalized cross-correlation (TM_CCOEFF_NORMED, same-size ROIs).
"""
import os
import sys
import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cv_prototype import find_holes, extract_roi, make_ref_roi, FRAMES_DIR

cal = cv2.imread(os.path.join(FRAMES_DIR, "frame_05.jpg"))
holes = find_holes(cal)
refs = [make_ref_roi(cal, h) for h in holes]

BOMB_TPL = ("frame_20.jpg", 6)
SKULL_TPL = ("frame_23.jpg", 8)

# (frame, idx, truth)
CASES = [
    ("frame_20.jpg", 6, "BOMB"),
    ("frame_21.jpg", 6, "BOMB"),
    ("frame_25.jpg", 4, "BOMB"),
    ("frame_25.jpg", 2, "SUNSET_AVATAR"),
    ("frame_24.jpg", 1, "SUNSET_AVATAR"),
    ("frame_11.jpg", 2, "SUNSET_HIT"),
    ("frame_16.jpg", 6, "SUNSET"),
    ("frame_18.jpg", 7, "SUNSET"),
    ("frame_23.jpg", 8, "SKULL"),
    ("frame_19.jpg", 8, "COW_AVATAR"),
    ("frame_22.jpg", 7, "COW_AVATAR"),
    ("frame_23.jpg", 0, "COW_AVATAR"),
    ("frame_27.jpg", 0, "COW_AVATAR"),
    ("frame_29.jpg", 3, "COW_AVATAR"),
    ("frame_17.jpg", 3, "MOUSE"),
    ("frame_12.jpg", 0, "SUNSET_HIT"),
    ("frame_07.jpg", 0, "SUNSET"),
    ("frame_05.jpg", 0, "EMPTY"),
    ("frame_05.jpg", 4, "EMPTY"),
    ("frame_06.jpg", 7, "EMPTY"),
]


def ncc(a, b):
    a = a.astype(np.float32).ravel()
    b = b.astype(np.float32).ravel()
    a -= a.mean()
    b -= b.mean()
    d = np.linalg.norm(a) * np.linalg.norm(b)
    return float(a @ b / d) if d > 0 else 0.0


def load(f, i):
    return extract_roi(cv2.imread(os.path.join(FRAMES_DIR, f)), holes[i])


bomb_tpl = load(*BOMB_TPL)
skull_tpl = load(*SKULL_TPL)

print(f"{'frame':14} {'idx':>3} {'truth':15} {'bombNCC':>8} {'skullNCC':>8} {'V<40':>5} {'objCol':>7}")
for f, i, truth in CASES:
    roi = load(f, i)
    b = ncc(roi, bomb_tpl)
    s = ncc(roi, skull_tpl)
    hsv = cv2.cvtColor(roi, cv2.COLOR_BGR2HSV)
    v = hsv[:, :, 2].astype(np.int32)
    sv = hsv[:, :, 1].astype(np.int32)
    small = cv2.resize(roi, (40, 40)).astype(np.int32)
    rs = cv2.resize(refs[i], (40, 40)).astype(np.int32)
    dm = np.abs(small - rs).sum(axis=2) > 90
    s40 = cv2.resize(sv.astype(np.uint8), (40, 40)).astype(np.int32)
    obj_col = float(np.mean((s40 > 90) & dm)) / max(float(np.mean(dm)), 1e-6)
    print(f"{f:14} {i:3} {truth:15} {b:8.3f} {s:8.3f} {np.mean(v<40):5.2f} {obj_col:7.2f}")
