package io.github.wwlgter.xingbian.engine;

/**
 * 音频保留片段：源文件里 [start, end] 秒这一段会被保留。
 * 一串 Segment 就是一条「剪辑清单」，可以删段、复制段、调顺序。
 */
public final class Segment {
    public final double start;
    public final double end;

    public Segment(double start, double end) {
        this.start = start;
        this.end = end;
    }

    public double length() { return end - start; }
}
