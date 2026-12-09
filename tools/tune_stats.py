"""Print pixel stats for labeled ROIs to tune classification thresholds."""
import os
import sys
import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cv_prototype import find_holes, extract_roi, make_ref_roi, FRAMES_DIR

cal = cv2.imread(os.path.join(FRAMES_DIR, "frame_05.jpg"))
holes = find_holes(cal)
refs = [make_ref_roi(cal, h) for h in holes]

samples = (
    [("frame_05.jpg", i, "EMPTY") for i in range(9)]
    + [
        ("frame_11.jpg", 0, "AVATAR"),      # avatar being hit, top-left
        ("frame_17.jpg", 3, "MOUSE"),       # +50 mouse, left2
        ("frame_19.jpg", 6, "AVATAR"),      # cow avatar, left3
        ("frame_23.jpg", 0, "AVATAR"),      # cow avatar, top-left
        ("frame_23.jpg", 8, "SKULL"),       # skull, bottom-center
        ("frame_25.jpg", 1, "AVATAR_HIT"),  # avatar hit w/ stars, top-right
        ("frame_25.jpg", 4, "BOMB"),        # bomb, right2
        ("frame_25.jpg", 2, "DARKOBJ"),     # dark object, center1
        ("frame_20.jpg", 6, "BOMB"),        # bomb, left3
    ]
)

hdr = f"{'frame':16} {'idx':>3} {'label':10} {'V<40':>5} {'V<55':>5} {'V<70':>5} {'white':>6} {'sat<50':>6} {'dist':>6}"
print(hdr)
for f, i, lab in samples:
    img = cv2.imread(os.path.join(FRAMES_DIR, f))
    roi = extract_roi(img, holes[i])
    hsv = cv2.cvtColor(roi, cv2.COLOR_BGR2HSV)
    s = hsv[:, :, 1].astype(np.int32)
    v = hsv[:, :, 2].astype(np.int32)
    small = cv2.resize(roi, (40, 40)).astype(np.int32)
    rs = cv2.resize(refs[i], (40, 40)).astype(np.int32)
    dist = float(np.mean(np.abs(small - rs).sum(axis=2) > 90))
    print(
        f"{f:16} {i:3} {lab:10} {np.mean(v<40):5.2f} {np.mean(v<55):5.2f} "
        f"{np.mean(v<70):5.2f} {np.mean((v>195)&(s<60)):6.2f} {np.mean(s<50):6.2f} {dist:6.2f}"
    )
