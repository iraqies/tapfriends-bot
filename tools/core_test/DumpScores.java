import com.tapfriends.bot.core.BotCore;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/** Dump objArea / bombNCC / skullNCC / darkFrac for every visible object. */
public class DumpScores {

    public static void main(String[] args) throws Exception {
        String FRAMES = System.getenv().getOrDefault(
                "FRAMES_DIR", "C:\\Users\\iraqies\\AppData\\Local\\Temp\\opencode\\tapframes");
        String ASSETS = "app/src/main/assets";

        BotCore.Template bomb = load(ASSETS, "bomb");
        BotCore.Template skull = load(ASSETS, "skull");

        File calFile = new File(FRAMES, "frame_05.jpg");
        BufferedImage calImg = ImageIO.read(calFile);
        byte[] calPx = rgba(calImg);
        int cw = calImg.getWidth(), ch = calImg.getHeight();
        BotCore.Calibration cal = BotCore.calibrate(calPx, cw * 4, cw, ch);

        float[][] refs = new float[9][];
        for (int i = 0; i < 9; i++) refs[i] = BotCore.referencePatch(calPx, cw * 4, cw, ch, cal.holes[i]);

        System.out.printf("%-14s %3s %7s %7s %7s %7s%n", "frame", "idx", "area", "bomb", "skull", "dark");
        File[] frames = new File(FRAMES).listFiles((d, n) -> n.startsWith("frame_") && n.endsWith(".jpg"));
        java.util.Arrays.sort(frames);
        for (File f : frames) {
            BufferedImage img = ImageIO.read(f);
            byte[] px = rgba(img);
            int w = img.getWidth(), h = img.getHeight();
            if (BotCore.fieldBrightness(px, w * 4, w, h) < 149) continue;
            for (int i = 0; i < 9; i++) {
                BotCore.Result res = BotCore.classify(px, w * 4, w, h, cal.holes[i], refs[i], bomb, skull);
                if (res.objArea < 0.08) continue;
                // dark fraction of object pixels (V<40 within the object mask)
                double dark = darkFrac(px, w * 4, w, h, cal.holes[i], refs[i]);
                System.out.printf("%-14s %3d %7.3f %7.3f %7.3f %7.3f%n",
                        f.getName(), i, res.objArea, res.bombScore, res.skullScore, dark);
            }
        }
    }

    /** fraction of object pixels with V<40 (mirrors classify's ROI geometry) */
    static double darkFrac(byte[] px, int stride, int w, int h, BotCore.Hole hole, float[] ref) {
        int roiR = Math.max(24, (int) Math.round(62.0 * w / 720.0));
        int dy = -(int) Math.round(18.0 * w / 720.0);
        int cx = hole.cx, cy = hole.cy + dy;
        int N = BotCore.TPL_SIZE;
        int obj = 0, dark = 0;
        double scale = (2.0 * roiR) / N;
        for (int j = 0; j < N; j++) {
            double sy = cy - roiR + (j + 0.5) * scale - 0.5;
            int y0 = Math.min(h - 1, Math.max(0, (int) Math.floor(sy)));
            for (int i = 0; i < N; i++) {
                double sx = cx - roiR + (i + 0.5) * scale - 0.5;
                int x0 = Math.min(w - 1, Math.max(0, (int) Math.floor(sx)));
                int off = y0 * stride + x0 * 4;
                int rr = px[off] & 0xFF, gg = px[off + 1] & 0xFF, bb = px[off + 2] & 0xFF;
                int o = (j * N + i) * 3;
                int dist = Math.abs(rr - (int) ref[o]) + Math.abs(gg - (int) ref[o + 1]) + Math.abs(bb - (int) ref[o + 2]);
                if (dist > 90) {
                    obj++;
                    if (Math.max(rr, Math.max(gg, bb)) < 40) dark++;
                }
            }
        }
        return obj == 0 ? 0 : (double) dark / obj;
    }

    static BotCore.Template load(String dir, String name) throws Exception {
        byte[] rgb = Files.readAllBytes(Path.of(dir, name + ".tpl"));
        byte[] mask = Files.readAllBytes(Path.of(dir, name + ".mask"));
        float[] f = new float[rgb.length];
        for (int i = 0; i < rgb.length; i++) f[i] = rgb[i] & 0xFF;
        boolean[] m = new boolean[mask.length];
        for (int i = 0; i < mask.length; i++) m[i] = mask[i] != 0;
        return new BotCore.Template(f, m);
    }

    static byte[] rgba(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        byte[] out = new byte[w * h * 4];
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            img.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int p = row[x];
                int o = (y * w + x) * 4;
                out[o] = (byte) ((p >> 16) & 0xFF);
                out[o + 1] = (byte) ((p >> 8) & 0xFF);
                out[o + 2] = (byte) (p & 0xFF);
                out[o + 3] = (byte) 0xFF;
            }
        }
        return out;
    }
}
