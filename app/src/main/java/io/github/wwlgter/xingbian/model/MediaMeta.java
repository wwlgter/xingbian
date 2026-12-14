package io.github.wwlgter.xingbian.model;

/** 探测到的媒体信息。ffprobe 拿不到时退回用 MediaMetadataRetriever。 */
public final class MediaMeta {

    public double duration;      // 秒
    public long bitrate;
    public boolean hasAudio, hasVideo;
    public String audioCodec, videoCodec, format;
    public int sampleRate, channels;
    public int width, height;
    public double fps;

    public boolean isEmpty() {
        return duration <= 0 && !hasAudio && !hasVideo && width <= 0;
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        if (hasVideo && width > 0) {
            sb.append(width).append('×').append(height);
            if (fps > 0.5) sb.append(' ').append(trim(fps)).append("fps");
            if (videoCodec != null) sb.append(' ').append(videoCodec.toUpperCase(java.util.Locale.US));
        }
        if (hasAudio) {
            if (sb.length() > 0) sb.append(" · ");
            if (audioCodec != null) sb.append(audioCodec.toUpperCase(java.util.Locale.US));
            if (channels > 0) sb.append(' ').append(channels).append("ch");
            if (sampleRate > 0) sb.append(' ').append(sampleRate / 1000.0).append("kHz");
        }
        if (duration > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(fmtDuration(duration));
        }
        if (sb.length() == 0) sb.append("无法识别");
        return sb.toString();
    }

    public static String fmtDuration(double sec) {
        long s = (long) Math.round(sec);
        long h = s / 3600, m = (s % 3600) / 60, r = s % 60;
        if (h > 0) return String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, r);
        return String.format(java.util.Locale.US, "%d:%02d", m, r);
    }

    private static String trim(double v) {
        if (Math.abs(v - Math.round(v)) < 0.05) return String.valueOf(Math.round(v));
        return String.format(java.util.Locale.US, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
