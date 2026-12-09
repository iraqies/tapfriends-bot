"""Dump detailed stats for every non-empty detection across all frames."""
import os
import sys
import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cv_prototype import find_holes, extract_roi, make_ref_roi, FRAMES_DIR

cal = cv2.imread(os.path.join(FRAMES_DIR, "frame_05.jpg"))
holes = find_holes(cal)
refs = [make_ref_roi(cal, h) for h in holes]

print(f"{'frame':14} {'idx':>3} {'V<40':>5} {'white':>6} {'dist':>5} {'objArea':>7} {'objWhite':>8} {'objColor':>8}")
for f in sorted(os.listdir(FRAMES_DIR)):
    if not f.endswith(".jpg") or f.startswith("debug") or f.startswith("roi"):
        continue
    img = cv2.imread(os.path.join(FRAMES_DIR, f))
    for i, h in enumerate(holes):
        roi = extract_roi(img, h)
        hsv = cv2.cvtColor(roi, cv2.COLOR_BGR2HSV)
        s = hsv[:, :, 1].astype(np.int32)
        v = hsv[:, :, 2].astype(np.int32)
        small = cv2.resize(roi, (40, 40)).astype(np.int32)
        rs = cv2.resize(refs[i], (40, 40)).astype(np.int32)
        dist_mask = np.abs(small - rs).sum(axis=2) > 90
        dist = float(np.mean(dist_mask))
        if dist < 0.22 and np.mean(v < 40) < 0.10:
            continue  # likely empty
        s40 = cv2.resize(s.astype(np.uint8), (40, 40)).astype(np.int32)
        v40 = cv2.resize(v.astype(np.uint8), (40, 40)).astype(np.int32)
        white_mask = (v40 > 195) & (s40 < 60)
        white = float(np.mean(white_mask))
        obj_area = float(np.mean(dist_mask))
        obj_white = float(np.mean(white_mask[dist_mask])) if obj_area > 0 else 0
        obj_color = float(np.mean((s40 > 90) & dist_mask)) / max(obj_area, 1e-6)
        print(
            f"{f:14} {i:3} {np.mean(v<40):5.2f} {white:6.2f} {dist:5.2f} "
            f"{obj_area:7.2f} {obj_white:8.2f} {obj_color:8.2f}"
        )
