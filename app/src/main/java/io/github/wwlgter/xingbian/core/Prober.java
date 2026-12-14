package io.github.wwlgter.xingbian.core;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import io.github.wwlgter.xingbian.model.Item;
import io.github.wwlgter.xingbian.model.MediaMeta;

import java.io.File;
import java.util.Locale;

/** 探测媒体信息：先用 ffmpeg-kit 的 ffprobe，拿不到再用系统 MediaMetadataRetriever。 */
public final class Prober {

    private Prober() {}

    public static MediaMeta probe(Context ctx, Item item) {
        MediaMeta m = viaFfmpeg(ctx, item);
        if (m == null || m.isEmpty()) {
            MediaMeta alt = viaRetriever(ctx, item);
            if (alt != null) {
                if (m == null) m = alt;
                else {
                    if (m.duration <= 0) m.duration = alt.duration;
                    if (m.width <= 0 && alt.width > 0) { m.width = alt.width; m.height = alt.height; }
                    if (m.sampleRate <= 0) { m.sampleRate = alt.sampleRate; m.channels = alt.channels; }
                    if (!m.hasAudio) m.hasAudio = alt.hasAudio;
                    if (!m.hasVideo) m.hasVideo = alt.hasVideo;
                    if (m.bitrate <= 0) m.bitrate = alt.bitrate;
                }
            }
        }
        if (m == null) m = new MediaMeta();
        return m;
    }

    private static MediaMeta viaFfmpeg(Context ctx, Item item) {
        try {
            String path = inputFor(ctx, item);
            if (path == null) return null;
            return io.github.wwlgter.xingbian.engine.Probe.probe(path);
        } catch (Throwable t) {
            return null;
        }
    }

    private static MediaMeta viaRetriever(Context ctx, Item item) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            if (item.file != null) r.setDataSource(item.file.getAbsolutePath());
            else if (item.uri != null) r.setDataSource(ctx, item.uri);
            else return null;

            MediaMeta m = new MediaMeta();
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) {
                try { m.duration = Long.parseLong(d) / 1000.0; } catch (NumberFormatException ignored) {}
            }
            String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            if (w != null && h != null) {
                try {
                    m.width = Integer.parseInt(w);
                    m.height = Integer.parseInt(h);
                    m.hasVideo = m.width > 0;
                } catch (NumberFormatException ignored) {}
            }
            String br = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
            if (br != null) {
                try { m.bitrate = Long.parseLong(br); } catch (NumberFormatException ignored) {}
            }
            String hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
            String hasVideo = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO);
            if ("yes".equalsIgnoreCase(hasAudio)) m.hasAudio = true;
            if ("yes".equalsIgnoreCase(hasVideo)) m.hasVideo = true;
            if (!m.hasAudio && !m.hasVideo && m.duration > 0) m.hasAudio = true;
            if (m.hasAudio && m.sampleRate <= 0) {
                String sr = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE);
                if (sr != null) {
                    try { m.sampleRate = Integer.parseInt(sr); } catch (NumberFormatException ignored) {}
                }
            }
            return m;
        } catch (Throwable t) {
            return null;
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
    }

    /** 给 ffmpeg 用的输入串：磁盘路径直接用，SAF 文档用 ffmpeg-kit 的 SAF 管道。 */
    public static String inputFor(Context ctx, Item item) {
        if (item.file != null) return item.file.getAbsolutePath();
        if (item.uri == null) return null;
        try {
            return com.arthenica.ffmpegkit.FFmpegKitConfig.getSafParameterForRead(ctx, item.uri);
        } catch (Throwable t) {
            return null;
        }
    }

    public static String fmtSize(long bytes) {
        if (bytes < 0) return "—";
        if (bytes >= 1L << 30) return String.format(Locale.US, "%.2f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(Locale.US, "%.1f MB", bytes / (double) (1L << 20));
        if (bytes >= 1024) return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        return bytes + " B";
    }

    /** 大文件拷贝/移动的进度回调。 */
    public interface Progress { void onPercent(int p); }

    public static boolean sameFile(File a, File b) {
        try {
            return a.getCanonicalPath().equals(b.getCanonicalPath());
        } catch (Exception e) {
            return a.getAbsolutePath().equals(b.getAbsolutePath());
        }
    }

    public static Uri treeUriOf(String s) {
        try { return Uri.parse(s); } catch (Exception e) { return null; }
    }
}
