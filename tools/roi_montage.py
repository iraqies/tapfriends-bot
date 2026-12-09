"""Crop labeled ROIs into a montage for visual verification."""
import os
import sys
import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cv_prototype import find_holes, extract_roi, make_ref_roi, FRAMES_DIR

cal = cv2.imread(os.path.join(FRAMES_DIR, "frame_05.jpg"))
holes = find_holes(cal)

samples = [
    ("frame_11.jpg", 0, "f11 h0"),
    ("frame_19.jpg", 6, "f19 h6"),
    ("frame_23.jpg", 0, "f23 h0"),
    ("frame_23.jpg", 8, "f23 h8"),
    ("frame_25.jpg", 1, "f25 h1"),
    ("frame_25.jpg", 2, "f25 h2"),
    ("frame_25.jpg", 4, "f25 h4"),
    ("frame_17.jpg", 3, "f17 h3"),
    ("frame_05.jpg", 0, "empty h0"),
    ("frame_20.jpg", 6, "f20 h6"),
]

tiles = []
for f, i, lab in samples:
    img = cv2.imread(os.path.join(FRAMES_DIR, f))
    roi = extract_roi(img, holes[i])
    # pad to square 124x124 if needed
    h, w = roi.shape[:2]
    side = max(h, w, 124)
    canvas = np.zeros((side, side, 3), np.uint8)
    canvas[:h, :w] = roi
    canvas = cv2.resize(canvas, (160, 160))
    cv2.putText(canvas, lab, (4, 154), cv2.FONT_HERSHEY_SIMPLEX, 0.5, (0, 255, 255), 2)
    tiles.append(canvas)

rows = [np.hstack(tiles[i : i + 5]) for i in range(0, 10, 5)]
out = np.vstack(rows)
cv2.imwrite(r"C:\Users\iraqies\AppData\Local\Temp\opencode\tapframes\roi_montage.jpg", out)
print("saved", out.shape)
