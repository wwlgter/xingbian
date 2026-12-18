package io.github.wwlgter.xingbian.engine;

/**
 * 时间轴上的一个片段：源文件 [srcStart, srcEnd] 秒这段，放在时间轴 at 秒处。
 * 与 {@link Segment} 的区别：Segment 只按顺序拼接（没有位置），Clip 有自己的时间轴位置。
 */
public final class Clip {
    public final double srcStart;
    public final double srcEnd;
    public final double at;
    /** 片段自己的音量（dB）与淡入淡出（秒），0 表示不处理。 */
    public final double gainDb;
    public final double fadeIn;
    public final double fadeOut;

    public Clip(double srcStart, double srcEnd, double at) {
        this(srcStart, srcEnd, at, 0.0, 0.0, 0.0);
    }

    public Clip(double srcStart, double srcEnd, double at,
                double gainDb, double fadeIn, double fadeOut) {
        this.srcStart = srcStart;
        this.srcEnd = srcEnd;
        this.at = at;
        this.gainDb = gainDb;
        this.fadeIn = fadeIn;
        this.fadeOut = fadeOut;
    }

    public double length() { return srcEnd - srcStart; }
}
