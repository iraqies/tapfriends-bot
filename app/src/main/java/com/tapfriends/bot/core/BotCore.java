package com.tapfriends.bot.core;

/**
 * Pure-Java vision core for the Tap Friends auto-tapper.
 *
 * Works on RGBA byte arrays (Android ImageReader format). No Android
 * dependencies so the exact same file is unit-tested locally against
 * real gameplay frames before shipping in the app.
 *
 * Pipeline per frame:
 *   1. greenField()  - is the game board on screen? (guards against tapping chat)
 *   2. classify()    - per hole: EMPTY / TARGET / BOMB / SKULL
 *
 * Calibration:
 *   calibrate() finds the 9 hole blobs (dark, ~2:1 ellipse, staggered
 *   2-1-2-1-2-1 row pattern) from an empty board frame.
 */
public final class BotCore {

    private BotCore() {}

    // ---- tuned thresholds (validated against 30 real gameplay frames) ----
    public static final double OBJ_AREA_MIN = 0.18;   // object pixels in ROI
    public static final double BOMB_NCC_MIN = 0.75;   // offset-max masked NCC vs bomb sprite
    public static final double BOMB_DARK_MIN = 0.25;  // V<40 fraction of object px
    public static final double SKULL_NCC_MIN = 0.55;  // offset-max masked NCC vs skull sprite
    public static final int TPL_SIZE = 40;            // ROI analyzed at 40x40
    public static final int NCC_MAX_SHIFT = 5;        // cells (of 40) the sprite may drift

    // hole detection (fractions of frame width W)
    private static final double DARK_V = 95;          // HSV V below = hole interior
    private static final double AREA_MIN_REL = 0.0033; // of W*W
    private static final double AREA_MAX_REL = 0.0065;
    private static final double BBOX_W_MIN = 0.10;
    private static final double BBOX_W_MAX = 0.155;
    private static final double BBOX_H_MIN = 0.045;
    private static final double BBOX_H_MAX = 0.078;
    private static final double FILL_MIN = 0.5;

    public static final class Hole {
        public final int cx, cy, r;
        Hole(int cx, int cy, int r) { this.cx = cx; this.cy = cy; this.r = r; }
    }

    public static final class Calibration {
        public final Hole[] holes;
        public final int w, h;
        Calibration(Hole[] holes, int w, int h) { this.holes = holes; this.w = w; this.h = h; }
    }

    /** 40x40 RGB template + binary mask over object pixels. */
    public static final class Template {
        public final float[] rgb;   // TPL_SIZE*TPL_SIZE*3
        public final boolean[] mask; // TPL_SIZE*TPL_SIZE
        public Template(float[] rgb, boolean[] mask) {
            this.rgb = rgb;
            this.mask = mask;
        }
    }

    public enum Action { EMPTY, TARGET, BOMB, SKULL }

    public static final class Result {
        public final Action action;
        public final double objArea, bombScore, skullScore;
        public Result(Action action, double objArea, double bombScore, double skullScore) {
            this.action = action;
            this.objArea = objArea;
            this.bombScore = bombScore;
            this.skullScore = skullScore;
        }
    }

    // ------------------------------------------------------------------
    // pixel access (RGBA byte arrays)
    // ------------------------------------------------------------------

    private static int r(byte[] px, int off) { return px[off] & 0xFF; }
    private static int g(byte[] px, int off) { return px[off + 1] & 0xFF; }
    private static int b(byte[] px, int off) { return px[off + 2] & 0xFF; }

    // ------------------------------------------------------------------
    // green field guard: is the game board (mostly) on screen?
    // Returns mean brightness of the green field, or -1 if not green.
    // The caller compares against calibration-time brightness to reject
    // dimmed frames (e.g. the 3-2-1-GO countdown overlay).
    // ------------------------------------------------------------------

    public static double fieldBrightness(byte[] px, int stride, int w, int h) {
        int hits = 0, total = 0, sum = 0;
        for (int gy = 0; gy < 8; gy++) {
            int y = (int) (h * (0.30 + 0.56 * gy / 7.0));
            for (int gx = 0; gx < 6; gx++) {
                int x = (int) (w * (0.06 + 0.88 * gx / 5.0));
                int off = y * stride + x * 4;
                int rr = r(px, off), gg = g(px, off), bb = b(px, off);
                total++;
                if (gg > rr + 10 && gg > bb + 10 && gg > 70) {
                    hits++;
                    sum += Math.max(rr, Math.max(gg, bb));
                }
            }
        }
        if (hits < (total * 3) / 5) return -1; // <60% green
        return (double) sum / hits;
    }

    /** green board at normal brightness (used at calibration time) */
    public static boolean greenField(byte[] px, int stride, int w, int h) {
        double b = fieldBrightness(px, stride, w, h);
        return b >= 120;
    }

    // ------------------------------------------------------------------
    // calibration: find the 9 holes on an empty board
    // ------------------------------------------------------------------

    public static Calibration calibrate(byte[] px, int stride, int w, int h) {
        if (!greenField(px, stride, w, h)) return null;

        // 1. dark mask (HSV V = max channel)
        boolean[] dark = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * stride;
            for (int x = 0; x < w; x++) {
                int off = row + x * 4;
                int v = Math.max(r(px, off), Math.max(g(px, off), b(px, off)));
                dark[y * w + x] = v < DARK_V;
            }
        }

        // 2. morphology: open(7) then close(21), separable passes
        boolean[] m = morph(dark, w, h, 7, true);   // erode 7
        m = morph(m, w, h, 7, false);               // dilate 7
        m = morph(m, w, h, 21, false);              // dilate 21
        m = morph(m, w, h, 21, true);               // erode 21

        // 3. connected components
        int[] label = new int[w * h];
        int[] stack = new int[w * h];
        int[] area = new int[w * h];
        int[] minX = new int[w * h], maxX = new int[w * h];
        int[] minY = new int[w * h], maxY = new int[w * h];
        long[] sumX = new long[w * h], sumY = new long[w * h];
        int nLabels = 0;
        double areaMin = AREA_MIN_REL * w * w;
        double areaMax = AREA_MAX_REL * w * w;
        double bwMin = BBOX_W_MIN * w, bwMax = BBOX_W_MAX * w;
        double bhMin = BBOX_H_MIN * w, bhMax = BBOX_H_MAX * w;

        java.util.ArrayList<int[]> blobs = new java.util.ArrayList<>();
        for (int start = 0; start < w * h; start++) {
            if (!m[start] || label[start] != 0) continue;
            int id = ++nLabels;
            int sp = 0;
            stack[sp++] = start;
            label[start] = id;
            int a = 0, x0 = w, x1 = 0, y0 = h, y1 = 0;
            long sx = 0, sy = 0;
            while (sp > 0) {
                int p = stack[--sp];
                int x = p % w, y = p / w;
                a++;
                sx += x; sy += y;
                if (x < x0) x0 = x;
                if (x > x1) x1 = x;
                if (y < y0) y0 = y;
                if (y > y1) y1 = y;
                if (x > 0 && m[p - 1] && label[p - 1] == 0) { label[p - 1] = id; stack[sp++] = p - 1; }
                if (x < w - 1 && m[p + 1] && label[p + 1] == 0) { label[p + 1] = id; stack[sp++] = p + 1; }
                if (y > 0 && m[p - w] && label[p - w] == 0) { label[p - w] = id; stack[sp++] = p - w; }
                if (y < h - 1 && m[p + w] && label[p + w] == 0) { label[p + w] = id; stack[sp++] = p + w; }
            }
            int bw = x1 - x0 + 1, bh = y1 - y0 + 1;
            double fill = (double) a / (bw * bh);
            if (a >= areaMin && a <= areaMax
                    && bw >= bwMin && bw <= bwMax
                    && bh >= bhMin && bh <= bhMax
                    && fill >= FILL_MIN) {
                blobs.add(new int[]{(int) (sx / a), (int) (sy / a), bw, bh, a});
            }
        }
        if (blobs.size() != 9) return null;

        // 4. row pattern check: rows top->bottom must be 2,1,2,1,2,1
        blobs.sort((p, q) -> Integer.compare(p[1], q[1]));
        int[] cy = new int[9];
        for (int i = 0; i < 9; i++) cy[i] = blobs.get(i)[1];
        int[] gaps = new int[8];
        for (int i = 0; i < 8; i++) gaps[i] = cy[i + 1] - cy[i];
        java.util.Arrays.sort(gaps);
        int medGap = gaps[4];
        if (medGap < 10) return null;

        java.util.ArrayList<java.util.ArrayList<int[]>> rows = new java.util.ArrayList<>();
        int tol = (int) (medGap * 0.45);
        for (int[] blob : blobs) {
            if (rows.isEmpty()
                    || blob[1] - rows.get(rows.size() - 1).get(0)[1] > tol) {
                rows.add(new java.util.ArrayList<>());
            }
            rows.get(rows.size() - 1).add(blob);
        }
        if (rows.size() != 6) return null;
        int[] pattern = {2, 1, 2, 1, 2, 1};
        for (int i = 0; i < 6; i++) {
            java.util.ArrayList<int[]> row = rows.get(i);
            if (row.size() != pattern[i]) return null;
            if (row.size() == 2) {
                int lx = Math.min(row.get(0)[0], row.get(1)[0]);
                int rx = Math.max(row.get(0)[0], row.get(1)[0]);
                if (lx > 0.36 * w || rx < 0.64 * w) return null;
            } else {
                int x = row.get(0)[0];
                if (x < 0.42 * w || x > 0.58 * w) return null;
            }
        }

        Hole[] holes = new Hole[9];
        int k = 0;
        for (java.util.ArrayList<int[]> row : rows) {
            row.sort((p, q) -> Integer.compare(p[0], q[0]));
            for (int[] blob : row) {
                holes[k++] = new Hole(blob[0], blob[1], blob[2] / 2);
            }
        }
        return new Calibration(holes, w, h);
    }

    /** separable erosion (erode=true) / dilation over a k-wide kernel */
    private static boolean[] morph(boolean[] src, int w, int h, int k, boolean erode) {
        int rad = k / 2;
        boolean[] tmp = new boolean[w * h];
        boolean[] out = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                boolean v = erode;
                for (int d = -rad; d <= rad; d++) {
                    int xx = x + d;
                    boolean p = xx >= 0 && xx < w && src[row + xx];
                    if (erode) { if (!p) { v = false; break; } }
                    else { if (p) { v = true; break; } }
                }
                tmp[row + x] = v;
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean v = erode;
                for (int d = -rad; d <= rad; d++) {
                    int yy = y + d;
                    boolean p = yy >= 0 && yy < h && tmp[yy * w + x];
                    if (erode) { if (!p) { v = false; break; } }
                    else { if (p) { v = true; break; } }
                }
                out[y * w + x] = v;
            }
        }
        return out;
    }

    /** Y offset (relative to hole center) where objects sit; tap here. */
    public static int objectDy(int w) {
        return -(int) Math.round(18.0 * w / 720.0);
    }

    // ------------------------------------------------------------------
    // classification
    // ------------------------------------------------------------------

    public static Result classify(byte[] px, int stride, int w, int intH,
                                  Hole hole, float[] refRgb,
                                  Template bomb, Template skull) {
        int h = intH;
        // ROI geometry fixed relative to frame width (matches the reference
        // patches the templates were built with: 62px / -18px at 720w)
        int roiR = Math.max(24, (int) Math.round(62.0 * w / 720.0));
        int dy = objectDy(w);
        int cx = hole.cx, cy = hole.cy + dy;

        // bilinear downsample of the ROI to 40x40 RGB
        float[] roi = new float[TPL_SIZE * TPL_SIZE * 3];
        double scale = (2.0 * roiR) / TPL_SIZE;
        for (int j = 0; j < TPL_SIZE; j++) {
            double sy = cy - roiR + (j + 0.5) * scale - 0.5;
            int y0 = (int) Math.floor(sy), fy0 = (int) ((sy - y0) * 65536);
            int y1 = Math.min(h - 1, Math.max(0, y0 + 1));
            y0 = Math.min(h - 1, Math.max(0, y0));
            for (int i = 0; i < TPL_SIZE; i++) {
                double sx = cx - roiR + (i + 0.5) * scale - 0.5;
                int x0 = (int) Math.floor(sx), fx0 = (int) ((sx - x0) * 65536);
                int x1 = Math.min(w - 1, Math.max(0, x0 + 1));
                x0 = Math.min(w - 1, Math.max(0, x0));
                int o = (j * TPL_SIZE + i) * 3;
                for (int c = 0; c < 3; c++) {
                    int p00 = r_of(px, stride, x0, y0, c);
                    int p01 = r_of(px, stride, x1, y0, c);
                    int p10 = r_of(px, stride, x0, y1, c);
                    int p11 = r_of(px, stride, x1, y1, c);
                    int top = p00 * (65536 - fx0) + p01 * fx0;
                    int bot = p10 * (65536 - fx0) + p11 * fx0;
                    roi[o + c] = (float) (((long) top * (65536 - fy0) + (long) bot * fy0) / 65536.0 / 65536.0);
                }
            }
        }

        // object area + dark fraction: pixels differing from the empty-hole
        // reference, and how many of those are near-black (bomb signature)
        int objCount = 0, darkCount = 0;
        for (int p = 0; p < TPL_SIZE * TPL_SIZE; p++) {
            int o = p * 3;
            int rr = Math.round(roi[o]), gg = Math.round(roi[o + 1]), bb = Math.round(roi[o + 2]);
            int dist = Math.abs(rr - (int) refRgb[o])
                    + Math.abs(gg - (int) refRgb[o + 1])
                    + Math.abs(bb - (int) refRgb[o + 2]);
            if (dist > 90) {
                objCount++;
                if (Math.max(rr, Math.max(gg, bb)) < 40) darkCount++;
            }
        }
        double objArea = objCount / (double) (TPL_SIZE * TPL_SIZE);

        if (objArea < OBJ_AREA_MIN) {
            return new Result(Action.EMPTY, objArea, 0, 0);
        }
        double darkFrac = objCount > 0 ? darkCount / (double) objCount : 0;

        double bombScore = maskedNcc(roi, bomb);
        if (darkFrac > BOMB_DARK_MIN || bombScore > BOMB_NCC_MIN) {
            return new Result(Action.BOMB, objArea, bombScore, 0);
        }
        double skullScore = maskedNcc(roi, skull);
        if (skullScore > SKULL_NCC_MIN) {
            return new Result(Action.SKULL, objArea, bombScore, skullScore);
        }
        return new Result(Action.TARGET, objArea, bombScore, skullScore);
    }

    private static int r_of(byte[] px, int stride, int x, int y, int c) {
        return px[y * stride + x * 4 + c] & 0xFF;
    }

    /**
     * Masked normalized cross-correlation over the template's object pixels,
     * maximized over small shifts (NCC_MAX_SHIFT cells each way). The shift
     * search tolerates board drift / sprite wobble on-device: a misaligned
     * skull still scores near 1.0, while targets stay below threshold
     * (validated: skull 1.00 vs non-skull <= 0.415 at shift 5).
     */
    private static double maskedNcc(float[] roi, Template tpl) {
        int n = TPL_SIZE * TPL_SIZE;
        int count = 0;
        for (int p = 0; p < n; p++) if (tpl.mask[p]) count++;
        if (count == 0) return 0;
        int minKeep = (int) Math.ceil(count * 0.6);

        double best = -1;
        for (int dy = -NCC_MAX_SHIFT; dy <= NCC_MAX_SHIFT; dy++) {
            for (int dx = -NCC_MAX_SHIFT; dx <= NCC_MAX_SHIFT; dx++) {
                double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0;
                int k = 0;
                for (int ty = 0; ty < TPL_SIZE; ty++) {
                    int ry = ty + dy;
                    if (ry < 0 || ry >= TPL_SIZE) continue;
                    for (int tx = 0; tx < TPL_SIZE; tx++) {
                        int tIdx = ty * TPL_SIZE + tx;
                        if (!tpl.mask[tIdx]) continue;
                        int rx = tx + dx;
                        if (rx < 0 || rx >= TPL_SIZE) continue;
                        int ro = (ry * TPL_SIZE + rx) * 3;
                        int to = tIdx * 3;
                        for (int c = 0; c < 3; c++) {
                            double a = roi[ro + c];
                            double b = tpl.rgb[to + c];
                            sx += a; sy += b;
                            sxx += a * a; syy += b * b; sxy += a * b;
                        }
                        k += 3;
                    }
                }
                if (k < minKeep * 3) continue;
                double covXY = sxy - sx * sy / k;
                double varX = sxx - sx * sx / k;
                double varY = syy - sy * sy / k;
                double d = Math.sqrt(varX) * Math.sqrt(varY);
                if (d > 0) {
                    double score = covXY / d;
                    if (score > best) best = score;
                }
            }
        }
        return best > 0 ? best : 0;
    }

    /** build a reference (empty-hole) patch at 40x40 from a calibrated frame */
    public static float[] referencePatch(byte[] px, int stride, int w, int h, Hole hole) {
        int roiR = Math.max(24, (int) Math.round(62.0 * w / 720.0));
        int dy = objectDy(w);
        int cx = hole.cx, cy = hole.cy + dy;
        float[] ref = new float[TPL_SIZE * TPL_SIZE * 3];
        double scale = (2.0 * roiR) / TPL_SIZE;
        for (int j = 0; j < TPL_SIZE; j++) {
            double sy = cy - roiR + (j + 0.5) * scale - 0.5;
            int y0 = (int) Math.floor(sy);
            int fy0 = (int) ((sy - y0) * 65536);
            int y1 = Math.min(h - 1, Math.max(0, y0 + 1));
            y0 = Math.min(h - 1, Math.max(0, y0));
            for (int i = 0; i < TPL_SIZE; i++) {
                double sx = cx - roiR + (i + 0.5) * scale - 0.5;
                int x0 = (int) Math.floor(sx);
                int fx0 = (int) ((sx - x0) * 65536);
                int x1 = Math.min(w - 1, Math.max(0, x0 + 1));
                x0 = Math.min(w - 1, Math.max(0, x0));
                int o = (j * TPL_SIZE + i) * 3;
                for (int c = 0; c < 3; c++) {
                    int p00 = r_of(px, stride, x0, y0, c);
                    int p01 = r_of(px, stride, x1, y0, c);
                    int p10 = r_of(px, stride, x0, y1, c);
                    int p11 = r_of(px, stride, x1, y1, c);
                    int top = p00 * (65536 - fx0) + p01 * fx0;
                    int bot = p10 * (65536 - fx0) + p11 * fx0;
                    ref[o + c] = (float) (((long) top * (65536 - fy0) + (long) bot * fy0) / 65536.0 / 65536.0);
                }
            }
        }
        return ref;
    }
}
