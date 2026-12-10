"""Tune v1.2 hazard rules: offset-tolerant masked NCC + white/colorless skull rule.

For every labeled ROI computes, against bomb/skull templates:
  - masked NCC at offset 0 (current rule)
  - masked NCC maximized over shifts dx,dy in [-3,3] (alignment tolerant)
  - objWhite: white px (V>195,S<60) fraction within object mask
  - objColor: saturated px (S>90) fraction within object mask
Goal: pick thresholds that separate hazards from all targets with margin.
"""
import os
import sys

# cv_prototype reads sys.argv[1] as FRAMES_DIR — consume our offset arg first
OFF = int(sys.argv[1]) if len(sys.argv) > 1 and sys.argv[1].isdigit() else 3
sys.argv = sys.argv[:1]

import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cv_prototype import find_holes, extract_roi, make_ref_roi, FRAMES_DIR

N = 40


def load(f, i):
    return extract_roi(cv2.imread(os.path.join(FRAMES_DIR, f)), HOLES[i])


def obj_mask(roi, ref, thr=90):
    a = cv2.resize(roi, (N, N)).astype(np.int32)
    b = cv2.resize(ref, (N, N)).astype(np.int32)
    return np.abs(a - b).sum(axis=2) > thr


def masked_ncc_offset(roi, tpl, mask, max_off):
    small = cv2.resize(roi, (N, N)).astype(np.float32)
    best = -1.0
    for dy in range(-max_off, max_off + 1):
        for dx in range(-max_off, max_off + 1):
            y0, y1 = max(0, dy), min(N, N + dy)
            x0, x1 = max(0, dx), min(N, N + dx)
            m = mask[y0:y1, x0:x1]
            if m.sum() < mask.sum() * 0.6:
                continue  # keep most of the mask
            x = small[y0:y1, x0:x1][m]
            y = tpl[y0 - dy:y1 - dy, x0 - dx:x1 - dx][m]
            x = x.ravel() - x.mean()
            y = y.ravel() - y.mean()
            d = np.linalg.norm(x) * np.linalg.norm(y)
            if d > 0:
                best = max(best, float(x @ y / d))
    return best


def white_color(roi, ref):
    a = cv2.resize(roi, (N, N)).astype(np.int32)
    b = cv2.resize(ref, (N, N)).astype(np.int32)
    m = np.abs(a - b).sum(axis=2) > 90
    if m.sum() == 0:
        return 0.0, 0.0
    px = a[m]
    mx = px.max(axis=1)
    mn = px.min(axis=1)
    s = np.where(mx > 0, (mx - mn) * 255 // np.maximum(mx, 1), 0)
    white = float(np.mean((mx > 195) & (s < 60)))
    color = float(np.mean(s > 90))
    return white, color


cal = cv2.imread(os.path.join(FRAMES_DIR, "frame_05.jpg"))
HOLES = find_holes(cal)
refs = [make_ref_roi(cal, h) for h in HOLES]


def export_mask(name, instances):
    mask = np.zeros((N, N), bool)
    tpls = []
    for f, i in instances:
        roi = load(f, i)
        mask |= obj_mask(roi, refs[i])
        tpls.append(cv2.resize(roi, (N, N)).astype(np.float32))
    return np.mean(tpls, axis=0), mask


bomb_tpl, bomb_mask = export_mask(
    "bomb", [("frame_20.jpg", 6), ("frame_21.jpg", 6), ("frame_25.jpg", 4)]
)
skull_tpl, skull_mask = export_mask("skull", [("frame_23.jpg", 8)])

CASES = [
    ("frame_20.jpg", 6, "BOMB"), ("frame_21.jpg", 6, "BOMB"), ("frame_25.jpg", 4, "BOMB"),
    ("frame_23.jpg", 8, "SKULL"),
    ("frame_25.jpg", 2, "SUNSET"), ("frame_24.jpg", 1, "SUNSET"), ("frame_11.jpg", 2, "SUNSET"),
    ("frame_16.jpg", 6, "SUNSET"), ("frame_18.jpg", 7, "SUNSET"), ("frame_07.jpg", 0, "SUNSET"),
    ("frame_10.jpg", 2, "SUNSET"), ("frame_15.jpg", 6, "SUNSET"), ("frame_13.jpg", 8, "SUNSET"),
    ("frame_19.jpg", 8, "COW"), ("frame_22.jpg", 7, "COW"), ("frame_23.jpg", 0, "COW"),
    ("frame_27.jpg", 0, "COW"), ("frame_29.jpg", 3, "COW"),
    ("frame_17.jpg", 3, "MOUSE"), ("frame_12.jpg", 0, "SUNSET_HIT"), ("frame_25.jpg", 1, "SUNSET_HIT"),
    ("frame_05.jpg", 0, "EMPTY"), ("frame_05.jpg", 4, "EMPTY"), ("frame_06.jpg", 7, "EMPTY"),
]

print(f"{'frame':14} {'idx':>3} {'truth':11} {'bNCC0':>6} {'bNCCmax':>7} {'sNCC0':>6} {'sNCCmax':>7} {'white':>6} {'color':>6}")
rows = []
for f, i, truth in CASES:
    roi = load(f, i)
    b0 = masked_ncc_offset(roi, bomb_tpl, bomb_mask, 0)
    bm = masked_ncc_offset(roi, bomb_tpl, bomb_mask, OFF)
    s0 = masked_ncc_offset(roi, skull_tpl, skull_mask, 0)
    sm = masked_ncc_offset(roi, skull_tpl, skull_mask, OFF)
    w, c = white_color(roi, refs[i])
    rows.append((f, i, truth, b0, bm, s0, sm, w, c))
    print(f"{f:14} {i:3} {truth:11} {b0:6.3f} {bm:7.3f} {s0:6.3f} {sm:7.3f} {w:6.3f} {c:6.3f}")

print("\nseparation check (offset-max scores):")
for cls in ("BOMB", "SKULL", "TARGET"):
    sel = [r for r in rows if (r[2] == cls or (cls == "TARGET" and r[2] not in ("BOMB", "SKULL")))]
    if cls == "SKULL":
        sel = [r for r in rows if r[2] == "SKULL"]
    if cls == "BOMB":
        sel = [r for r in rows if r[2] == "BOMB"]
    if not sel:
        continue
    bmax = max(r[4] for r in sel)
    smax = max(r[6] for r in sel)
    wmax = max(r[7] for r in sel)
    cmin = min(r[8] for r in sel)
    print(f"  {cls:7} n={len(sel):2}  bombNCCmax={bmax:.3f}  skullNCCmax={smax:.3f}  white<={wmax:.3f}  color>={cmin:.3f}")
