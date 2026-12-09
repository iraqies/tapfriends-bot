"""Montage of disputed ROIs for visual ground-truthing."""
import os
import sys
import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cv_prototype import find_holes, extract_roi, FRAMES_DIR

cal = cv2.imread(os.path.join(FRAMES_DIR, "frame_05.jpg"))
holes = find_holes(cal)

samples = [
    ("frame_07.jpg", 0, "f07 h0"),
    ("frame_12.jpg", 0, "f12 h0"),
    ("frame_19.jpg", 8, "f19 h8"),
    ("frame_22.jpg", 7, "f22 h7"),
    ("frame_23.jpg", 0, "f23 h0"),
    ("frame_23.jpg", 8, "f23 h8"),
    ("frame_24.jpg", 1, "f24 h1"),
    ("frame_25.jpg", 2, "f25 h2"),
    ("frame_25.jpg", 4, "f25 h4"),
    ("frame_27.jpg", 0, "f27 h0"),
    ("frame_29.jpg", 3, "f29 h3"),
    ("frame_20.jpg", 6, "f20 h6"),
]

tiles = []
for f, i, lab in samples:
    img = cv2.imread(os.path.join(FRAMES_DIR, f))
    roi = extract_roi(img, holes[i])
    h, w = roi.shape[:2]
    side = max(h, w, 130)
    canvas = np.full((side, side, 3), 40, np.uint8)
    canvas[:h, :w] = roi
    canvas = cv2.resize(canvas, (180, 180), interpolation=cv2.INTER_NEAREST)
    cv2.putText(canvas, lab, (4, 174), cv2.FONT_HERSHEY_SIMPLEX, 0.55, (0, 255, 255), 2)
    tiles.append(canvas)

rows = [np.hstack(tiles[i : i + 4]) for i in range(0, 12, 4)]
out = np.vstack(rows)
cv2.imwrite(r"C:\Users\iraqies\AppData\Local\Temp\opencode\tapframes\disputed_rois.jpg", out)
print("saved", out.shape)
