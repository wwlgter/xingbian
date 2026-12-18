package io.github.wwlgter.xingbian.engine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * HRIR 数据索引。
 *
 * <p>manifest.txt 每行 "方位角 仰角 文件名"。方位角按 SADIE II 的约定：
 * 从正前方 0° 起、逆时针（向左）为正。UI 里的方位角是顺时针的，这里负责换算。
 *
 * <p>数据来源：SADIE II（University of York，Apache-2.0），D1 受试者（KU 100 人头）。
 */
public final class HrtfBank {

    public static final class Entry {
        public final double sadieAz;   // SADIE II 方位角（逆时针为正）
        public final double elevation; // 仰角
        public final String path;
        /** 把这对 HRIR 的白噪能量归一到 1 的增益（同一方向左右耳共用）。 */
        public final double unitGain;
        Entry(double a, double e, String p, double g) {
            sadieAz = a; elevation = e; path = p; unitGain = g;
        }
    }

    private HrtfBank() {}

    /** 读 <dir>/manifest.txt，文件不存在返回空表。 */
    public static List<Entry> load(String dir) {
        List<Entry> out = new ArrayList<Entry>();
        if (dir == null) return out;
        File f = new File(dir, "manifest.txt");
        if (!f.isFile()) return out;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] p = line.split("\\s+");
                if (p.length < 3) continue;
                double az = Double.parseDouble(p[0]);
                double el = Double.parseDouble(p[1]);
                File wav = new File(dir, p[2]);
                if (wav.isFile()) {
                    double gain = 1.0;
                    try { gain = unitGain(wav); } catch (IOException ignored) { }
                    out.add(new Entry(az, el, wav.getAbsolutePath(), gain));
                }
            }
        } catch (Exception e) {
            return new ArrayList<Entry>();
        }
        return out;
    }

    /**
     * 计算让这对 16bit 立体声 HRIR 白噪能量为 1 的音量增益。
     * SADIE II 原始数据的各方向能量差很多（约 8 dB），直接卷积会让不同方位响度漂移。
     * 这里左右耳共用同一个增益，所以 ILD/ITD 不变。
     */
    static double unitGain(File wav) throws IOException {
        long len = wav.length();
        if (len < 44 || len > 4L * 1024 * 1024) return 1.0;
        byte[] b = new byte[(int) len];
        FileInputStream in = new FileInputStream(wav);
        try {
            int off = 0;
            while (off < b.length) {
                int n = in.read(b, off, b.length - off);
                if (n <= 0) break;
                off += n;
            }
        } finally {
            in.close();
        }
        if (b.length < 44 || b[0] != 'R' || b[1] != 'I' || b[2] != 'F' || b[3] != 'F'
                || b[8] != 'W' || b[9] != 'A' || b[10] != 'V' || b[11] != 'E') {
            return 1.0;
        }
        int channels = 0, bits = 0, dataOff = -1, dataLen = 0;
        int pos = 12;
        while (pos + 8 <= b.length) {
            int size = le32(b, pos + 4);
            int body = pos + 8;
            if (body + size > b.length) size = b.length - body;
            if (b[pos] == 'f' && b[pos + 1] == 'm' && b[pos + 2] == 't' && b[pos + 3] == ' ') {
                if (size >= 16) {
                    channels = le16(b, body + 2);
                    bits = le16(b, body + 14);
                }
            } else if (b[pos] == 'd' && b[pos + 1] == 'a' && b[pos + 2] == 't'
                    && b[pos + 3] == 'a') {
                dataOff = body;
                dataLen = size;
                break;
            }
            pos = body + size + (size & 1);
        }
        if (channels != 2 || bits != 16 || dataOff < 0 || dataLen < 4) return 1.0;
        double sum = 0.0;
        int end = Math.min(b.length, dataOff + dataLen);
        for (int i = dataOff; i + 3 < end; i += 4) {
            double l = (short) (le16(b, i)) / 32768.0;
            double r = (short) (le16(b, i + 2)) / 32768.0;
            sum += l * l + r * r;
        }
        if (sum <= 1e-12) return 1.0;
        return 1.0 / Math.sqrt(sum);
    }

    private static int le16(byte[] b, int i) {
        return (b[i] & 0xff) | ((b[i + 1] & 0xff) << 8);
    }

    private static int le32(byte[] b, int i) {
        return (b[i] & 0xff) | ((b[i + 1] & 0xff) << 8)
                | ((b[i + 2] & 0xff) << 16) | ((b[i + 3] & 0xff) << 24);
    }

    /**
     * 找最接近的 HRIR。
     * @param uiAz    UI 约定：0=正前，90=正右（顺时针）
     * @param elevation -90..90
     */
    public static Entry nearest(List<Entry> bank, double uiAz, double elevation) {
        if (bank.isEmpty()) return null;
        double sadieAz = ((360.0 - (uiAz % 360.0)) % 360.0 + 360.0) % 360.0;
        double el = Math.max(-90.0, Math.min(90.0, elevation));
        double[] v = vector(sadieAz, el);
        Entry best = null;
        double bestDot = -2;
        for (Entry e : bank) {
            double[] u = vector(e.sadieAz, e.elevation);
            double dot = u[0] * v[0] + u[1] * v[1] + u[2] * v[2];
            if (dot > bestDot) { bestDot = dot; best = e; }
        }
        return best;
    }

    /** 单位方向向量：x=右，y=上，z=前。SADIE 方位角逆时针为正。 */
    private static double[] vector(double sadieAz, double el) {
        double a = Math.toRadians(sadieAz);
        double e = Math.toRadians(el);
        return new double[]{
                -Math.cos(e) * Math.sin(a),
                Math.sin(e),
                Math.cos(e) * Math.cos(a)
        };
    }
}
