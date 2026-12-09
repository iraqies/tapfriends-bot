import com.tapfriends.bot.core.BotCore;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Local test harness for BotCore: runs the EXACT shipped core against
 * real gameplay frames and checks expected actions.
 *
 * Compile & run from repo root:
 *   javac -d tools/core_test/out app/src/main/java/com/tapfriends/bot/core/BotCore.java tools/core_test/TestMain.java
 *   java -cp tools/core_test/out TestMain
 */
public class TestMain {

    static final String FRAMES = System.getenv().getOrDefault(
            "FRAMES_DIR", "C:\\Users\\iraqies\\AppData\\Local\\Temp\\opencode\\tapframes");
    static final String ASSETS = "app/src/main/assets";

    // expected action per (frame, hole index); all unlisted holes = EMPTY.
    // frames 00-04 (chat/loading/countdown): must never produce TARGET.
    static final Map<String, Map<Integer, BotCore.Action>> TRUTH = new HashMap<>();

    static {
        put("frame_05.jpg", BotCore.Action.EMPTY, -1); // marker: whole board empty
        put("frame_06.jpg", BotCore.Action.EMPTY, -1);
        put("frame_07.jpg", BotCore.Action.TARGET, 0);
        put("frame_07.jpg", BotCore.Action.TARGET, 3); // avatar peeking out
        put("frame_08.jpg", BotCore.Action.TARGET, 3);
        put("frame_09.jpg", BotCore.Action.TARGET, 5);
        put("frame_10.jpg", BotCore.Action.TARGET, 2); // avatar peeking out
        put("frame_11.jpg", BotCore.Action.TARGET, 2);
        put("frame_12.jpg", BotCore.Action.TARGET, 0);
        put("frame_13.jpg", BotCore.Action.TARGET, 8);
        put("frame_14.jpg", BotCore.Action.TARGET, 4);
        put("frame_15.jpg", BotCore.Action.TARGET, 6);
        put("frame_16.jpg", BotCore.Action.TARGET, 6);
        put("frame_17.jpg", BotCore.Action.TARGET, 3);
        put("frame_18.jpg", BotCore.Action.TARGET, 7);
        put("frame_19.jpg", BotCore.Action.TARGET, 8);
        put("frame_20.jpg", BotCore.Action.BOMB, 6);
        put("frame_21.jpg", BotCore.Action.BOMB, 6);
        put("frame_22.jpg", BotCore.Action.TARGET, 7);
        put("frame_23.jpg", BotCore.Action.TARGET, 0);
        put("frame_23.jpg", BotCore.Action.SKULL, 8);
        put("frame_24.jpg", BotCore.Action.TARGET, 1);
        put("frame_25.jpg", BotCore.Action.TARGET, 1);
        put("frame_25.jpg", BotCore.Action.TARGET, 2);
        put("frame_25.jpg", BotCore.Action.BOMB, 4);
        put("frame_26.jpg", BotCore.Action.TARGET, 2);
        put("frame_27.jpg", BotCore.Action.TARGET, 0);
        put("frame_27.jpg", BotCore.Action.TARGET, 8);
        put("frame_28.jpg", BotCore.Action.TARGET, 2);
        put("frame_29.jpg", BotCore.Action.TARGET, 3);
    }

    static void put(String f, BotCore.Action a, int idx) {
        TRUTH.computeIfAbsent(f, k -> new HashMap<>()).put(idx, a);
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

    static BotCore.Template loadTpl(String name) throws Exception {
        byte[] rgb = Files.readAllBytes(Path.of(ASSETS, name + ".tpl"));
        byte[] mask = Files.readAllBytes(Path.of(ASSETS, name + ".mask"));
        float[] f = new float[rgb.length];
        for (int i = 0; i < rgb.length; i++) f[i] = rgb[i] & 0xFF;
        boolean[] m = new boolean[mask.length];
        for (int i = 0; i < mask.length; i++) m[i] = mask[i] != 0;
        return new BotCore.Template(f, m);
    }

    public static void main(String[] args) throws Exception {
        BotCore.Template bomb = loadTpl("bomb");
        BotCore.Template skull = loadTpl("skull");

        File dir = new File(FRAMES);
        File calFile = new File(dir, "frame_05.jpg");
        BufferedImage calImg = ImageIO.read(calFile);
        byte[] calPx = rgba(calImg);
        int cw = calImg.getWidth(), ch = calImg.getHeight();

        BotCore.Calibration cal = BotCore.calibrate(calPx, cw * 4, cw, ch);
        if (cal == null) {
            System.out.println("FAIL: calibration on frame_05 found no board");
            System.exit(1);
        }
        System.out.print("calibrated holes:");
        for (BotCore.Hole h : cal.holes) System.out.print(" (" + h.cx + "," + h.cy + ",r" + h.r + ")");
        System.out.println();

        float[] refs[] = new float[9][];
        for (int i = 0; i < 9; i++) {
            refs[i] = BotCore.referencePatch(calPx, cw * 4, cw, ch, cal.holes[i]);
        }
        double calBright = BotCore.fieldBrightness(calPx, cw * 4, cw, ch);
        double minBright = calBright * 0.75;
        System.out.printf("calibration brightness %.1f -> runtime guard %.1f%n", calBright, minBright);

        int pass = 0, fail = 0;
        File[] frames = dir.listFiles((d, n) -> n.startsWith("frame_") && n.endsWith(".jpg"));
        java.util.Arrays.sort(frames);
        for (File f : frames) {
            BufferedImage img = ImageIO.read(f);
            byte[] px = rgba(img);
            int w = img.getWidth(), h = img.getHeight();
            double bright = BotCore.fieldBrightness(px, w * 4, w, h);
            boolean active = bright >= 0 && bright >= minBright;
            StringBuilder sb = new StringBuilder();
            sb.append(String.format("%-14s bright=%3.0f active=%-5s ", f.getName(),
                    Math.max(bright, 0), active));
            boolean frameOk = true;
            Map<Integer, BotCore.Action> expect = TRUTH.getOrDefault(f.getName(), Map.of());
            boolean expectEmptyBoard = expect.containsKey(-1);

            for (int i = 0; i < 9; i++) {
                BotCore.Result res;
                if (!active) {
                    res = new BotCore.Result(BotCore.Action.EMPTY, 0, 0, 0);
                } else {
                    res = BotCore.classify(px, w * 4, w, h, cal.holes[i], refs[i], bomb, skull);
                }
                BotCore.Action got = res.action;
                sb.append(got == BotCore.Action.EMPTY ? "." : got.name().charAt(0)).append(' ');

                BotCore.Action want;
                if (expectEmptyBoard) {
                    want = BotCore.Action.EMPTY;
                } else {
                    want = expect.getOrDefault(i, BotCore.Action.EMPTY);
                }
                // frames 00-04 (no truth entries): TARGET is never allowed
                boolean noTruth = !expectEmptyBoard && expect.isEmpty();
                if (noTruth) {
                    if (got == BotCore.Action.TARGET) frameOk = false;
                } else if (got != want) {
                    frameOk = false;
                    sb.append("[idx").append(i).append(" want ").append(want)
                      .append(" got ").append(got)
                      .append(String.format(" a=%.2f b=%.2f s=%.2f]", res.objArea, res.bombScore, res.skullScore));
                }
            }
            System.out.println(sb);
            if (frameOk) pass++; else fail++;
        }
        System.out.println();
        System.out.println((fail == 0 ? "ALL FRAMES PASS" : fail + " FRAMES FAIL") + "  (" + pass + " pass)");
        System.exit(fail == 0 ? 0 : 1);
    }
}
