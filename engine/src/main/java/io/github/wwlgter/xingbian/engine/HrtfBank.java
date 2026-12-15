package io.github.wwlgter.xingbian.engine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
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
        Entry(double a, double e, String p) { sadieAz = a; elevation = e; path = p; }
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
                if (wav.isFile()) out.add(new Entry(az, el, wav.getAbsolutePath()));
            }
        } catch (Exception e) {
            return new ArrayList<Entry>();
        }
        return out;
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
