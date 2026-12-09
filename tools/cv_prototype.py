"""Tap Friends auto-tapper — detection prototype.

Validates the classification logic against real gameplay frames before
porting to Kotlin. Classes: EMPTY, TARGET (avatar/mouse -> tap),
BOMB (skip), SKULL (skip).

Usage: python tools/cv_prototype.py [frames_dir]
"""
import sys
import os
import cv2
import numpy as np

FRAMES_DIR = sys.argv[1] if len(sys.argv) > 1 else r"C:\Users\iraqies\AppData\Local\Temp\opencode\tapframes"

# Board geometry (in 720x1560 frame coords) — HUD above y=420, blurred grass below y=1340
BOARD_Y0, BOARD_Y1 = 420, 1340
ROI_R = 62          # classification radius around hole center
ROI_DY = -18        # shift up: targets sit slightly above hole center


def find_holes(img):
    """Detect the 9 hole centers from an empty board frame."""
    h, w = img.shape[:2]
    roi = img[BOARD_Y0:BOARD_Y1, :]
    hsv = cv2.cvtColor(roi, cv2.COLOR_BGR2HSV)
    v = hsv[:, :, 2].astype(np.int32)

    # Hole interiors are shadowed: darker than the lit grass field.
    # Find a threshold via Otsu on V, then keep dark components.
    mask = (v < 95).astype(np.uint8) * 255
    mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, np.ones((7, 7), np.uint8))
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, np.ones((21, 21), np.uint8))

    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    holes = []
    for c in contours:
        area = cv2.contourArea(c)
        (cx, cy), r = cv2.minEnclosingCircle(c)
        # hole interiors: dark, roughly circular, r ~40-50 in 720p frames
        # (larger dark blobs are shadows / blurred grass)
        if area > 1500 and 34 < r < 56:
            holes.append((int(cx), int(cy + BOARD_Y0), int(r)))

    # drop duplicates (within 40px)
    uniq = []
    for h in sorted(holes, key=lambda p: (p[1], p[0])):
        if all((h[0] - u[0]) ** 2 + (h[1] - u[1]) ** 2 > 40 ** 2 for u in uniq):
            uniq.append(h)
    holes = uniq

    # Sort into reading order (top-to-bottom, left-to-right within a row)
    holes.sort(key=lambda p: (p[1] // 90, p[0]))
    return holes


def make_ref_roi(img, hole):
    """Empty-hole reference patch from the calibration frame."""
    return extract_roi(img, hole)


def extract_roi(img, hole):
    cx, cy, r = hole
    x, y = cx, cy + ROI_DY
    y0, y1 = max(0, y - ROI_R), min(img.shape[0], y + ROI_R)
    x0, x1 = max(0, x - ROI_R), min(img.shape[1], x + ROI_R)
    return img[y0:y1, x0:x1].copy()


def classify(roi, ref):
    """Return (label, scores)."""
    # --- hazard: bright white blob (skull emoji) ---
    hsv = cv2.cvtColor(roi, cv2.COLOR_BGR2HSV)
    s = hsv[:, :, 1].astype(np.int32)
    v = hsv[:, :, 2].astype(np.int32)
    white_frac = float(np.mean((v > 195) & (s < 60)))

    # --- hazard: near-black sphere (bomb) ---
    bomb_frac = float(np.mean(v < 55))

    # --- target: differs strongly from the empty-hole reference ---
    small = cv2.resize(roi, (40, 40)).astype(np.int32)
    ref_small = cv2.resize(ref, (40, 40)).astype(np.int32)
    dist = np.abs(small - ref_small).sum(axis=2)
    target_frac = float(np.mean(dist > 90))

    if white_frac > 0.16:
        return "SKULL", (white_frac, bomb_frac, target_frac)
    if bomb_frac > 0.14:
        return "BOMB", (white_frac, bomb_frac, target_frac)
    if target_frac > 0.22:
        return "TARGET", (white_frac, bomb_frac, target_frac)
    return "EMPTY", (white_frac, bomb_frac, target_frac)


def main():
    files = sorted(f for f in os.listdir(FRAMES_DIR) if f.endswith(".jpg"))

    # Calibration: use the first empty-board frame (score 0 / countdown)
    cal_img = None
    holes = []
    for f in files:
        img = cv2.imread(os.path.join(FRAMES_DIR, f))
        found = find_holes(img)
        if len(found) == 9:
            cal_img, holes = img, found
            print(f"calibration frame: {f} -> 9 holes")
            break
    if cal_img is None:
        print("could not find a clean 9-hole calibration frame")
        return

    print("hole centers:", [(h[0], h[1]) for h in holes])
    print()

    refs = [make_ref_roi(cal_img, h) for h in holes]

    for f in files:
        img = cv2.imread(os.path.join(FRAMES_DIR, f))
        row = []
        for i, h in enumerate(holes):
            roi = extract_roi(img, h)
            if roi.shape[0] < 20 or roi.shape[1] < 20:
                row.append("?")
                continue
            label, scores = classify(roi, refs[i])
            row.append({"EMPTY": ".", "TARGET": "T", "BOMB": "B", "SKULL": "S"}[label])
        print(f"{f}: {' '.join(row)}")


if __name__ == "__main__":
    main()
