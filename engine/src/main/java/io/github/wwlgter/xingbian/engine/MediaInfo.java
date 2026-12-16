package io.github.wwlgter.xingbian.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ffprobe 输出的解析结果。零依赖，自己带一个够用的 JSON 读取器。
 */
public final class MediaInfo {
    public double duration; public long size; public long bitrate;
    public boolean hasAudio, hasVideo;
    public String audioCodec, videoCodec;
    public int sampleRate, channels, width, height;
    public double fps;
    /** 音频码率（bps）。0 = 探测不到（比如有些 lossless 流）。 */
    public long audioBitRate;
    /** 位深（bits_per_sample / bits_per_raw_sample）；没有就按 sample_fmt 推断。 */
    public int audioBitsPerSample;
    public String audioSampleFmt;
    /** 封面（attached_pic）在输入里的流序号；-1 = 没有。 */
    public int coverStreamIndex = -1;
    public boolean hasCover;

    /** 视频旋转角度（0/90/180/270），从 EXIF 或 displaymatrix 读出来；解析不到是 0。 */
    public int rotation;

    /** 第一条字幕/数据流是否存在，REMUX 时用来判断是否要保留。 */
    public boolean hasOtherStreams;

    /** 是否存在字幕流（subrip/ass/mov_text 等）。 */
    public boolean hasSubtitle;

    private MediaInfo() {}

    /** 解析 `ffprobe -v error -show_format -show_streams -of json` 的输出。 */
    public static MediaInfo parse(String ffprobeJson) {
        if (ffprobeJson == null) {
            throw new IllegalArgumentException("ffprobe 输出为空");
        }
        Object root = new JsonReader(ffprobeJson).parse();
        if (!(root instanceof Map)) {
            throw new IllegalArgumentException("ffprobe 输出不是 JSON 对象");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> obj = (Map<String, Object>) root;
        MediaInfo info = new MediaInfo();

        Object fmt = obj.get("format");
        if (fmt instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> f = (Map<String, Object>) fmt;
            info.duration = num(f.get("duration"), 0);
            info.size = (long) num(f.get("size"), 0);
            info.bitrate = (long) num(f.get("bit_rate"), 0);
        }

        Object streams = obj.get("streams");
        if (streams instanceof List) {
            double bestFps = 0;
            for (Object item : (List<?>) streams) {
                if (!(item instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> s = (Map<String, Object>) item;
                String type = str(s.get("codec_type"));
                String codec = str(s.get("codec_name"));
                if ("audio".equals(type)) {
                    // 只认第一条音轨，其余的只用于 hasAudio
                    if (!info.hasAudio) {
                        info.audioCodec = codec;
                        info.sampleRate = (int) num(s.get("sample_rate"), 0);
                        info.channels = (int) num(s.get("channels"), 0);
                        info.audioBitRate = (long) num(s.get("bit_rate"), 0);
                        int bits = (int) num(s.get("bits_per_sample"), 0);
                        if (bits <= 0) bits = (int) num(s.get("bits_per_raw_sample"), 0);
                        info.audioSampleFmt = str(s.get("sample_fmt"));
                        if (bits <= 0) bits = bitsFromFmt(info.audioSampleFmt);
                        info.audioBitsPerSample = bits;
                    }
                    info.hasAudio = true;
                } else if ("video".equals(type)) {
                    boolean attachedPic = false;
                    Object disp = s.get("disposition");
                    if (disp instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> d = (Map<String, Object>) disp;
                        attachedPic = num(d.get("attached_pic"), 0) > 0;
                    }
                    if (attachedPic) {
                        info.hasCover = true;
                        info.coverStreamIndex = (int) num(s.get("index"), -1);
                        if (info.coverStreamIndex < 0) info.coverStreamIndex = (int) num(s.get("index"), 0);
                        continue;
                    }
                    if (!info.hasVideo) {
                        info.videoCodec = codec;
                        info.width = (int) num(s.get("width"), 0);
                        info.height = (int) num(s.get("height"), 0);
                        bestFps = parseFps(str(s.get("avg_frame_rate")));
                        if (bestFps <= 0) bestFps = parseFps(str(s.get("r_frame_rate")));
                        info.rotation = parseRotation(s);
                    }
                    info.hasVideo = true;
                } else if ("subtitle".equals(type)) {
                    info.hasSubtitle = true;
                } else {
                    info.hasOtherStreams = true;
                }
            }
            info.fps = bestFps;
        }
        return info;
    }

    private static int bitsFromFmt(String fmt) {
        if (fmt == null) return 0;
        if (fmt.startsWith("s16") || fmt.startsWith("u16")) return 16;
        if (fmt.startsWith("s32") || fmt.startsWith("flt") || fmt.startsWith("dbl")) return 32;
        if (fmt.startsWith("s64") || fmt.startsWith("dbl")) return 64;
        if (fmt.startsWith("u8") || fmt.startsWith("s8")) return 8;
        if (fmt.startsWith("s24")) return 24;
        return 0;
    }

    /** 一行中文摘要，UI 标题栏直接用。 */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        if (hasVideo) {
            sb.append(videoCodec == null ? "视频" : videoCodec).append(' ')
              .append(width).append('x').append(height);
            if (fps > 0) {
                sb.append(' ').append(trimNum(fps)).append("fps");
            }
            if (rotation != 0) {
                sb.append(" 旋转").append(rotation).append('°');
            }
        }
        if (hasAudio) {
            if (sb.length() > 0) sb.append(" + ");
            sb.append(audioCodec == null ? "音频" : audioCodec).append(' ')
              .append(sampleRate).append("Hz ").append(channels).append("声道");
        }
        if (sb.length() == 0) {
            sb.append("无音视频轨");
        }
        sb.append(" · ").append(fmtDuration(duration));
        if (size > 0) {
            sb.append(" · ").append(fmtSize(size));
        }
        if (bitrate > 0) {
            sb.append(" · ").append(bitrate / 1000).append("kbps");
        }
        return sb.toString();
    }

    private static String fmtDuration(double d) {
        if (d <= 0) return "未知时长";
        long total = (long) Math.round(d);
        long h = total / 3600, m = (total % 3600) / 60, s = total % 60;
        StringBuilder sb = new StringBuilder();
        if (h > 0) sb.append(h).append(':');
        if (h > 0 || m > 0) sb.append(h > 0 && m < 10 ? "0" + m : String.valueOf(m)).append(':');
        sb.append(s < 10 && sb.length() > 0 ? "0" + s : String.valueOf(s));
        return sb.toString();
    }

    private static String fmtSize(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return trimNum(bytes / (1024.0 * 1024 * 1024)) + "GB";
        if (bytes >= 1024L * 1024) return trimNum(bytes / (1024.0 * 1024)) + "MB";
        if (bytes >= 1024L) return trimNum(bytes / 1024.0) + "KB";
        return bytes + "B";
    }

    private static String trimNum(double v) {
        if (v == Math.floor(v) && !Double.isInfinite(v)) return String.valueOf((long) v);
        return String.valueOf(Math.round(v * 10) / 10.0);
    }

    private static double num(Object o, double def) {
        if (o instanceof Number) return ((Number) o).doubleValue();
        if (o instanceof String) {
            try { return Double.parseDouble(((String) o).trim()); }
            catch (NumberFormatException e) { return def; }
        }
        return def;
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }

    /** "30000/1001" -> 29.97；"25/1" -> 25；"0/0" -> 0 */
    private static double parseFps(String v) {
        if (v == null || v.length() == 0) return 0;
        int slash = v.indexOf('/');
        try {
            if (slash < 0) return Double.parseDouble(v);
            double num = Double.parseDouble(v.substring(0, slash));
            double den = Double.parseDouble(v.substring(slash + 1));
            if (den == 0) return 0;
            return num / den;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int parseRotation(Map<String, Object> s) {
        // 1) tags.rotate（旧式 EXIF）
        Object tags = s.get("tags");
        if (tags instanceof Map) {
            Object r = ((Map<?, ?>) tags).get("rotate");
            if (r != null) return normalizeRotation((int) num(r, 0));
        }
        // 2) side_data_list[].rotation（displaymatrix，ffmpeg 6 起常见，值为负数）
        Object sdl = s.get("side_data_list");
        if (sdl instanceof List) {
            for (Object item : (List<?>) sdl) {
                if (!(item instanceof Map)) continue;
                Map<?, ?> d = (Map<?, ?>) item;
                if (d.containsKey("rotation")) {
                    return normalizeRotation((int) num(d.get("rotation"), 0));
                }
            }
        }
        return 0;
    }

    private static int normalizeRotation(int r) {
        int v = r % 360;
        if (v < 0) v += 360;
        return v;
    }

    // ------------------------------------------------------------------
    // 极简 JSON 读取器：只求能读 ffprobe 的输出，不追求完整规范。
    // ------------------------------------------------------------------
    private static final class JsonReader {
        private final String src;
        private int pos;

        JsonReader(String s) { this.src = s; }

        Object parse() {
            skipWs();
            Object v = readValue();
            skipWs();
            return v;
        }

        private Object readValue() {
            skipWs();
            if (pos >= src.length()) throw err("意外结束");
            char c = src.charAt(pos);
            switch (c) {
                case '{': return readObject();
                case '[': return readArray();
                case '"': return readString();
                case 't': expect("true"); return Boolean.TRUE;
                case 'f': expect("false"); return Boolean.FALSE;
                case 'n': expect("null"); return null;
                default: return readNumber();
            }
        }

        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            pos++; // {
            skipWs();
            if (peek() == '}') { pos++; return map; }
            while (true) {
                skipWs();
                if (peek() != '"') throw err("对象键必须是字符串");
                String key = readString();
                skipWs();
                if (peek() != ':') throw err("缺少 :");
                pos++;
                Object val = readValue();
                map.put(key, val);
                skipWs();
                char c = peek();
                if (c == ',') { pos++; continue; }
                if (c == '}') { pos++; return map; }
                throw err("对象里出现意外字符 " + c);
            }
        }

        private List<Object> readArray() {
            List<Object> list = new ArrayList<Object>();
            pos++; // [
            skipWs();
            if (peek() == ']') { pos++; return list; }
            while (true) {
                list.add(readValue());
                skipWs();
                char c = peek();
                if (c == ',') { pos++; continue; }
                if (c == ']') { pos++; return list; }
                throw err("数组里出现意外字符 " + c);
            }
        }

        private String readString() {
            pos++; // 开头的引号
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (pos >= src.length()) throw err("字符串没有结束");
                char c = src.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c != '\\') { sb.append(c); continue; }
                if (pos >= src.length()) throw err("转义没有结束");
                char e = src.charAt(pos++);
                switch (e) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (pos + 4 > src.length()) throw err("\\u 不完整");
                        sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                        pos += 4;
                        break;
                    default: throw err("未知转义 \\" + e);
                }
            }
        }

        private Object readNumber() {
            int start = pos;
            if (peek() == '-' || peek() == '+') pos++;
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if ((c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E' || c == '-' || c == '+') pos++;
                else break;
            }
            if (start == pos) throw err("该有数字的位置是 " + peek());
            String text = src.substring(start, pos);
            try {
                if (text.indexOf('.') < 0 && text.indexOf('e') < 0 && text.indexOf('E') < 0) {
                    return Long.valueOf(text);
                }
                return Double.valueOf(text);
            } catch (NumberFormatException e) {
                throw err("数字读不懂: " + text);
            }
        }

        private void expect(String word) {
            if (!src.startsWith(word, pos)) throw err("应为 " + word);
            pos += word.length();
        }

        private char peek() { return pos < src.length() ? src.charAt(pos) : '\0'; }

        private void skipWs() {
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        private IllegalArgumentException err(String msg) {
            return new IllegalArgumentException("ffprobe JSON 解析失败（位置 " + pos + "）：" + msg);
        }
    }
}
