package io.github.wwlgter.xingbian.engine;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 两遍响度归一的「第一遍测量」。
 *
 * <p>单遍 loudnorm 用动态增益：慢（实测约 10 倍实时），而且会改变动态范围。
 * EBU R128 / ITU-R BS.1770 的标准做法是两遍：第一遍测出积分响度和真峰值，
 * 第二遍只套一个静态增益（线性归一）。实测快 3 倍以上且不压缩动态。
 *
 * <p>这里只用 {@code ebur128} 做测量（比 loudnorm 的 192k 内部处理快得多），
 * 测量完交给 {@link Spec.LoudnessMeasurement}，由 FfmpegArgs 决定第二遍怎么套增益。
 */
public final class LoudnessMeter {

    private LoudnessMeter() {}

    /** 测量结果。 */
    public static final class Result {
        /** 积分响度 LUFS（-inf 表示太安静测不到）。 */
        public double integratedLufs;
        /** 真峰值 dBTP。 */
        public double truePeakDb;
        /** 响度范围 LU。 */
        public double lra;
        /** 是否可以只套静态增益（线性归一）。 */
        public boolean linearOk;

        Result(double i, double tp, double lra, boolean ok) {
            this.integratedLufs = i;
            this.truePeakDb = tp;
            this.lra = lra;
            this.linearOk = ok;
        }
    }

    /**
     * 解析 ffmpeg 的 ebur128 输出，取最后一次积分读数。
     *
     * @param stderr ffmpeg 的 stderr 文本
     */
    public static Result parse(String stderr) {
        double integrated = Double.NEGATIVE_INFINITY;
        double peak = Double.NEGATIVE_INFINITY;
        double lra = 0;
        String[] lines = stderr == null ? new String[0] : stderr.split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.startsWith("I:")) {
                String[] parts = line.split("\\s+");
                if (parts.length >= 2) {
                    try {
                        integrated = Double.parseDouble(parts[1]);
                        if (parts.length >= 5) lra = Double.parseDouble(parts[4]);
                    } catch (NumberFormatException ignored) { }
                }
            } else if (line.startsWith("Peak:")) {
                String[] parts = line.split("\\s+");
                if (parts.length >= 2) {
                    try { peak = Double.parseDouble(parts[1]); } catch (NumberFormatException ignored) { }
                }
            }
        }
        boolean ok = !Double.isInfinite(integrated) && !Double.isInfinite(peak);
        return new Result(integrated, peak, lra, ok);
    }

    /**
     * 由测量结果算出第二遍该套的静态增益（dB）。
     *
     * @param targetLufs 目标积分响度
     * @param truePeak   真峰值上限（dBTP）
     * @return 增益 dB；如果不能线性归一（例如真峰会超限）返回 null
     */
    public static Double linearGainDb(Result r, int targetLufs, double truePeak) {
        if (r == null || !r.linearOk) return null;
        double g = targetLufs - r.integratedLufs;
        // 真峰值不能超上限：超了就压低（仍然线性，只是响度达不到目标）
        if (r.truePeakDb + g > truePeak) {
            g = truePeak - r.truePeakDb;
        }
        if (g < -60.0 || g > 60.0) return null;
        return g;
    }

    /** 把测量结果转成 Spec 里用的结构。 */
    public static Spec.LoudnessMeasurement toSpec(Result r, int targetLufs, double truePeak) {
        Double g = linearGainDb(r, targetLufs, truePeak);
        if (g == null) {
            return new Spec.LoudnessMeasurement(
                Double.isInfinite(r.integratedLufs) ? 0 : r.integratedLufs,
                Double.isInfinite(r.truePeakDb) ? 0 : r.truePeakDb,
                r.lra, 0, false);
        }
        // targetOffset = 额外要补的量：静态增益 = (target - inputI) + offset = g
        double offset = g - (targetLufs - r.integratedLufs);
        return new Spec.LoudnessMeasurement(r.integratedLufs, r.truePeakDb, r.lra, offset, true);
    }

    /** 拼出第一遍测量的滤镜参数。 */
    public static String measureFilter(int sampleRate) {
        return "ebur128=peak=true:framelog=quiet";
    }

    /** 读干跑到 EOF 的 stderr（供 parse 用）。 */
    public static String readAll(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        String line;
        while ((line = br.readLine()) != null) sb.append(line).append('\n');
        return sb.toString();
    }

    /** 供 UI 显示的格式化。 */
    public static String describe(double lufs) {
        if (Double.isInfinite(lufs)) return "测不到";
        return String.format(Locale.US, "%.1f LUFS", lufs);
    }
}
