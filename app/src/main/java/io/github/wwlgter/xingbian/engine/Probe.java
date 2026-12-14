package io.github.wwlgter.xingbian.engine;

import android.content.Context;

import com.arthenica.ffmpegkit.FFprobeKit;
import com.arthenica.ffmpegkit.FFprobeSession;
import com.arthenica.ffmpegkit.ReturnCode;

import io.github.wwlgter.xingbian.model.MediaMeta;

import java.util.ArrayList;
import java.util.List;

/** 用 ffmpeg-kit 自带的 ffprobe 探测媒体，拿到原始 JSON 后交给 MediaInfo 解析。 */
public final class Probe {

    private Probe() {}

    /** 同步跑 ffprobe，返回原始 JSON 文本；失败返回 null。 */
    public static String raw(String path) {
        try {
            FFprobeSession s = FFprobeKit.executeWithArguments(new String[]{
                    "-v", "error",
                    "-print_format", "json",
                    "-show_format",
                    "-show_streams",
                    path
            });
            if (s == null) return null;
            if (!ReturnCode.isSuccess(s.getReturnCode())) return null;
            String out = s.getOutput();
            return out != null && out.length() > 8 ? out : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 给 SAF 文档求 ffmpeg 能读的输入串。 */
    public static String rawInputFor(Context ctx, io.github.wwlgter.xingbian.model.Item item) {
        if (item.file != null) return item.file.getAbsolutePath();
        if (item.uri == null) return null;
        try {
            return com.arthenica.ffmpegkit.FFmpegKitConfig.getSafParameterForRead(ctx, item.uri);
        } catch (Throwable t) {
            return null;
        }
    }

    public static MediaMeta probe(String path) {
        try {
            String json = raw(path);
            if (json == null) return null;
            MediaInfo info = MediaInfo.parse(json);
            return toMeta(info);
        } catch (Throwable t) {
            return null;
        }
    }

    public static MediaMeta toMeta(MediaInfo info) {
        MediaMeta m = new MediaMeta();
        m.duration = info.duration;
        m.bitrate = info.bitrate;
        m.hasAudio = info.hasAudio;
        m.hasVideo = info.hasVideo;
        m.audioCodec = info.audioCodec;
        m.videoCodec = info.videoCodec;
        m.sampleRate = info.sampleRate;
        m.channels = info.channels;
        m.width = info.width;
        m.height = info.height;
        m.fps = info.fps;
        return m;
    }

    /** 探测并保留引擎原生的 MediaInfo（淡出起点、容器校验要用）。 */
    public static MediaInfo probeInfo(String path) {
        try {
            String json = raw(path);
            if (json == null) return null;
            return MediaInfo.parse(json);
        } catch (Throwable t) {
            return null;
        }
    }

}
