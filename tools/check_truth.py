"""Compare classifier output against manual ground truth from visual inspection."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cv_prototype import find_holes, extract_roi, classify, make_ref_roi, FRAMES_DIR
import cv2

cal = cv2.imread(os.path.join(FRAMES_DIR, "frame_05.jpg"))
holes = find_holes(cal)
refs = [make_ref_roi(cal, h) for h in holes]

# Manual ground truth from visual inspection (hole indices 0-8:
# row-major 0 1 / 2 / 3 4 / 5 / 6 7 / 8)
truth = {
    "frame_11.jpg": {0: "TARGET"},                      # avatar hit top-left
    "frame_17.jpg": {3: "TARGET"},                      # +50 mouse left2
    "frame_19.jpg": {6: "TARGET"},                      # cow avatar left3
    "frame_23.jpg": {0: "TARGET", 8: "SKULL"},          # cow avatar top-left, skull bottom
    "frame_20.jpg": {6: "BOMB"},                        # bomb left3
    "frame_25.jpg": {1: "TARGET", 2: "BOMB", 4: "BOMB"},  # avatar hit, bomb, bomb
}

for f, expect in truth.items():
    img = cv2.imread(os.path.join(FRAMES_DIR, f))
    got = {}
    scores = []
    for i, h in enumerate(holes):
        lab, sc = classify(extract_roi(img, h), refs[i])
        got[i] = lab
        scores.append(sc)
    exp_str = "".join({"EMPTY": ".", "TARGET": "T", "BOMB": "B", "SKULL": "S"}[expect.get(i, "EMPTY")] for i in range(9))
    got_str = "".join({"EMPTY": ".", "TARGET": "T", "BOMB": "B", "SKULL": "S"}[got[i]] for i in range(9))
    ok = all(got[i] == expect.get(i, "EMPTY") for i in range(9))
    print(f"{f}:  got={got_str}  expect={exp_str}  {'OK' if ok else 'MISMATCH'}")
    for i in range(9):
        if got[i] != expect.get(i, "EMPTY"):
            sc = scores[i]
            print(f"    idx{i}: got {got[i]} expected {expect.get(i, 'EMPTY')}  (white={sc[0]:.2f} bomb={sc[1]:.2f} target={sc[2]:.2f})")
