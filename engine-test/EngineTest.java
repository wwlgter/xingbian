import io.github.wwlgter.xingbian.engine.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 引擎的真实 ffmpeg 验证。每个用例都真的调 /usr/bin/ffmpeg 跑，
 * 再用 ffprobe 检查产物；只断言字符串的用例单独放在「纯参数」一组里。
 *
 * 用法：java EngineTest <mediaDir> <outDir>
 */
public class EngineTest {

    static final String FFMPEG = ffmpegBin("ffmpeg");
    static final String FFPROBE = ffmpegBin("ffprobe");

    /** 优先用 /usr/bin 下的，没有就交给 PATH。 */
    static String ffmpegBin(String name) {
        java.io.File f = new java.io.File("/usr/bin/" + name);
        return f.canExecute() ? f.getAbsolutePath() : name;
    }
    static String MEDIA, OUT;

    static int pass = 0, fail = 0;
    static final List<String> failures = new ArrayList<String>();

    // ---------------------------------------------------------------
    public static void main(String[] args) throws Exception {
        MEDIA = args[0];
        OUT = args[1];
        new File(OUT).mkdirs();

        System.out.println("=== 1. Preset × 素材（真实 ffmpeg）===");
        presetMatrix();

        System.out.println();
        System.out.println("=== 2. 音频功能逐项（真实 ffmpeg）===");
        audioFeatures();

        System.out.println();
        System.out.println("=== 3. 视频 / 图片 / REMUX（真实 ffmpeg）===");
        videoImageRemux();

        System.out.println();
        System.out.println("=== 4. 错误路径（预期报错）===");
        errorPaths();

        System.out.println();
        System.out.println("=== 5. 空间声场 / HRTF 3D（真实 ffmpeg）===");
        spatialFeatures();

        System.out.println();
        System.out.println("=== 6. 音频片段拼接（真实 ffmpeg）===");
        segmentFeatures();

        System.out.println();
        System.out.println("=== 7. 视频裁剪（真实 ffmpeg）===");
        videoTrimFeatures();

        System.out.println();
        System.out.println("=== 7b. 音质：复制/无损/无处理/元数据/HRTF 环绕 ===");
        qualityFeatures();

        System.out.println();
        System.out.println("=== 8. 时间轴片段（真实 ffmpeg）===");
        timelineFeatures();

        System.out.println();
        System.out.println("=== 9. 纯参数与 API（不跑 ffmpeg）===");
        pureArgs();

        System.out.println();
        System.out.println("=========================================");
        System.out.println("总计: " + (pass + fail) + "  PASS=" + pass + "  FAIL=" + fail);
        if (!failures.isEmpty()) {
            System.out.println("失败用例：");
            for (String f : failures) System.out.println("  - " + f);
        }
        System.out.println(fail == 0 ? "结果: 全绿" : "结果: 有失败");
        System.exit(fail == 0 ? 0 : 1);
    }

    // ---------------------------------------------------------------
    // 用例框架
    // ---------------------------------------------------------------
    interface Body { void run() throws Exception; }

    static void t(String id, Body b) {
        try {
            b.run();
            pass++;
            System.out.println("PASS  " + id);
        } catch (Throwable e) {
            fail++;
            String msg = e.getClass().getSimpleName() + ": " + e.getMessage();
            failures.add(id + " -> " + msg);
            System.out.println("FAIL  " + id + "  <<< " + msg);
        }
    }

    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    static void eq(Object actual, Object expected, String what) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(what + " 期望 " + expected + "，实际 " + actual);
        }
    }

    static void near(double actual, double expected, double tol, String what) {
        if (Math.abs(actual - expected) > tol) {
            throw new AssertionError(what + " 期望 " + expected + "±" + tol + "，实际 " + actual);
        }
    }

    // ---------------------------------------------------------------
    // ffmpeg / ffprobe 调用
    // ---------------------------------------------------------------
    static class Run { int rc; String out, err; }

    static Run exec(List<String> cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        Process p = pb.start();
        final InputStream so = p.getInputStream(), se = p.getErrorStream();
        final ByteArrayOutputStream bo = new ByteArrayOutputStream(), be = new ByteArrayOutputStream();
        Thread t1 = drain(so, bo), t2 = drain(se, be);
        int rc = p.waitFor();
        t1.join(); t2.join();
        Run r = new Run();
        r.rc = rc;
        r.out = new String(bo.toByteArray(), Charset.forName("UTF-8"));
        r.err = new String(be.toByteArray(), Charset.forName("UTF-8"));
        return r;
    }

    static Thread drain(final InputStream in, final ByteArrayOutputStream to) {
        Thread t = new Thread(new Runnable() {
            public void run() {
                byte[] buf = new byte[8192];
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) to.write(buf, 0, n);
                } catch (Exception ignored) { }
            }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** 用引擎参数真的跑 ffmpeg，要求成功。 */
    static Run ffmpeg(Spec s, String outPath) throws Exception {
        List<String> cmd = new ArrayList<String>();
        cmd.add(FFMPEG);
        cmd.addAll(Arrays.asList(FfmpegArgs.build(s)));
        Run r = exec(cmd);
        if (r.rc != 0) {
            throw new AssertionError("ffmpeg rc=" + r.rc + " 命令=" + FfmpegArgs.describe(s)
                    + "\n      stderr=" + tail(r.err, 400));
        }
        return r;
    }

    static Run ffmpegRaw(String... a) throws Exception {
        List<String> cmd = new ArrayList<String>();
        cmd.add(FFMPEG);
        cmd.addAll(Arrays.asList(a));
        return exec(cmd);
    }

    static String ffprobeJson(String path) throws Exception {
        Run r = exec(Arrays.asList(FFPROBE, "-v", "error", "-show_format", "-show_streams", "-of", "json", path));
        if (r.rc != 0) throw new AssertionError("ffprobe 失败 rc=" + r.rc + " " + tail(r.err, 300));
        return r.out;
    }

    static MediaInfo probe(String path) throws Exception {
        return MediaInfo.parse(ffprobeJson(path));
    }

    static String tail(String s, int n) {
        if (s == null) return "";
        s = s.replace('\n', ' ').trim();
        return s.length() <= n ? s : s.substring(s.length() - n);
    }

    /** 完整解码，stderr 必须为空。 */
    static void decodeClean(String path) throws Exception {
        Run r = ffmpegRaw("-hide_banner", "-nostdin", "-v", "error", "-i", path, "-f", "null", "-");
        if (r.rc != 0) throw new AssertionError("解码失败 rc=" + r.rc + " " + tail(r.err, 300));
        if (r.err.trim().length() > 0) throw new AssertionError("解码有报错输出：" + tail(r.err, 300));
    }

    static void nonEmpty(String path) throws Exception {
        File f = new File(path);
        check(f.isFile(), "产物不存在：" + path);
        check(f.length() > 1000, "产物太小（" + f.length() + " 字节）：" + path);
    }

    /** 左右声道互相关系数：1 = 完全相同（最窄），越低越宽。 */
    static double stereoCorr(String path) throws Exception {
        java.io.File f = new java.io.File(path);
        ProcessBuilder pb = new ProcessBuilder("ffmpeg", "-v", "error", "-i", path,
                "-f", "s16le", "-ac", "2", "-ar", "48000", "-");
        pb.redirectErrorStream(true);
        Process p = pb.start();
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = p.getInputStream().read(buf)) > 0) bo.write(buf, 0, n);
        p.waitFor();
        byte[] raw = bo.toByteArray();
        int frames = raw.length / 4;
        if (frames < 100) return 1.0;
        double sl = 0, sr = 0, sll = 0, srr = 0, slr = 0;
        for (int i = 0; i < frames; i += 4) {
            int l = (raw[i * 4] & 0xff) | (raw[i * 4 + 1] << 8);
            int r = (raw[i * 4 + 2] & 0xff) | (raw[i * 4 + 3] << 8);
            sl += l; sr += r; sll += (double) l * l; srr += (double) r * r; slr += (double) l * r;
        }
        double cnt = (frames + 3) / 4;
        double ml = sl / cnt, mr = sr / cnt;
        double num = slr - cnt * ml * mr;
        double dl = Math.sqrt(Math.max(1e-9, sll - cnt * ml * ml));
        double dr = Math.sqrt(Math.max(1e-9, srr - cnt * mr * mr));
        return num / (dl * dr);
    }

    static void runRaw(String[] args) throws Exception {
        java.util.List<String> l = new java.util.ArrayList<String>();
        l.add("ffmpeg"); for (String x : args) l.add(x);
        ProcessBuilder pb = new ProcessBuilder(l);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        StringBuilder sb = new StringBuilder();
        java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()));
        String line;
        while ((line = br.readLine()) != null) sb.append(line).append('\n');
        p.waitFor();
        if (p.exitValue() != 0) throw new AssertionError("ffmpeg 失败: " + sb);
    }

    static double peakDb(String path) throws Exception {
        return peakDbWindow(path, -1, 0);
    }

    /** 从 ss 秒处取 len 秒的窗口测峰值；ss<0 表示从头。 */
    static double peakDbWindow(String path, double ss, double len) throws Exception {
        List<String> cmd = new ArrayList<String>();
        cmd.add(FFMPEG);
        cmd.add("-hide_banner");
        cmd.add("-nostdin");
        if (ss >= 0) { cmd.add("-ss"); cmd.add(String.valueOf(ss)); }
        if (len > 0) { cmd.add("-t"); cmd.add(String.valueOf(len)); }
        cmd.add("-i");
        cmd.add(path);
        cmd.add("-af");
        cmd.add("volumedetect");
        cmd.add("-f");
        cmd.add("null");
        cmd.add("-");
        Run r = exec(cmd);
        for (String line : r.err.split("\n")) {
            int i = line.indexOf("max_volume:");
            if (i >= 0) {
                String v = line.substring(i + "max_volume:".length()).trim();
                return Double.parseDouble(v.split(" ")[0]);
            }
        }
        throw new AssertionError("拿不到 max_volume：" + tail(r.err, 200));
    }

    /** 文件末尾 len 秒的峰值（用来验证淡出确实落到底）。 */
    static double tailPeakDb(String path, double from, double len) throws Exception {
        return peakDbWindow(path, from, len);
    }

    static double lufs(String path) throws Exception {
        Run r = ffmpegRaw("-hide_banner", "-nostdin", "-i", path, "-af", "ebur128", "-f", "null", "-");
        String last = null;
        for (String line : r.err.split("\n")) {
            String s = line.trim();
            if (s.startsWith("I:") && s.contains("LUFS")) last = s;
        }
        if (last == null) throw new AssertionError("拿不到响度：" + tail(r.err, 200));
        return Double.parseDouble(last.substring(2).trim().split(" ")[0]);
    }

    /** -c copy 的包 md5，证明没有重编码。 */
    static String packetMd5(String path, String stream) throws Exception {
        Run r = ffmpegRaw("-hide_banner", "-loglevel", "error", "-i", path, "-map", stream, "-c", "copy", "-f", "md5", "-");
        if (r.rc != 0) throw new AssertionError("md5 失败 " + tail(r.err, 200));
        return r.out.trim();
    }

    /** 解码成 PCM（s32le）后的 md5，用来证明无损转码逐样本一致。 */
    static String pcmMd5(String path) throws Exception {
        Run r = ffmpegRaw("-hide_banner", "-loglevel", "error", "-i", path, "-map", "0:a:0", "-c:a", "pcm_s32le", "-f", "md5", "-");
        if (r.rc != 0) throw new AssertionError("pcm md5 失败 " + tail(r.err, 200));
        return r.out.trim();
    }

    /** 解码成 16bit PCM 后的 md5（源/直通输出都按同一精度比较）。 */
    static String pcm16Md5(String path) throws Exception {
        Run r = ffmpegRaw("-hide_banner", "-loglevel", "error", "-i", path, "-map", "0:a:0", "-c:a", "pcm_s16le", "-f", "md5", "-");
        if (r.rc != 0) throw new AssertionError("pcm16 md5 失败 " + tail(r.err, 200));
        return r.out.trim();
    }

    static String streamTypes(String path) throws Exception {
        Run r = exec(Arrays.asList(FFPROBE, "-v", "error", "-show_entries", "stream=codec_type,codec_name",
                "-of", "csv=p=0", path));
        return r.out.trim().replace("\n", " ");
    }

    static boolean moovFirst(String path) throws Exception {
        byte[] b = Files.readAllBytes(Paths.get(path));
        int moov = indexOf(b, "moov"), mdat = indexOf(b, "mdat");
        return moov > 0 && mdat > 0 && moov < mdat;
    }

    static int indexOf(byte[] b, String needle) {
        byte[] n = needle.getBytes(Charset.forName("US-ASCII"));
        for (int i = 0; i + n.length <= b.length; i++) {
            boolean ok = true;
            for (int j = 0; j < n.length; j++) if (b[i + j] != n[j]) { ok = false; break; }
            if (ok) return i;
        }
        return -1;
    }

    /** "h264,video aac,audio ..." 这种形态里的 codec_type 计数。 */
    static int countType(String path, String type) throws Exception {
        int n = 0;
        for (String line : streamTypes(path).split(" ")) {
            if (line.length() == 0) continue;
            String[] parts = line.split(",");
            if (parts.length >= 2 && parts[1].equals(type)) n++;
        }
        return n;
    }

    static String m(String name) { return MEDIA + "/" + name; }

    static String o(String name) { return OUT + "/" + name; }

    static Spec preset(String id, String in, String out) {
        Presets.Preset p = Presets.byId(id);
        check(p != null, "找不到预设 " + id);
        Spec s = specOfMode(p.mode, in, out);
        p.apply(s);
        s.input = in;
        s.output = out;
        return s;
    }

    /** 按模式建对应的 Spec —— 以前靠 id 前缀猜，换容器预设会被当成 VIDEO。 */
    static Spec specOfMode(Spec.Mode mode, String in, String out) {
        switch (mode) {
            case VIDEO: return Spec.video(in, out);
            case IMAGE: return Spec.image(in, out);
            case REMUX: return Spec.remux(in, out);
            default: return Spec.audio(in, out);
        }
    }

    /** 带 MediaInfo 的 Spec（淡出、loudnorm 收尾采样率都靠它）。 */
    static Spec withInfo(Spec s) throws Exception {
        s.info = probe(s.input);
        return s;
    }

    // ---------------------------------------------------------------
    // 1. Preset × 素材
    // ---------------------------------------------------------------
    static void presetMatrix() throws Exception {
        // ---- asmr-voice：保留原声道，256k；显式降噪+响度 ----
        t("preset asmr-voice × stereo48_av.mp4（保留立体声）", new Body() { public void run() throws Exception {
            String out = o("p_asmr_stereo.mp3");
            Spec s = withInfo(preset("asmr-voice", m("stereo48_av.mp4"), out));
            ffmpeg(s, out);
            nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "mp3", "编码"); eq(i.sampleRate, 48000, "采样率"); eq(i.channels, 2, "声道");
            check(i.hasVideo == false, "不该有视频轨");
            near(i.duration, 5.0, 0.3, "时长");
            near(i.bitrate / 1000.0, 256, 28, "码率");
        }});

        t("preset asmr-voice × audio_only.m4a", new Body() { public void run() throws Exception {
            String out = o("p_asmr_m4a.mp3");
            Spec s = withInfo(preset("asmr-voice", m("audio_only.m4a"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "mp3", "编码"); eq(i.sampleRate, 48000, "采样率"); eq(i.channels, 2, "声道");
        }});

        t("preset asmr-voice × mono441_av.mp4（采样率跟随源，不降到 48k）", new Body() { public void run() throws Exception {
            String out = o("p_asmr_mono.mp3");
            Spec s = withInfo(preset("asmr-voice", m("mono441_av.mp4"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.sampleRate, 44100, "采样率应跟随源"); eq(i.channels, 1, "声道");
        }});

        // ---- podcast：192k，不处理响度 ----
        t("preset podcast × stereo48_av.mp4", new Body() { public void run() throws Exception {
            String out = o("p_podcast.mp3");
            Spec s = withInfo(preset("podcast", m("stereo48_av.mp4"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "mp3", "编码"); eq(i.sampleRate, 48000, "采样率应跟随源"); eq(i.channels, 2, "声道");
            near(i.bitrate / 1000.0, 192, 24, "码率");
        }});

        t("preset podcast × audio_only.m4a", new Body() { public void run() throws Exception {
            String out = o("p_podcast_m4a.mp3");
            Spec s = withInfo(preset("podcast", m("audio_only.m4a"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.sampleRate, 48000, "采样率应跟随源"); eq(i.channels, 2, "声道");
        }});

        // ---- music-hifi：立体声 320k，不降噪不归一 ----
        t("preset music-hifi × stereo48_av.mp4（保持 48k）", new Body() { public void run() throws Exception {
            String out = o("p_hifi.mp3");
            Spec s = withInfo(preset("music-hifi", m("stereo48_av.mp4"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "mp3", "编码"); eq(i.sampleRate, 48000, "采样率"); eq(i.channels, 2, "声道");
            near(i.bitrate / 1000.0, 320, 30, "码率");
        }});

        t("preset music-hifi × surround51.mkv（5.1→立体声）", new Body() { public void run() throws Exception {
            String out = o("p_hifi_51.mp3");
            Spec s = withInfo(preset("music-hifi", m("surround51.mkv"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.channels, 2, "声道");
        }});

        // ---- audiobook：单声道 22.05k 64k ----
        t("preset audiobook × stereo48_av.mp4", new Body() { public void run() throws Exception {
            String out = o("p_audiobook.mp3");
            Spec s = withInfo(preset("audiobook", m("stereo48_av.mp4"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.sampleRate, 22050, "采样率"); eq(i.channels, 1, "声道");
            near(i.bitrate / 1000.0, 64, 12, "码率");
        }});

        t("preset audiobook × mono441_av.mp4", new Body() { public void run() throws Exception {
            String out = o("p_audiobook_mono.mp3");
            Spec s = withInfo(preset("audiobook", m("mono441_av.mp4"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).sampleRate, 22050, "采样率");
        }});

        // ---- ringtone：裁 30 秒内 + 淡出 ----
        t("preset ringtone × stereo48_av.mp4（5s 素材整段 + 尾部淡出）", new Body() { public void run() throws Exception {
            String out = o("p_ringtone.mp3");
            Spec s = withInfo(preset("ringtone", m("stereo48_av.mp4"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.sampleRate, 48000, "采样率应跟随源"); eq(i.channels, 2, "声道");
            near(i.duration, 5.0, 0.3, "时长");
            // 末尾必须接近静音：只看最后 30ms（150ms 时还在淡出的线性斜坡上，实测 -41dB）
            double tailPeak = tailPeakDb(out, i.duration - 0.03, 0.03);
            check(tailPeak < -45, "结尾应接近静音，实际峰值 " + tailPeak + " dB");
        }});

        // ---- lossless-wav ----
        t("preset lossless-wav × stereo48_av.mp4（保持 48k/2ch）", new Body() { public void run() throws Exception {
            String out = o("p_wav.wav");
            Spec s = withInfo(preset("lossless-wav", m("stereo48_av.mp4"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "pcm_s24le", "编码"); eq(i.sampleRate, 48000, "采样率"); eq(i.channels, 2, "声道");
        }});

        t("preset lossless-wav × surround51.mkv（保持 6 声道）", new Body() { public void run() throws Exception {
            String out = o("p_wav_51.wav");
            Spec s = withInfo(preset("lossless-wav", m("surround51.mkv"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "pcm_s24le", "编码");
            eq(i.channels, 6, "声道");
        }});

        t("preset lossless-wav × mono441_av.mp4（保持 44.1k/单声道）", new Body() { public void run() throws Exception {
            String out = o("p_wav_mono.wav");
            Spec s = withInfo(preset("lossless-wav", m("mono441_av.mp4"), out));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.sampleRate, 44100, "采样率"); eq(i.channels, 1, "声道");
        }});

        // ---- video-mp4-1080p ----
        t("preset video-mp4-1080p × stereo48_av.mp4", new Body() { public void run() throws Exception {
            String out = o("p_v1080.mp4");
            Spec s = preset("video-mp4-1080p", m("stereo48_av.mp4"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.videoCodec, "h264", "视频编码"); eq(i.height, 1080, "高度");
            eq(i.audioCodec, "aac", "音频编码"); eq(i.channels, 2, "声道");
            near(i.duration, 5.0, 0.3, "时长");
            check(moovFirst(out), "moov 应在 mdat 之前（faststart）");
        }});

        // ---- video-mp4-720p ----
        t("preset video-mp4-720p × stereo48_av.mp4", new Body() { public void run() throws Exception {
            String out = o("p_v720.mp4");
            Spec s = preset("video-mp4-720p", m("stereo48_av.mp4"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.videoCodec, "h264", "视频编码"); eq(i.height, 720, "高度");
            eq(i.audioCodec, "aac", "音频编码");
            check(moovFirst(out), "moov 应在 mdat 之前（faststart）");
        }});

        t("preset video-mp4-720p × surround51.mkv（保留全部音视频轨）", new Body() { public void run() throws Exception {
            String out = o("p_v720_51.mp4");
            Spec s = preset("video-mp4-720p", m("surround51.mkv"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.videoCodec, "h264", "视频编码"); eq(i.height, 720, "高度");
            eq(i.audioCodec, "aac", "音频编码");
        }});

        // ---- video-copy-remux ----
        t("preset video-copy-remux × stereo48_av.mp4（包 md5 一致）", new Body() { public void run() throws Exception {
            String out = o("p_vcopy.mp4");
            Spec s = preset("video-copy-remux", m("stereo48_av.mp4"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(packetMd5(out, "0:v:0"), packetMd5(m("stereo48_av.mp4"), "0:v:0"), "视频包 md5");
            eq(packetMd5(out, "0:a:0"), packetMd5(m("stereo48_av.mp4"), "0:a:0"), "音频包 md5");
            check(moovFirst(out), "moov 应在 mdat 之前（faststart）");
        }});

        t("preset video-copy-remux × with_subtitle.mkv → mp4（字幕转 mov_text）", new Body() { public void run() throws Exception {
            String out = o("p_vcopy_sub.mp4");
            Spec s = preset("video-copy-remux", m("with_subtitle.mkv"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            String types = streamTypes(out);
            check(types.contains("subtitle"), "应保留字幕轨，实际：" + types);
            check(types.contains("mov_text"), "字幕应转成 mov_text，实际：" + types);
        }});

        // ---- image-jpg ----
        t("preset image-jpg × photo_2000x1500.png（最长边 1920）", new Body() { public void run() throws Exception {
            String out = o("p_img.jpg");
            Spec s = preset("image-jpg", m("photo_2000x1500.png"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.videoCodec, "mjpeg", "编码");
            eq(i.width, 1920, "宽"); eq(i.height, 1440, "高");
        }});

        t("preset image-jpg × photo_exif_rot90.jpg（按 EXIF 转正后 1440x1920）", new Body() { public void run() throws Exception {
            String out = o("p_img_rot.jpg");
            Spec s = preset("image-jpg", m("photo_exif_rot90.jpg"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.width, 1440, "宽"); eq(i.height, 1920, "高");
        }});

        // ---- image-png（原 WebP 档：ffmpeg-kit 8.1.9 不再打包 libwebp 编码器）----
        t("preset image-png × photo_2000x1500.png（无损，尺寸不变）", new Body() { public void run() throws Exception {
            String out = o("p_img.png");
            Spec s = preset("image-png", m("photo_2000x1500.png"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.videoCodec, "png", "编码");
            eq(i.width, 2000, "宽"); eq(i.height, 1500, "高");
        }});

        // PNG 档不缩边（无损就该原样），所以只验证 EXIF 转正：源 2000x1500 旋转 90° → 1500x2000
        t("preset image-png × photo_exif_rot90.jpg（按 EXIF 转正后 1500x2000，不缩边）", new Body() { public void run() throws Exception {
            String out = o("p_img_rot.png");
            Spec s = preset("image-png", m("photo_exif_rot90.jpg"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.width, 1500, "宽"); eq(i.height, 2000, "高");
        }});

        // ---- 11 个预设都在，名字中文、desc 非空 ----
        t("Presets.all() 至少 16 个且字段齐全", new Body() { public void run() throws Exception {
            List<Presets.Preset> all = Presets.all();
            check(all.size() >= 16, "预设数 " + all.size());
            for (Presets.Preset p : all) {
                check(p.id != null && p.id.equals(p.id.toLowerCase()) && p.id.matches("[a-z0-9-]+"), "id 应为英文小写：" + p.id);
                check(p.name != null && p.name.length() > 0, "name 为空：" + p.id);
                check(p.desc != null && p.desc.length() > 0, "desc 为空：" + p.id);
            }
            String[] need = {"audio-best", "mp3-hq", "aac-hq", "flac-lossless",
                    "asmr-voice", "asmr-surround", "podcast", "music-hifi", "audiobook", "ringtone",
                    "lossless-wav", "video-mp4-1080p", "video-mp4-720p", "video-copy-remux",
                    "image-jpg", "image-png"};
            for (String id : need) check(Presets.byId(id) != null, "缺预设 " + id);
        }});
    }

    // ---------------------------------------------------------------
    // 2. 音频功能逐项
    // ---------------------------------------------------------------
    static void audioFeatures() throws Exception {
        final String SRC = m("stereo48_av.mp4");

        t("AUDIO aac 128k → .m4a（faststart）", new Body() { public void run() throws Exception {
            String out = o("a_aac.m4a");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "aac"; s.bitrateKbps = 128; s.faststart = true;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "aac", "编码"); eq(i.sampleRate, 48000, "采样率"); eq(i.channels, 2, "声道");
            check(moovFirst(out), "moov 应在 mdat 之前");
        }});

        t("AUDIO flac（无码率参数）", new Body() { public void run() throws Exception {
            String out = o("a_flac.flac");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "flac";
            String[] a = FfmpegArgs.build(s);
            for (String x : a) check(!x.startsWith("-b:a"), "flac 不该有 -b:a：" + Arrays.toString(a));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "flac", "编码"); eq(i.sampleRate, 48000, "采样率");
        }});

        t("AUDIO libopus 96k → .opus", new Body() { public void run() throws Exception {
            String out = o("a_opus.opus");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "libopus"; s.bitrateKbps = 96;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).audioCodec, "opus", "编码");
        }});

        t("AUDIO pcm_s16le → .wav", new Body() { public void run() throws Exception {
            String out = o("a_pcm.wav");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "pcm_s16le";
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "pcm_s16le", "编码"); eq(i.sampleRate, 48000, "采样率"); eq(i.channels, 2, "声道");
        }});

        t("AUDIO copy（不重编码，包 md5 一致）", new Body() { public void run() throws Exception {
            String out = o("a_copy.m4a");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "copy";
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(packetMd5(out, "0:a:0"), packetMd5(SRC, "0:a:0"), "音频包 md5");
        }});

        t("AUDIO mp3 VBR -q:a 0（体积大于 q:a 9）", new Body() { public void run() throws Exception {
            String o0 = o("a_vbr0.mp3"), o9 = o("a_vbr9.mp3");
            Spec s0 = Spec.audio(SRC, o0); s0.audioCodec = "libmp3lame"; s0.vbrQuality = 0;
            Spec s9 = Spec.audio(SRC, o9); s9.audioCodec = "libmp3lame"; s9.vbrQuality = 9;
            ffmpeg(s0, o0); ffmpeg(s9, o9);
            decodeClean(o0); decodeClean(o9);
            long a = new File(o0).length(), b = new File(o9).length();
            check(a > b, "q:a 0 (" + a + ") 应大于 q:a 9 (" + b + ")");
        }});

        t("AUDIO 降噪 afftdn（nr 映射 0..100 → 1..97）", new Body() { public void run() throws Exception {
            String out = o("a_denoise.mp3");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 192; s.denoise = true; s.denoiseStrength = 50;
            String[] a = FfmpegArgs.build(s);
            String af = null;
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-af")) af = a[i + 1];
            check(af != null && af.startsWith("afftdn=nr=49"), "期望 nr=49，实际 " + af);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
        }});

        t("AUDIO 响度归一 → 实测 -16 LUFS 附近", new Body() { public void run() throws Exception {
            String out = o("a_loud.mp3");
            Spec s = withInfo(Spec.audio(SRC, out));
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 192;
            s.loudnorm = true; s.targetLufs = -16; s.truePeak = -1.5;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            near(lufs(out), -16.0, 1.5, "响度");
        }});

        t("AUDIO 响度归一 → flac 不被拉到 192k（收尾采样率）", new Body() { public void run() throws Exception {
            String out = o("a_loud.flac");
            Spec s = withInfo(Spec.audio(SRC, out));
            s.audioCodec = "flac"; s.loudnorm = true;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).sampleRate, 48000, "采样率");
        }});

        t("AUDIO 响度归一 → aac 不被拉到 96k（收尾采样率）", new Body() { public void run() throws Exception {
            String out = o("a_loud.m4a");
            Spec s = withInfo(Spec.audio(SRC, out));
            s.audioCodec = "aac"; s.bitrateKbps = 128; s.loudnorm = true;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).sampleRate, 48000, "采样率");
        }});

        t("AUDIO 响度归一 + 44.1k 源 → 回到 44.1k", new Body() { public void run() throws Exception {
            String out = o("a_loud_44.flac");
            Spec s = withInfo(Spec.audio(m("mono441_av.mp4"), out));
            s.audioCodec = "flac"; s.loudnorm = true;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).sampleRate, 44100, "采样率");
        }});

        t("AUDIO 响度归一（两遍线性）→ 实测 -16 LUFS 附近且比单遍快", new Body() { public void run() throws Exception {
            String out = o("a_loud2.flac");
            Spec s = withInfo(Spec.audio(SRC, out));
            s.audioCodec = "flac";
            s.loudnorm = true; s.targetLufs = -16; s.truePeak = -1.5;
            // 第一遍：测量
            Run meas = ffmpegRaw("-hide_banner", "-nostdin", "-i", SRC,
                    "-af", "ebur128=peak=true:framelog=quiet", "-f", "null", "-");
            LoudnessMeter.Result r = LoudnessMeter.parse(meas.err);
            check(r.linearOk, "应测到响度，实际 " + r.integratedLufs);
            s.loudness = LoudnessMeter.toSpec(r, -16, -1.5);
            check(s.loudness.linearOk, "应能线性归一");
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            near(lufs(out), -16.0, 1.0, "两遍线性响度");
            // 第二遍的滤镜里应该是静态增益，不是 loudnorm（快很多）
            String[] a = FfmpegArgs.build(s);
            boolean hasLoudnorm = false, hasVolume = false;
            for (int i = 0; i < a.length - 1; i++) {
                if (a[i].equals("-af") && a[i + 1].contains("loudnorm")) hasLoudnorm = true;
                if (a[i].equals("-af") && a[i + 1].contains("volume=")) hasVolume = true;
            }
            check(!hasLoudnorm, "两遍线性时不该再用 loudnorm 动态模式");
            check(hasVolume, "两遍线性时应该套静态增益：" + Arrays.toString(a));
        }});

        t("AUDIO 响度归一（没有测量结果时退回单遍 loudnorm）", new Body() { public void run() throws Exception {
            Spec s = withInfo(Spec.audio(SRC, o("a_loud3.flac")));
            s.audioCodec = "flac"; s.loudnorm = true; s.targetLufs = -16;
            String[] a = FfmpegArgs.build(s);
            boolean hasLoudnorm = false;
            for (int i = 0; i < a.length - 1; i++) {
                if (a[i].equals("-af") && a[i + 1].contains("loudnorm")) hasLoudnorm = true;
            }
            check(hasLoudnorm, "没有测量结果时应该用单遍 loudnorm：" + Arrays.toString(a));
        }});

        t("AUDIO 低音/高音 ±6dB（链里 bass 在 treble 之前）", new Body() { public void run() throws Exception {
            String out = o("a_eq.mp3");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 192; s.bassDb = 6; s.trebleDb = -6;
            String[] a = FfmpegArgs.build(s);
            String af = "";
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-af")) af = a[i + 1];
            eq(af, "bass=g=6,treble=g=-6", "-af");
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
        }});

        t("AUDIO 环绕 1 haas（单声道源也能出立体声，不爆音）", new Body() { public void run() throws Exception {
            String out = o("a_haas.wav");
            Spec s = Spec.audio(m("mono441_av.mp4"), out);
            s.audioCodec = "pcm_s16le"; s.surround = 1;
            String[] a = FfmpegArgs.build(s);
            String af = "";
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-af")) af = a[i + 1];
            check(af.contains("haas="), "应含 haas：" + af);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.channels, 2, "声道");
            check(peakDb(out) < -3.0, "峰值过高：" + peakDb(out));
        }});

        t("AUDIO 环绕 2 stereowiden（不爆音）", new Body() { public void run() throws Exception {
            String out = o("a_sw.wav");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "pcm_s16le"; s.surround = 2;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).channels, 2, "声道");
            check(peakDb(out) < -3.0, "峰值过高：" + peakDb(out));
        }});

        t("AUDIO 环绕 3 extrastereo（m=2.0，不爆音）", new Body() { public void run() throws Exception {
            String out = o("a_es.wav");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "pcm_s16le"; s.surround = 3;
            String[] a = FfmpegArgs.build(s);
            String af = "";
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-af")) af = a[i + 1];
            check(af.contains("extrastereo=m=2.0"), "应含 extrastereo=m=2.0：" + af);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            check(peakDb(out) < -3.0, "峰值过高：" + peakDb(out));
        }});

        // 回归：stereowiden / extrastereo 靠左右声道已有的差异工作，源是左右相同（ASMR 常见）
        // 时单独用等于没做。引擎必须先叠 haas 制造差异，否则这两档对用户是假的。
        t("环绕 2/3 在左右相同的源上确实变宽", new Body() { public void run() throws Exception {
            String same = o("a_same.wav");
            // 造一个左右完全相同的立体声源
            String[] mk = {"-hide_banner", "-nostdin", "-y", "-f", "lavfi",
                    "-i", "anoisesrc=d=3:c=pink:a=0.1",
                    "-af", "pan=stereo|c0=c0|c1=c0", "-ar", "48000", same};
            runRaw(mk);
            nonEmpty(same);
            double base = stereoCorr(same);
            check(base > 0.99, "基准源左右应几乎相同，实际相关系数 " + base);

            for (int mode = 2; mode <= 3; mode++) {
                String out = o("a_wide" + mode + ".wav");
                Spec s = Spec.audio(same, out);
                s.audioCodec = "pcm_s16le"; s.surround = mode;
                ffmpeg(s, out); nonEmpty(out); decodeClean(out);
                double c = stereoCorr(out);
                check(c < 0.6, "环绕 " + mode + " 应显著拉宽，相关系数却是 " + c);
                check(peakDb(out) < -3.0, "环绕 " + mode + " 峰值过高：" + peakDb(out));
            }
        }});

        t("AUDIO 环绕在 5.1 源上先降到立体声", new Body() { public void run() throws Exception {
            String out = o("a_haas51.wav");
            Spec s = Spec.audio(m("surround51.mkv"), out);
            s.audioCodec = "pcm_s16le"; s.surround = 1;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).channels, 2, "声道");
        }});

        t("AUDIO 增益 +6dB（峰值抬高约 6dB）", new Body() { public void run() throws Exception {
            String base = o("a_gain_base.wav"), out = o("a_gain6.wav");
            Spec b = Spec.audio(SRC, base); b.audioCodec = "pcm_s16le";
            Spec s = Spec.audio(SRC, out); s.audioCodec = "pcm_s16le"; s.gainDb = 6;
            ffmpeg(b, base); ffmpeg(s, out);
            near(peakDb(out) - peakDb(base), 6.0, 0.6, "增益差");
        }});

        t("AUDIO 变速 2.0（时长减半）", new Body() { public void run() throws Exception {
            String out = o("a_tempo2.wav");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "pcm_s16le"; s.tempo = 2.0;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            near(probe(out).duration, 2.5, 0.2, "时长");
        }});

        t("AUDIO 变速 0.5（时长翻倍）", new Body() { public void run() throws Exception {
            String out = o("a_tempo05.wav");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "pcm_s16le"; s.tempo = 0.5;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            near(probe(out).duration, 10.0, 0.4, "时长");
        }});

        t("AUDIO 淡入 1s（开头接近静音）", new Body() { public void run() throws Exception {
            String out = o("a_fadein.wav");
            Spec s = withInfo(Spec.audio(SRC, out));
            s.audioCodec = "pcm_s16le"; s.fadeIn = 1.0;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            Run r = ffmpegRaw("-hide_banner", "-nostdin", "-t", "0.05", "-i", out, "-af", "volumedetect", "-f", "null", "-");
            double p = -99;
            for (String line : r.err.split("\n")) {
                int k = line.indexOf("max_volume:");
                if (k >= 0) p = Double.parseDouble(line.substring(k + 11).trim().split(" ")[0]);
            }
            check(p < -40, "开头应接近静音，实际峰值 " + p + " dB");
        }});
        t("AUDIO 淡出 1s（st 用实际时长算，结尾接近静音）", new Body() { public void run() throws Exception {
            String out = o("a_fadeout.wav");
            Spec s = withInfo(Spec.audio(SRC, out));
            s.audioCodec = "pcm_s16le"; s.fadeOut = 1.0;
            String[] a = FfmpegArgs.build(s);
            String af = "";
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-af")) af = a[i + 1];
            check(af.contains("afade=t=out:st="), "应含淡出：" + af);
            double d = probe(SRC).duration;
            check(af.contains("st=" + trimNum(d - 1.0)), "淡出起点应为 " + (d - 1.0) + "，实际 " + af);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            double dur = probe(out).duration;
            double p = tailPeakDb(out, dur - 0.03, 0.03);
            check(p < -45, "结尾应接近静音，实际峰值 " + p + " dB");
        }});

        t("AUDIO 淡出 + 裁剪（st 按裁剪后的长度算）", new Body() { public void run() throws Exception {
            String out = o("a_trim_fade.wav");
            Spec s = withInfo(Spec.audio(SRC, out));
            s.audioCodec = "pcm_s16le"; s.trimStart = 1.0; s.trimEnd = 3.0; s.fadeOut = 0.5;
            String[] a = FfmpegArgs.build(s);
            String af = "";
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-af")) af = a[i + 1];
            check(af.contains("afade=t=out:st=1.5:d=0.5"), "淡出起点应为 1.5，实际 " + af);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            near(probe(out).duration, 2.0, 0.15, "时长");
        }});

        t("AUDIO 时长未知时不加淡出（不给错的时间）", new Body() { public void run() throws Exception {
            Spec s = Spec.audio(SRC, o("x.mp3"));
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 128; s.fadeOut = 1.0;
            s.info = null; s.trimEnd = 0;
            String[] a = FfmpegArgs.build(s);
            for (String x : a) check(!x.contains("afade=t=out"), "时长未知不应加淡出：" + Arrays.toString(a));
        }});

        t("AUDIO 裁剪 -ss/-to 在 -i 之前（输入端快裁）", new Body() { public void run() throws Exception {
            String out = o("a_trim.wav");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "pcm_s16le"; s.trimStart = 1.0; s.trimEnd = 3.0;
            String[] a = FfmpegArgs.build(s);
            int iIdx = -1, ssIdx = -1, toIdx = -1;
            for (int i = 0; i < a.length; i++) {
                if (a[i].equals("-i")) iIdx = i;
                if (a[i].equals("-ss")) ssIdx = i;
                if (a[i].equals("-to")) toIdx = i;
            }
            check(ssIdx > 0 && ssIdx < iIdx, "-ss 应在 -i 之前：" + Arrays.toString(a));
            check(toIdx > 0 && toIdx < iIdx, "-to 应在 -i 之前：" + Arrays.toString(a));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            near(probe(out).duration, 2.0, 0.15, "时长");
        }});

        t("AUDIO 采样率 22050 + 单声道", new Body() { public void run() throws Exception {
            String out = o("a_22k.wav");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "pcm_s16le"; s.sampleRate = 22050; s.channels = 1;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.sampleRate, 22050, "采样率"); eq(i.channels, 1, "声道");
        }});

        t("AUDIO 全链：降噪→环绕→低音→增益→变速→淡入淡出→响度", new Body() { public void run() throws Exception {
            String out = o("a_fullchain.mp3");
            Spec s = withInfo(Spec.audio(SRC, out));
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 192;
            s.denoise = true; s.denoiseStrength = 20;
            s.loudnorm = true;
            s.bassDb = 3; s.trebleDb = 2;
            s.surround = 1;
            s.gainDb = -2;
            s.tempo = 1.1;
            s.fadeIn = 0.3; s.fadeOut = 0.5;
            String[] a = FfmpegArgs.build(s);
            String af = "";
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-af")) af = a[i + 1];
            // 顺序固定：响度归一必须放在所有电平处理之后，否则增益会把目标响度顶偏
            String[] order = {"afftdn", "haas", "aecho", "bass", "volume", "atempo",
                    "afade=t=in", "afade=t=out", "loudnorm", "aresample"};
            int prev = -1;
            for (String key : order) {
                int at = af.indexOf(key);
                check(at >= 0, "链里缺 " + key + "：" + af);
                check(at > prev, "顺序不对，" + key + " 应靠后：" + af);
                prev = at;
            }
            // 只用一次 -af
            int afCount = 0;
            for (String x : a) if (x.equals("-af")) afCount++;
            eq(afCount, 1, "-af 次数");
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "mp3", "编码"); eq(i.sampleRate, 48000, "采样率"); eq(i.channels, 2, "声道");
            near(i.duration, 5.0 / 1.1, 0.35, "时长");
        }});

        // 环绕三条实测指标，锁死之前那两个坑：
        //  1) 「加宽」在单声道源上原本什么都不做（左右相关仍是 1.000）；
        //  2) 加宽会让单声道互相抵消，整段掉 10 dB，用户听到的是「变小声」。
        t("环绕：耳机变宽 / 外放有尾巴 / 响度不掉（单声道源）", new Body() { public void run() throws Exception {
            // 0.35 秒粉噪 + 0.45 秒静音，循环 6 次：既有停顿（测外放尾巴），又是宽带（接近真实素材）
            String src = o("burst_mono.wav");
            runRaw(new String[]{"-v", "error", "-y", "-f", "lavfi",
                    "-i", "anoisesrc=color=pink:amplitude=0.3:duration=4.8:sample_rate=48000",
                    "-af", "volume='if(lt(mod(t,0.8),0.35),1,0)':eval=frame",
                    "-ac", "1", "-c:a", "pcm_s16le", src});

            String silent = o("burst_silent.wav");
            runRaw(new String[]{"-v", "error", "-y", "-ss", "0.45", "-t", "0.30", "-i", src,
                    "-ac", "1", "-c:a", "pcm_s16le", silent});
            double quiet = peakDb(silent);
            check(quiet < -80, "测试素材的静音段不静音，峰值 " + quiet + " dB");

            double base = lufs(src);
            for (int mode = 1; mode <= 3; mode++) {
                String out = o("spatial_" + mode + ".wav");
                Spec s = Spec.audio(src, out);
                s.audioCodec = "pcm_s16le";
                s.surround = mode;
                ffmpeg(s, out); nonEmpty(out); decodeClean(out);

                // 档1 定位就是「轻微」，左右只是略有差异；档2/3 才是明显拉开
                double limit = mode == 1 ? 0.90 : 0.50;
                double c = stereoCorr(out);
                check(c < limit, "档" + mode + " 耳机上没变宽，左右相关 "
                        + String.format(java.util.Locale.US, "%.2f", c) + "（应 < " + limit + "）");

                String tailW = o("spatial_tail_" + mode + ".wav");
                // 尾巴只在响声刚停的几十毫秒里（aecho 延迟 19/37/59ms），窗口必须贴着 0.35s
                runRaw(new String[]{"-v", "error", "-y", "-ss", "0.355", "-t", "0.09", "-i", out,
                        "-ac", "1", "-c:a", "pcm_s16le", tailW});
                double tail = peakDb(tailW);
                check(tail > -45, "档" + mode + " 外放听不出空间感，静音段峰值 " + tail + " dB");

                // 真实素材里残响会填进停顿，整段响度必然略升；这里只保证「不会变小声」，
                // 也不许暴涨。开了响度归一的预设会再归一一次，最终电平有兜底。
                double l = lufs(out);
                double d = l - base;
                check(d > -3.0 && d < 6.0,
                        "档" + mode + " 响度偏离 " + String.format(java.util.Locale.US, "%+.1f", d) + " LU（应在 -3 ~ +6）");
            }
        }});

        // 以前 Preset 没有 mode 字段，UI 靠「套一遍再看 spec.mode」猜产出类型，
        // 但 apply() 根本不动 mode —— 结果视频/图片预设全按音频跑，等于从来没生效过。
        t("预设声明了正确的产出类型，且能真的跑出对应容器", new Body() { public void run() throws Exception {
            java.util.Map<String, Spec.Mode> expect = new java.util.HashMap<String, Spec.Mode>();
            expect.put("video-mp4-1080p", Spec.Mode.VIDEO);
            expect.put("video-mp4-720p", Spec.Mode.VIDEO);
            expect.put("video-copy-remux", Spec.Mode.REMUX);
            expect.put("image-jpg", Spec.Mode.IMAGE);
            expect.put("image-png", Spec.Mode.IMAGE);
            for (Presets.Preset p : Presets.all()) {
                Spec.Mode want = expect.containsKey(p.id) ? expect.get(p.id) : Spec.Mode.AUDIO;
                eq(p.mode, want, p.id + " 的产出类型");
            }
            // 视频预设真的产出 mp4
            String vout = o("m_video.mp4");
            Spec vs = Spec.video(m("stereo48_av.mp4"), vout);
            Presets.byId("video-mp4-720p").apply(vs);
            ffmpeg(vs, vout); nonEmpty(vout); decodeClean(vout);
            MediaInfo vi = probe(vout);
            check(vi.hasVideo, "视频预设没产出视频轨");
            check(vi.height <= 720, "720p 预设没缩到 720，实际高 " + vi.height);
            // 图片预设真的产出 jpg
            String iout = o("m_image.jpg");
            Spec is = Spec.image(m("photo_2000x1500.png"), iout);
            Presets.byId("image-jpg").apply(is);
            ffmpeg(is, iout); nonEmpty(iout); decodeClean(iout);
            MediaInfo ii = probe(iout);
            eq(ii.videoCodec, "mjpeg", "图片编码");
            check(Math.max(ii.width, ii.height) <= 1920, "最长边没压到 1920，实际 " + Math.max(ii.width, ii.height));
            // 换容器预设真的不重编码
            String rout = o("m_remux.mkv");
            Spec rs = Spec.remux(m("stereo48_av.mp4"), rout);
            Presets.byId("video-copy-remux").apply(rs);
            ffmpeg(rs, rout); nonEmpty(rout); decodeClean(rout);
            check(probe(rout).hasVideo, "换容器后丢了视频轨");
        }});

        t("AUDIO 元数据 title/artist/album 写入", new Body() { public void run() throws Exception {
            String out = o("a_meta.mp3");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 128;
            s.title = "标题中文"; s.artist = "歌手"; s.album = "专辑";
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            String json = ffprobeJson(out);
            check(json.contains("标题中文"), "缺 title：" + json);
            check(json.contains("歌手"), "缺 artist");
            check(json.contains("专辑"), "缺 album");
        }});

        t("AUDIO stripMetadata → -map_metadata -1（原标签被清掉）", new Body() { public void run() throws Exception {
            String out = o("a_strip.mp3");
            Spec s = Spec.audio(m("audio_only.m4a"), out);
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 128; s.stripMetadata = true;
            String[] a = FfmpegArgs.build(s);
            boolean has = false;
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-map_metadata") && a[i + 1].equals("-1")) has = true;
            check(has, "缺 -map_metadata -1：" + Arrays.toString(a));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
        }});

        t("AUDIO threads=2", new Body() { public void run() throws Exception {
            String out = o("a_threads.mp3");
            Spec s = Spec.audio(SRC, out);
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 128; s.threads = 2;
            String[] a = FfmpegArgs.build(s);
            boolean has = false;
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-threads") && a[i + 1].equals("2")) has = true;
            check(has, "缺 -threads 2");
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
        }});

        t("AUDIO faststart 只对 mp4/m4a 生效", new Body() { public void run() throws Exception {
            Spec mp3 = Spec.audio(SRC, o("x.mp3"));
            mp3.audioCodec = "libmp3lame"; mp3.bitrateKbps = 128; mp3.faststart = true;
            for (String x : FfmpegArgs.build(mp3)) check(!x.contains("faststart"), ".mp3 不该有 faststart");

            Spec m4a = Spec.audio(SRC, o("x.m4a"));
            m4a.audioCodec = "aac"; m4a.bitrateKbps = 128; m4a.faststart = true;
            boolean has = false;
            for (String x : FfmpegArgs.build(m4a)) if (x.equals("+faststart")) has = true;
            check(has, ".m4a 应有 +faststart");

            Spec nofs = Spec.audio(SRC, o("x2.m4a"));
            nofs.audioCodec = "aac"; nofs.bitrateKbps = 128; nofs.faststart = false;
            for (String x : FfmpegArgs.build(nofs)) check(!x.contains("faststart"), "faststart=false 时不该出现");
        }});

        t("build() 开头是 -hide_banner -nostdin -y，且没有 -progress", new Body() { public void run() throws Exception {
            Spec s = Spec.audio(SRC, o("x.mp3"));
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 128;
            String[] a = FfmpegArgs.build(s);
            eq(a[0], "-hide_banner", "a[0]"); eq(a[1], "-nostdin", "a[1]"); eq(a[2], "-y", "a[2]");
            for (String x : a) check(!x.equals("-progress"), "不该有 -progress");
            eq(a[a.length - 1], o("x.mp3"), "最后一个参数应是输出路径");
        }});

        t("AUDIO -vn -map 0:a:0? 都在", new Body() { public void run() throws Exception {
            Spec s = Spec.audio(SRC, o("x.mp3"));
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 128;
            String[] a = FfmpegArgs.build(s);
            boolean vn = false, map = false;
            for (int i = 0; i < a.length - 1; i++) {
                if (a[i].equals("-vn")) vn = true;
                if (a[i].equals("-map") && a[i + 1].equals("0:a:0?")) map = true;
            }
            check(vn, "缺 -vn"); check(map, "缺 -map 0:a:0?");
        }});
    }

    static String trimNum(double v) {
        if (v == Math.floor(v)) return String.valueOf((long) v);
        return String.valueOf(v);
    }

    // ---------------------------------------------------------------
    // 3. 视频 / 图片 / REMUX
    // ---------------------------------------------------------------
    static void videoImageRemux() throws Exception {
        final String SRC = m("stereo48_av.mp4");

        t("VIDEO -map 0 保留全部轨道（2 音轨 + 视频）", new Body() { public void run() throws Exception {
            // 造一个双音轨素材
            String two = o("two_audio.mkv");
            Run r = ffmpegRaw("-hide_banner", "-loglevel", "error", "-y",
                    "-i", SRC, "-i", m("audio_only.m4a"),
                    "-map", "0:v:0", "-map", "0:a:0", "-map", "1:a:0",
                    "-c:v", "copy", "-c:a", "aac", "-shortest", two);
            check(r.rc == 0, "造双音轨素材失败：" + tail(r.err, 200));

            String out = o("v_two_out.mkv");
            Spec s = Spec.video(two, out);
            s.videoCodec = "libx264"; s.crf = 30; s.audioCodec = "aac"; s.bitrateKbps = 96;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(countType(out, "video"), 1, "视频轨数");
            eq(countType(out, "audio"), 2, "音频轨数");
        }});

        t("VIDEO 缩放 scaleHeight=240（-vf scale=-2:240）", new Body() { public void run() throws Exception {
            String out = o("v_scale.mp4");
            Spec s = Spec.video(SRC, out);
            s.videoCodec = "libx264"; s.crf = 30; s.scaleHeight = 240; s.audioCodec = "copy";
            String[] a = FfmpegArgs.build(s);
            boolean has = false;
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-vf") && a[i + 1].equals("scale=-2:240")) has = true;
            check(has, "缺 -vf scale=-2:240：" + Arrays.toString(a));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.height, 240, "高度"); eq(i.width, 426, "宽度（按比例 -2 取整）");
        }});

        t("VIDEO 改帧率 fps=10", new Body() { public void run() throws Exception {
            String out = o("v_fps.mp4");
            Spec s = Spec.video(SRC, out);
            s.videoCodec = "libx264"; s.crf = 30; s.fps = 10; s.audioCodec = "copy";
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            near(probe(out).fps, 10.0, 0.2, "帧率");
        }});

        t("VIDEO x264 crf + preset", new Body() { public void run() throws Exception {
            String out = o("v_x264.mp4");
            Spec s = Spec.video(SRC, out);
            s.videoCodec = "libx264"; s.crf = 28; s.preset = "veryfast"; s.audioCodec = "aac"; s.bitrateKbps = 96;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).videoCodec, "h264", "视频编码");
        }});

        t("VIDEO x265 crf", new Body() { public void run() throws Exception {
            String out = o("v_x265.mp4");
            Spec s = Spec.video(SRC, out);
            s.videoCodec = "libx265"; s.crf = 32; s.preset = "veryfast"; s.audioCodec = "copy";
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).videoCodec, "hevc", "视频编码");
        }});

        t("VIDEO vp9 crf → -b:v 0 + -crf（crf 10 比 crf 60 大）", new Body() { public void run() throws Exception {
            String lo = o("v_vp9_lo.webm"), hi = o("v_vp9_hi.webm");
            Spec a = Spec.video(SRC, lo);
            a.videoCodec = "libvpx-vp9"; a.crf = 10; a.audioCodec = "libopus"; a.bitrateKbps = 64;
            Spec b = Spec.video(SRC, hi);
            b.videoCodec = "libvpx-vp9"; b.crf = 60; b.audioCodec = "libopus"; b.bitrateKbps = 64;
            String[] args = FfmpegArgs.build(a);
            boolean bv0 = false;
            for (int i = 0; i < args.length - 1; i++) if (args[i].equals("-b:v") && args[i + 1].equals("0")) bv0 = true;
            check(bv0, "vp9 + crf 应带 -b:v 0：" + Arrays.toString(args));
            ffmpeg(a, lo); ffmpeg(b, hi);
            decodeClean(lo); decodeClean(hi);
            check(new File(lo).length() > new File(hi).length(),
                    "crf 10 应比 crf 60 大：" + new File(lo).length() + " vs " + new File(hi).length());
        }});

        t("VIDEO mpeg4 → -q:v（crf 映射成 1..31）", new Body() { public void run() throws Exception {
            String out = o("v_mpeg4.mp4");
            Spec s = Spec.video(SRC, out);
            s.videoCodec = "mpeg4"; s.crf = 23; s.audioCodec = "copy";
            String[] a = FfmpegArgs.build(s);
            boolean qv = false;
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-q:v")) qv = true;
            check(qv, "mpeg4 应用 -q:v 而不是 -crf：" + Arrays.toString(a));
            for (String x : a) check(!x.equals("-crf"), "mpeg4 不该出现 -crf");
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).videoCodec, "mpeg4", "视频编码");
        }});

        t("VIDEO videoCodec=copy 时视频不重编码（包 md5 一致）", new Body() { public void run() throws Exception {
            String out = o("v_copyv.mp4");
            Spec s = Spec.video(SRC, out);
            s.videoCodec = "copy"; s.audioCodec = "libmp3lame"; s.bitrateKbps = 128;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(packetMd5(out, "0:v:0"), packetMd5(SRC, "0:v:0"), "视频包 md5");
            eq(probe(out).audioCodec, "mp3", "音频编码");
        }});

        t("VIDEO 奇数宽高源 → 自动偶数化（x264 不再报错）", new Body() { public void run() throws Exception {
            String out = o("v_odd.mp4");
            Spec s = withInfo(Spec.video(m("odd_321x241.mkv"), out));
            s.videoCodec = "libx264"; s.crf = 30; s.audioCodec = null;
            check(s.info.width == 321 && s.info.height == 241, "源应是 321x241");
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.width, 320, "宽"); eq(i.height, 240, "高");
        }});

        t("VIDEO 奇数宽高源 + 旋转 90° → 一条 -vf，输出 240x320", new Body() { public void run() throws Exception {
            String out = o("v_odd_rot.mp4");
            Spec s = withInfo(Spec.video(m("odd_321x241.mkv"), out));
            s.videoCodec = "libx264"; s.crf = 30; s.audioCodec = null; s.rotate = 90;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.width, 240, "宽"); eq(i.height, 320, "高");
        }});

        t("VIDEO 带数据流（tmcd）不因 -dn 失败", new Body() { public void run() throws Exception {
            String out = o("v_tmcd.mp4");
            Spec s = Spec.video(m("with_timecode.mp4"), out);
            s.videoCodec = "libx264"; s.crf = 32; s.audioCodec = "copy";
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
        }});

        t("REMUX 纯 -c copy（包 md5 一致，轨道数不变）", new Body() { public void run() throws Exception {
            String out = o("r_copy.mkv");
            Spec s = Spec.remux(SRC, out);
            String[] a = FfmpegArgs.build(s);
            boolean hasCopy = false;
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-c") && a[i + 1].equals("copy")) hasCopy = true;
            check(hasCopy, "应含 -c copy：" + Arrays.toString(a));
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(packetMd5(out, "0:v:0"), packetMd5(SRC, "0:v:0"), "视频包 md5");
            eq(packetMd5(out, "0:a:0"), packetMd5(SRC, "0:a:0"), "音频包 md5");
        }});

        t("REMUX mkv → mp4（只换容器）", new Body() { public void run() throws Exception {
            String out = o("r_mkv2mp4.mp4");
            Spec s = Spec.remux(m("surround51.mkv"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.videoCodec, "h264", "视频编码"); eq(i.audioCodec, "aac", "音频编码"); eq(i.channels, 6, "声道");
        }});

        t("REMUX 带数据流（tmcd）→ mkv 不失败", new Body() { public void run() throws Exception {
            String out = o("r_tmcd.mkv");
            Spec s = Spec.remux(m("with_timecode.mp4"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
        }});

        t("REMUX 字幕流保留（mkv → mkv）", new Body() { public void run() throws Exception {
            String out = o("r_sub.mkv");
            Spec s = Spec.remux(m("with_subtitle.mkv"), out);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            check(streamTypes(out).contains("subtitle"), "应保留字幕：" + streamTypes(out));
        }});

        t("IMAGE -frames:v 1 + png（无质量参数）", new Body() { public void run() throws Exception {
            String out = o("i_png.png");
            Spec s = Spec.image(m("photo_2000x1500.png"), out);
            s.imageCodec = "png";
            String[] a = FfmpegArgs.build(s);
            boolean frames = false;
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-frames:v") && a[i + 1].equals("1")) frames = true;
            check(frames, "缺 -frames:v 1");
            for (String x : a) check(!x.equals("-q:v"), "png 不该有 -q:v");
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.videoCodec, "png", "编码"); eq(i.width, 2000, "宽"); eq(i.height, 1500, "高");
        }});

        t("IMAGE quality 映射 mjpeg -q:v（quality 95 比 20 大）", new Body() { public void run() throws Exception {
            String hi = o("i_q95.jpg"), lo = o("i_q20.jpg");
            Spec a = Spec.image(m("photo_2000x1500.png"), hi); a.imageCodec = "mjpeg"; a.quality = 95;
            Spec b = Spec.image(m("photo_2000x1500.png"), lo); b.imageCodec = "mjpeg"; b.quality = 20;
            ffmpeg(a, hi); ffmpeg(b, lo);
            decodeClean(hi); decodeClean(lo);
            check(new File(hi).length() > new File(lo).length(),
                    "quality 95 应比 20 大：" + new File(hi).length() + " vs " + new File(lo).length());
        }});

        t("IMAGE png 无损：产出可解码且体积大于同图 jpg", new Body() { public void run() throws Exception {
            String png = o("i_lossless.png"), jpg = o("i_lossy.jpg");
            Spec a = Spec.image(m("photo_2000x1500.png"), png); a.imageCodec = "png";
            Spec b = Spec.image(m("photo_2000x1500.png"), jpg); b.imageCodec = "mjpeg"; b.quality = 85;
            ffmpeg(a, png); ffmpeg(b, jpg);
            decodeClean(png); decodeClean(jpg);
            check(new File(png).length() > new File(jpg).length(),
                    "无损 PNG 应比有损 JPG 大：" + new File(png).length() + " vs " + new File(jpg).length());
        }});

        t("IMAGE gif", new Body() { public void run() throws Exception {
            String out = o("i_gif.gif");
            Spec s = Spec.image(m("photo_2000x1500.png"), out);
            s.imageCodec = "gif";
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            eq(probe(out).videoCodec, "gif", "编码");
        }});

        t("IMAGE maxSide 保持长宽比（2000x1500 → 800x600）", new Body() { public void run() throws Exception {
            String out = o("i_max800.png");
            Spec s = Spec.image(m("photo_2000x1500.png"), out);
            s.imageCodec = "png"; s.maxSide = 800;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.width, 800, "宽"); eq(i.height, 600, "高");
        }});

        t("IMAGE maxSide 不放大（小图保持原样）", new Body() { public void run() throws Exception {
            String out = o("i_noup.png");
            Spec s = Spec.image(m("photo_2000x1500.png"), out);
            s.imageCodec = "png"; s.maxSide = 5000;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.width, 2000, "宽"); eq(i.height, 1500, "高");
        }});

        t("IMAGE 从视频截一帧", new Body() { public void run() throws Exception {
            String out = o("i_from_video.jpg");
            Spec s = Spec.image(SRC, out);
            s.imageCodec = "mjpeg"; s.quality = 90;
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.videoCodec, "mjpeg", "编码"); eq(i.width, 640, "宽");
        }});
    }

    // ---------------------------------------------------------------
    // 4. 错误路径
    // ---------------------------------------------------------------
    interface Cfg { void set(Spec s); }

    /** Spec 只有工厂方法，这里按模式造一份再让调用方填字段。 */
    static Spec mk(Spec.Mode mode, String in, String out) {
        switch (mode) {
            case AUDIO: return Spec.audio(in, out);
            case VIDEO: return Spec.video(in, out);
            case IMAGE: return Spec.image(in, out);
            default: return Spec.remux(in, out);
        }
    }

    static Spec cfg(Spec.Mode mode, String in, String out, Cfg c) {
        Spec s = mk(mode, in, out);
        c.set(s);
        return s;
    }

    static void expectIAE(String id, final Spec s, final String expectSubstring) {
        t(id, new Body() { public void run() {
            try {
                FfmpegArgs.build(s);
            } catch (IllegalArgumentException e) {
                check(e.getMessage() != null && e.getMessage().length() > 0, "报错消息为空");
                if (expectSubstring != null) {
                    check(e.getMessage().contains(expectSubstring),
                            "消息应含「" + expectSubstring + "」，实际：" + e.getMessage());
                }
                return;
            }
            throw new AssertionError("应当抛 IllegalArgumentException，但没有");
        }});
    }

    static void errorPaths() throws Exception {
        final String SRC = m("stereo48_av.mp4");

        // ---- 没有音轨的视频转 mp3：ffmpeg 必须失败且不留空文件 ----
        t("错误：没有音轨的视频转 mp3（ffmpeg 报错、不产出文件）", new Body() { public void run() throws Exception {
            String out = o("e_noaudio.mp3");
            new File(out).delete();
            Spec s = Spec.audio(m("noaudio.mp4"), out);
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 192;
            // 引擎本身不报错（它不知道文件里有没有音轨），ffmpeg 必须失败
            List<String> cmd = new ArrayList<String>();
            cmd.add(FFMPEG);
            cmd.addAll(Arrays.asList(FfmpegArgs.build(s)));
            Run r = exec(cmd);
            check(r.rc != 0, "ffmpeg 应当失败，实际 rc=" + r.rc);
            check(!new File(out).exists() || new File(out).length() == 0,
                    "不该产出文件：" + out);
            check(r.err.contains("does not contain any stream"), "stderr 应说明没有流：" + tail(r.err, 300));
        }});

        t("错误：知道文件没有音轨时，引擎提前报中文错误", new Body() { public void run() throws Exception {
            Spec s = Spec.audio(m("noaudio.mp4"), o("e_noaudio2.mp3"));
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 192;
            s.info = probe(m("noaudio.mp4"));
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应该报错");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("没有音轨"), "错误应说明没有音轨：" + e.getMessage());
            }
        }});

        expectIAE("错误：opus + 44100 采样率", cfg(Spec.Mode.AUDIO, SRC, o("e.opus"), s -> { s.audioCodec = "libopus"; s.bitrateKbps = 96; s.sampleRate = 44100; }), "opus");
        expectIAE("错误：flac + 码率", cfg(Spec.Mode.AUDIO, SRC, o("e.flac"), s -> { s.audioCodec = "flac"; s.bitrateKbps = 192; }), "flac");
        expectIAE("错误：pcm_s16le + 码率", cfg(Spec.Mode.AUDIO, SRC, o("e.wav"), s -> { s.audioCodec = "pcm_s16le"; s.bitrateKbps = 192; }), "无损");
        expectIAE("错误：tempo 越界 3.0", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.tempo = 3.0; }), "变速");
        expectIAE("错误：tempo 越界 0.2", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.tempo = 0.2; }), "变速");
        expectIAE("错误：IMAGE 模式配音频参数", cfg(Spec.Mode.IMAGE, SRC, o("e.jpg"), s -> { s.imageCodec = "mjpeg"; s.audioCodec = "libmp3lame"; }), "IMAGE");
        expectIAE("错误：AUDIO 模式配 videoCodec", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.videoCodec = "libx264"; }), "AUDIO");
        expectIAE("错误：REMUX 模式配 videoCodec", cfg(Spec.Mode.REMUX, SRC, o("e.mkv"), s -> { s.videoCodec = "libx264"; }), "REMUX");
        expectIAE("错误：REMUX 模式配音频参数", cfg(Spec.Mode.REMUX, SRC, o("e.mkv"), s -> { s.audioCodec = "aac"; }), "REMUX");
        expectIAE("错误：AUDIO 没指定 audioCodec", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { ; }), "audioCodec");
        expectIAE("错误：不支持的音频编码器", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libfdk_aac"; }), "不支持");
        expectIAE("错误：vbrQuality 用在非 mp3 上", cfg(Spec.Mode.AUDIO, SRC, o("e.m4a"), s -> { s.audioCodec = "aac"; s.vbrQuality = 3; }), "vbrQuality");
        expectIAE("错误：vbrQuality 与 bitrateKbps 同时设置", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.vbrQuality = 2; s.bitrateKbps = 128; }), "不能同时");
        expectIAE("错误：vbrQuality 越界 12", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.vbrQuality = 12; }), "0..9");
        expectIAE("错误：mp3 + 96000 采样率", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.sampleRate = 96000; }), "mp3");
        expectIAE("错误：aac + 192000 采样率", cfg(Spec.Mode.AUDIO, SRC, o("e.m4a"), s -> { s.audioCodec = "aac"; s.sampleRate = 192000; }), "aac");
        expectIAE("错误：opus 码率超过 512k", cfg(Spec.Mode.AUDIO, SRC, o("e.opus"), s -> { s.audioCodec = "libopus"; s.bitrateKbps = 600; }), "512");
        expectIAE("错误：mp3 表外码率 100k", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.bitrateKbps = 100; s.sampleRate = 44100; }), "码率");
        expectIAE("错误：声道数 3", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.channels = 3; }), "声道");
        expectIAE("错误：低音 +20dB", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.bassDb = 20; }), "低音");
        expectIAE("错误：高音 -20dB", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.trebleDb = -20; }), "高音");
        expectIAE("错误：环绕模式 7", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.surround = 7; }), "环绕");
        expectIAE("错误：降噪强度 150", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.denoise = true; s.denoiseStrength = 150; }), "降噪");
        expectIAE("错误：目标响度 +5", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.loudnorm = true; s.targetLufs = 5; }), "响度");
        expectIAE("错误：真峰值 +2", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.loudnorm = true; s.truePeak = 2; }), "真峰值");
        expectIAE("错误：裁剪终点早于起点", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.trimStart = 5; s.trimEnd = 2; }), "裁剪");
        expectIAE("错误：copy + 滤镜", cfg(Spec.Mode.AUDIO, SRC, o("e.m4a"), s -> { s.audioCodec = "copy"; s.gainDb = 3; }), "copy");
        expectIAE("错误：copy + 采样率", cfg(Spec.Mode.AUDIO, SRC, o("e.m4a"), s -> { s.audioCodec = "copy"; s.sampleRate = 48000; }), "copy");
        expectIAE("错误：opus 写进 .m4a", cfg(Spec.Mode.AUDIO, SRC, o("e.m4a"), s -> { s.audioCodec = "libopus"; s.bitrateKbps = 96; }), "m4a");
        expectIAE("错误：flac 写进 .m4a", cfg(Spec.Mode.AUDIO, SRC, o("e.m4a"), s -> { s.audioCodec = "flac"; }), "m4a");
        expectIAE("错误：mp3 写进 .m4a", cfg(Spec.Mode.AUDIO, SRC, o("e.m4a"), s -> { s.audioCodec = "libmp3lame"; s.bitrateKbps = 128; }), "m4a");
        expectIAE("错误：输出没有扩展名", cfg(Spec.Mode.AUDIO, SRC, OUT + "/noext", s -> { s.audioCodec = "libmp3lame"; }), "扩展名");
        expectIAE("错误：输入输出同一路径", cfg(Spec.Mode.AUDIO, SRC, SRC, s -> { s.audioCodec = "libmp3lame"; }), "相同");
        expectIAE("错误：输入为空", cfg(Spec.Mode.AUDIO, null, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; }), "输入");
        expectIAE("错误：threads 为负", cfg(Spec.Mode.AUDIO, SRC, o("e.mp3"), s -> { s.audioCodec = "libmp3lame"; s.threads = -1; }), "threads");

        // ---- 视频 ----
        expectIAE("错误：VIDEO 没指定 videoCodec", cfg(Spec.Mode.VIDEO, SRC, o("e.mp4"), s -> { ; }), "videoCodec");
        expectIAE("错误：不支持的视频编码器", cfg(Spec.Mode.VIDEO, SRC, o("e.mp4"), s -> { s.videoCodec = "libsvtav1"; }), "不支持");
        expectIAE("错误：VIDEO copy + crf", cfg(Spec.Mode.VIDEO, SRC, o("e.mp4"), s -> { s.videoCodec = "copy"; s.crf = 23; }), "copy");
        expectIAE("错误：VIDEO copy + scaleHeight", cfg(Spec.Mode.VIDEO, SRC, o("e.mp4"), s -> { s.videoCodec = "copy"; s.scaleHeight = 720; }), "copy");
        expectIAE("错误：VIDEO copy + fps", cfg(Spec.Mode.VIDEO, SRC, o("e.mp4"), s -> { s.videoCodec = "copy"; s.fps = 30; }), "copy");
        expectIAE("错误：scaleHeight 为奇数", cfg(Spec.Mode.VIDEO, SRC, o("e.mp4"), s -> { s.videoCodec = "libx264"; s.scaleHeight = 241; }), "偶数");
        expectIAE("错误：mpeg4 + preset", cfg(Spec.Mode.VIDEO, SRC, o("e.mp4"), s -> { s.videoCodec = "mpeg4"; s.preset = "medium"; }), "preset");
        expectIAE("错误：vp9 + x264 风格 preset", cfg(Spec.Mode.VIDEO, SRC, o("e.webm"), s -> { s.videoCodec = "libvpx-vp9"; s.preset = "medium"; }), "preset");
        expectIAE("错误：x264 写进 .webm", cfg(Spec.Mode.VIDEO, SRC, o("e.webm"), s -> { s.videoCodec = "libx264"; s.crf = 30; }), "webm");
        expectIAE("错误：webm 配 aac 音轨", cfg(Spec.Mode.VIDEO, SRC, o("e.webm"), s -> { s.videoCodec = "libvpx-vp9"; s.audioCodec = "aac"; }), "opus");
        expectIAE("错误：VIDEO 配变速", cfg(Spec.Mode.VIDEO, SRC, o("e.mp4"), s -> { s.videoCodec = "libx264"; s.audioCodec = "aac"; s.tempo = 1.5; }), "变速");

        // webm 连 copy 也挑：源是 aac/h264 时同样在封装阶段失败（实测 rc=234）。
        // 只有带 MediaInfo 才判断得出，所以引擎在 info 有值时才拦。
        t("错误：webm + 复制 aac 音轨（带 MediaInfo 时拦下）", new Body() { public void run() throws Exception {
            Spec s = Spec.video(m("stereo48_av.mp4"), o("e.webm"));
            s.videoCodec = "libvpx-vp9"; s.crf = 40;
            s.audioCodec = "copy";
            s.info = probe(m("stereo48_av.mp4"));
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应当拦下 webm 复制 aac 音轨");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("opus"), "消息应提示改成 opus：" + e.getMessage());
            }
        }});

        t("错误：webm + 复制 h264 视频轨（带 MediaInfo 时拦下）", new Body() { public void run() throws Exception {
            Spec s = Spec.video(m("stereo48_av.mp4"), o("e.webm"));
            s.videoCodec = "copy";
            s.audioCodec = "libopus"; s.bitrateKbps = 96;
            s.info = probe(m("stereo48_av.mp4"));
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应当拦下 webm 复制 h264 视频轨");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("vp9"), "消息应提示改成 vp9：" + e.getMessage());
            }
        }});

        t("webm + 复制 opus/vp9 源（本来就合法，放行且真能跑通）", new Body() { public void run() throws Exception {
            String src = o("webm_src.webm");
            Run r = ffmpegRaw("-hide_banner", "-loglevel", "error", "-y", "-i", m("stereo48_av.mp4"),
                    "-map", "0", "-dn", "-c:v", "libvpx-vp9", "-b:v", "0", "-crf", "40",
                    "-c:a", "libopus", "-b:a", "96k", src);
            check(r.rc == 0, "造 webm 源失败：" + tail(r.err, 200));
            String out = o("webm_copy.webm");
            Spec s = Spec.video(src, out);
            s.videoCodec = "copy"; s.audioCodec = "copy";
            s.info = probe(src);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            String types = streamTypes(out);
            check(types.contains("vp9"), "应保留 vp9：" + types);
            check(types.contains("opus"), "应保留 opus：" + types);
        }});

        // ---- 图片 ----
        expectIAE("错误：IMAGE 没指定 imageCodec", cfg(Spec.Mode.IMAGE, SRC, o("e.png"), s -> { ; }), "imageCodec");
        expectIAE("错误：不支持的图片编码器", cfg(Spec.Mode.IMAGE, SRC, o("e.png"), s -> { s.imageCodec = "libjxl"; }), "不支持");
        expectIAE("错误：图片质量 0", cfg(Spec.Mode.IMAGE, SRC, o("e.jpg"), s -> { s.imageCodec = "mjpeg"; s.quality = 0; }), "质量");
        expectIAE("错误：图片质量 101", cfg(Spec.Mode.IMAGE, SRC, o("e.jpg"), s -> { s.imageCodec = "mjpeg"; s.quality = 101; }), "质量");
        expectIAE("错误：mjpeg 写进 .mp3", cfg(Spec.Mode.IMAGE, SRC, o("e.mp3"), s -> { s.imageCodec = "mjpeg"; }), "mp3");

        // ---- 输入文件不存在：引擎不拦，ffmpeg 必须干净地失败 ----
        t("错误：输入文件不存在（ffmpeg 报错、不产出文件）", new Body() { public void run() throws Exception {
            String out = o("e_missing.mp3");
            new File(out).delete();
            Spec s = Spec.audio(MEDIA + "/does_not_exist.mp4", out);
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 128;
            List<String> cmd = new ArrayList<String>();
            cmd.add(FFMPEG);
            cmd.addAll(Arrays.asList(FfmpegArgs.build(s)));
            Run r = exec(cmd);
            check(r.rc != 0, "ffmpeg 应当失败，实际 rc=" + r.rc);
            check(!new File(out).exists(), "不该产出文件：" + out);
            check(r.err.contains("No such file or directory"), "stderr 应说明文件不存在：" + tail(r.err, 300));
        }});

        t("错误：null Spec", new Body() { public void run() {
            try { FfmpegArgs.build(null); }
            catch (IllegalArgumentException e) { return; }
            throw new AssertionError("应当抛 IllegalArgumentException");
        }});
    }

    // ---------------------------------------------------------------
    // 5. 纯参数与 API
    // ---------------------------------------------------------------

    // ---------------------------------------------------------------
    // 空间声场 / HRTF
    // ---------------------------------------------------------------
    static String hrtfDir() { return MEDIA + "/../../app/src/main/assets/hrtf"; }

    /** 左右声道的 RMS（线性）。 */
    static double[] channelRms(String path) throws Exception {
        ProcessBuilder pb = new ProcessBuilder("ffmpeg", "-v", "error", "-i", path,
                "-f", "s16le", "-ac", "2", "-ar", "48000", "-");
        pb.redirectErrorStream(true);
        Process p = pb.start();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = p.getInputStream().read(buf)) > 0) bo.write(buf, 0, n);
        p.waitFor();
        byte[] raw = bo.toByteArray();
        int frames = raw.length / 4;
        double sl = 0, sr = 0;
        for (int i = 0; i < frames; i++) {
            int l = (raw[i * 4] & 0xff) | (raw[i * 4 + 1] << 8);
            int r = (raw[i * 4 + 2] & 0xff) | (raw[i * 4 + 3] << 8);
            sl += (double) l * l;
            sr += (double) r * r;
        }
        if (frames == 0) return new double[]{0, 0};
        return new double[]{Math.sqrt(sl / frames), Math.sqrt(sr / frames)};
    }

    static Spec spatialSpec(String in, String out) {
        Spec s = Spec.audio(in, out);
        s.audioCodec = "pcm_s16le";
        s.hrtfDir = hrtfDir();
        return s;
    }

    static String spatialFilter(Spec s) throws Exception {
        String[] a = FfmpegArgs.build(s);
        for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-filter_complex")) return a[i + 1];
        throw new AssertionError("没有 -filter_complex");
    }

    static void spatialFeatures() throws Exception {
        t("HRTF 银行：168 个方向，方位角/仰角换算正确", new Body() { public void run() throws Exception {
            List<HrtfBank.Entry> bank = HrtfBank.load(hrtfDir());
            check(bank.size() == 168, "应读到 168 个 HRIR，实际 " + bank.size());
            HrtfBank.Entry right = HrtfBank.nearest(bank, 90, 0);
            check(right != null && Math.abs(right.sadieAz - 270.0) < 1.0,
                    "UI 方位 90°（右）应映射到 SADIE 270°，实际 " + (right == null ? -1 : right.sadieAz));
            HrtfBank.Entry left = HrtfBank.nearest(bank, 270, 0);
            check(left != null && Math.abs(left.sadieAz - 90.0) < 1.0,
                    "UI 方位 270°（左）应映射到 SADIE 90°，实际 " + (left == null ? -1 : left.sadieAz));
            HrtfBank.Entry up = HrtfBank.nearest(bank, 0, 60);
            check(up != null && Math.abs(up.elevation - 60.0) < 1.0,
                    "仰角 60 应选 elev=60，实际 " + (up == null ? -1 : up.elevation));
            HrtfBank.Entry front = HrtfBank.nearest(bank, 0, 0);
            check(front != null && Math.abs(front.sadieAz) < 1.0 || Math.abs(front.sadieAz - 360.0) < 1.0,
                    "正前应选 0°，实际 " + (front == null ? -1 : front.sadieAz));
            HrtfBank.Entry back = HrtfBank.nearest(bank, 180, 0);
            check(front != null && back != null && front.unitGain > 0.5
                            && back.unitGain > front.unitGain + 0.5,
                    "HRIR 应做能量归一（正前 " + (front == null ? -1 : front.unitGain)
                            + "，正后 " + (back == null ? -1 : back.unitGain) + "）");
        }});

        t("空间声场：右耳声源（方位 90°）→ 右声道明显更响", new Body() { public void run() throws Exception {
            String out = o("sp_right.wav");
            Spec s = spatialSpec(m("mono441_av.mp4"), out);
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = true;
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 90, 0, 0));
            s.spatial = sp;
            ffmpeg(s, out);
            decodeClean(out);
            double[] rms = channelRms(out);
            check(rms[1] > rms[0] * 1.4, "右侧声源应右声道更响：L=" + rms[0] + " R=" + rms[1]);
        }});

        t("空间声场：左耳声源（方位 270°）→ 左声道明显更响", new Body() { public void run() throws Exception {
            String out = o("sp_left.wav");
            Spec s = spatialSpec(m("mono441_av.mp4"), out);
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = true;
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 270, 0, 0));
            s.spatial = sp;
            ffmpeg(s, out);
            decodeClean(out);
            double[] rms = channelRms(out);
            check(rms[0] > rms[1] * 1.4, "左侧声源应左声道更响：L=" + rms[0] + " R=" + rms[1]);
        }});

        t("空间声场：4 条声轨 + 延迟 + 旋转 → 立体声、不爆音、可解码", new Body() { public void run() throws Exception {
            String out = o("sp_4tap.wav");
            Spec s = spatialSpec(m("mono441_av.mp4"), out);
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = true;
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0));
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.LEFT, 60, 90, 0, -3));
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.RIGHT, 120, 270, 0, -3));
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 180, 180, 30, -6));
            sp.rotationDegPerSec = 90;
            s.spatial = sp;
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo info = probe(out);
            check(info.channels == 2, "输出应为双声道，实际 " + info.channels);
            double peak = peakDb(out);
            check(peak <= -0.4, "限幅输出应不高于 0.95（-0.4 dB），峰值 " + peak + " dB");
            check(stereoCorr(out) < 0.9, "空间声场应产生左右差异，相关系数 " + stereoCorr(out));
        }});

        t("空间声场：余量按同声道组数量分档（左右各 1 不衰减，BOTH 2 条 0.71，4 条 0.5）", new Body() { public void run() throws Exception {
            Spec s2 = spatialSpec(m("mono441_av.mp4"), o("sp_hr2.wav"));
            SpatialSpec sp2 = new SpatialSpec();
            sp2.binaural = false;
            sp2.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0));
            sp2.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 90, 0, 0));
            s2.spatial = sp2;
            String fc2 = spatialFilter(s2);
            check(fc2.contains("[sp_mix]volume=0.71[sp_hr]"), "同声道 2 条应统一乘 0.71 余量：" + fc2);
            Spec sLR = spatialSpec(m("stereo48_av.mp4"), o("sp_hr_lr.wav"));
            SpatialSpec spLR = new SpatialSpec();
            spLR.binaural = false;
            spLR.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.LEFT, 0, 270, 0, 0));
            spLR.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.RIGHT, 0, 90, 0, 0));
            sLR.spatial = spLR;
            String fcLR = spatialFilter(sLR);
            check(!fcLR.contains("sp_hr"), "左右声道各 1 条不应互相衰减：" + fcLR);
            Spec s4 = spatialSpec(m("mono441_av.mp4"), o("sp_hr4.wav"));
            SpatialSpec sp4 = new SpatialSpec();
            sp4.binaural = false;
            for (int i = 0; i < 4; i++) sp4.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, i * 90, 0, 0));
            s4.spatial = sp4;
            String fc4 = spatialFilter(s4);
            check(fc4.contains("[sp_mix]volume=0.5[sp_hr]"), "同声道 4 条应统一乘 0.5 余量：" + fc4);
        }});

        t("空间声场：关掉一条轨后它真的不参与混音", new Body() { public void run() throws Exception {
            String out = o("sp_disabled.wav");
            Spec s = spatialSpec(m("mono441_av.mp4"), out);
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = true;
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0));
            SpatialSpec.Tap off = new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 90, 0, 0);
            off.enabled = false;
            sp.taps.add(off);
            s.spatial = sp;
            String[] args = FfmpegArgs.build(s);
            int irCount = 0;
            for (String x : args) if (x.endsWith(".wav") && x.contains("hrtf")) irCount++;
            check(irCount == 1, "只有 1 条启用的声轨 → 应只挂 1 个 HRIR，实际 " + irCount);
            ffmpeg(s, out);
            decodeClean(out);
        }});

        t("空间声场：输入不是 48k 也不会因采样率错位而静音", new Body() { public void run() throws Exception {
            String out = o("sp_441.wav");
            Spec s = spatialSpec(m("stereo48_av.mp4"), out);
            s.info = probe(m("stereo48_av.mp4"));
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = true;
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0));
            s.spatial = sp;
            ffmpeg(s, out);
            decodeClean(out);
            check(peakDb(out) > -30.0, "输出不应静音，峰值 " + peakDb(out) + " dB");
        }});

        t("空间声场：非双耳模式（等功率声像）也能跑", new Body() { public void run() throws Exception {
            String out = o("sp_pan.wav");
            Spec s = spatialSpec(m("mono441_av.mp4"), out);
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = false;
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 90, 0, 0));
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 270, 0, 0));
            s.spatial = sp;
            ffmpeg(s, out);
            decodeClean(out);
        }});

        t("空间声场：binaural 缺 hrtfDir → 报错", new Body() { public void run() throws Exception {
            Spec s = Spec.audio(m("mono441_av.mp4"), o("sp_nohrtf.wav"));
            s.audioCodec = "pcm_s16le";
            s.spatial = new SpatialSpec();
            s.spatial.taps.add(new SpatialSpec.Tap());
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应该报错");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("hrtfDir"), "错误消息应提到 hrtfDir：" + e.getMessage());
            }
        }});

        t("空间声场：audioCodec=copy → 报错", new Body() { public void run() throws Exception {
            Spec s = spatialSpec(m("mono441_av.mp4"), o("sp_copy.wav"));
            s.audioCodec = "copy";
            s.spatial = new SpatialSpec();
            s.spatial.taps.add(new SpatialSpec.Tap());
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应该报错");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("copy"), "错误消息应提到 copy：" + e.getMessage());
            }
        }});

        t("空间声场：channels=1 → 报错（双耳不能混成单声道）", new Body() { public void run() throws Exception {
            Spec s = spatialSpec(m("mono441_av.mp4"), o("sp_mono.wav"));
            s.channels = 1;
            s.spatial = new SpatialSpec();
            s.spatial.taps.add(new SpatialSpec.Tap());
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应该报错");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("立体声"), "错误消息应提到立体声：" + e.getMessage());
            }
        }});

        t("空间声场：4 条同源轨 + 响度归一 → 混音后约 -16 LUFS", new Body() { public void run() throws Exception {
            String out = o("sp_loud4.wav");
            Spec s = spatialSpec(m("stereo48_av.mp4"), out);
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = true;
            for (int i = 0; i < 4; i++) {
                sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, i * 90, 0, 0));
            }
            s.spatial = sp;
            s.loudnorm = true; s.targetLufs = -16; s.truePeak = -1.5;
            ffmpeg(s, out);
            decodeClean(out);
            near(lufs(out), -16.0, 2.0, "响度");
        }});

        t("空间声场：片段音量/淡入淡出进入滤镜", new Body() { public void run() throws Exception {
            String out = o("sp_clipfx.wav");
            Spec s = spatialSpec(m("stereo48_av.mp4"), out);
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = false;
            SpatialSpec.Tap tap = new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0);
            tap.clips = new ArrayList<Clip>();
            tap.clips.add(new Clip(0, 2, 0, -6.0, 0.5, 0.5));
            sp.taps.add(tap);
            s.spatial = sp;
            String[] a = FfmpegArgs.build(s);
            String fc = "";
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-filter_complex")) fc = a[i + 1];
            check(fc.contains("volume=-6"), "缺片段音量：" + fc);
            check(fc.contains("afade=t=in"), "缺片段淡入：" + fc);
            check(fc.contains("afade=t=out"), "缺片段淡出：" + fc);
            ffmpeg(s, out);
            decodeClean(out);
        }});

        t("空间声场：一轨超过 64 片段 → 中文报错", new Body() { public void run() throws Exception {
            Spec s = spatialSpec(m("stereo48_av.mp4"), o("sp_65.wav"));
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = false;
            SpatialSpec.Tap tap = new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0);
            tap.clips = new ArrayList<Clip>();
            for (int i = 0; i < 65; i++) tap.clips.add(new Clip(0, 1, i * 2.0));
            sp.taps.add(tap);
            s.spatial = sp;
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应该报错");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("64"), "错误消息应提到 64：" + e.getMessage());
            }
        }});

        t("空间声场：stereoMix 直通保留立体声，与原音频逐样本一致", new Body() { public void run() throws Exception {
            String out = o("sp_stereomix.wav");
            Spec s = spatialSpec(m("stereo48_av.mp4"), out);
            s.info = probe(m("stereo48_av.mp4"));
            SpatialSpec sp = new SpatialSpec();
            sp.stereoMix = true;
            sp.binaural = false;
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0));
            s.spatial = sp;
            ffmpeg(s, out);
            decodeClean(out);
            eq(probe(out).channels, 2, "声道");
            eq(pcm16Md5(out), pcm16Md5(m("stereo48_av.mp4")), "直通解码 md5");
        }});

        t("空间声场：每源运动（左右摆）进滤镜并真的改变输出", new Body() { public void run() throws Exception {
            String out = o("sp_motion.wav");
            Spec s = spatialSpec(m("stereo48_av.mp4"), out);
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = false;
            SpatialSpec.Tap tap = new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0);
            tap.motion = SpatialSpec.Motion.SWING_LR;
            tap.motionRange = 90;
            tap.motionPeriod = 4;
            sp.taps.add(tap);
            s.spatial = sp;
            String fc = spatialFilter(s);
            check(fc.contains("aeval="), "运动应进入每个声源的 aeval：" + fc);
            ffmpeg(s, out);
            decodeClean(out);
            String base = o("sp_static.wav");
            Spec s0 = spatialSpec(m("stereo48_av.mp4"), base);
            SpatialSpec sp0 = new SpatialSpec();
            sp0.binaural = false;
            sp0.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0));
            s0.spatial = sp0;
            ffmpeg(s0, base);
            decodeClean(base);
            check(!pcmMd5(out).equals(pcmMd5(base)), "运动输出不应与静止完全相同");
        }});
    }

    static void segmentFeatures() throws Exception {
        t("片段拼接：保留 0-1s + 2-3s → 输出约 2 秒", new Body() { public void run() throws Exception {
            String out = o("seg.wav");
            Spec s = Spec.audio(m("stereo48_av.mp4"), out);
            s.audioCodec = "pcm_s16le";
            s.segments = Arrays.asList(new Segment(0, 1), new Segment(2, 3));
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo info = probe(out);
            check(Math.abs(info.duration - 2.0) < 0.12, "时长应约 2 秒，实际 " + info.duration);
        }});

        t("片段拼接：可以重复同一段（复制粘贴）", new Body() { public void run() throws Exception {
            String out = o("seg_dup.wav");
            Spec s = Spec.audio(m("mono441_av.mp4"), out);
            s.audioCodec = "pcm_s16le";
            s.segments = Arrays.asList(new Segment(1, 2), new Segment(1, 2));
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo info = probe(out);
            check(Math.abs(info.duration - 2.0) < 0.12, "2 段各 1 秒应约 2 秒，实际 " + info.duration);
        }});

        t("片段拼接 + 空间声场 同时用", new Body() { public void run() throws Exception {
            String out = o("seg_sp.wav");
            Spec s = spatialSpec(m("mono441_av.mp4"), out);
            s.segments = Arrays.asList(new Segment(0.2, 1.2), new Segment(2.0, 3.0));
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = true;
            sp.taps.add(new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 90, 0, 0));
            s.spatial = sp;
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo info = probe(out);
            check(Math.abs(info.duration - 2.0) < 0.15, "应约 2 秒，实际 " + info.duration);
            check(peakDb(out) <= 0.0, "不应削波");
        }});

        t("片段拼接：copy 模式被拒", new Body() { public void run() throws Exception {
            Spec s = Spec.audio(m("stereo48_av.mp4"), o("seg_copy.wav"));
            s.audioCodec = "copy";
            s.segments = Arrays.asList(new Segment(0, 1));
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应该报错");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("copy"), "错误消息应提到 copy：" + e.getMessage());
            }
        }});

        t("片段拼接：不合法时间被拒", new Body() { public void run() throws Exception {
            Spec s = Spec.audio(m("stereo48_av.mp4"), o("seg_bad.wav"));
            s.audioCodec = "pcm_s16le";
            s.segments = Arrays.asList(new Segment(2, 1));
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应该报错");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("片段"), "错误消息应提到片段：" + e.getMessage());
            }
        }});
    }

    static void videoTrimFeatures() throws Exception {
        t("视频无损裁剪：copy + copy，除时长和体积外参数不变", new Body() { public void run() throws Exception {
            String out = o("v_trim_copy.mp4");
            MediaInfo before = probe(m("stereo48_av.mp4"));
            Spec s = Spec.video(m("stereo48_av.mp4"), out);
            s.videoCodec = "copy";
            s.trimStart = 1.0; s.trimEnd = 3.0;
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo after = probe(out);
            check(Math.abs(after.duration - 2.0) < 0.2, "裁剪后应约 2 秒，实际 " + after.duration);
            check(after.width == before.width && after.height == before.height,
                    "分辨率应保持不变：" + before.width + "x" + before.height + " → " + after.width + "x" + after.height);
            check(before.videoCodec != null && before.videoCodec.equals(after.videoCodec),
                    "视频编码应保持不变：" + before.videoCodec + " → " + after.videoCodec);
            check(before.audioCodec != null && before.audioCodec.equals(after.audioCodec),
                    "音频编码应保持不变：" + before.audioCodec + " → " + after.audioCodec);
            check(before.sampleRate == after.sampleRate && before.channels == after.channels,
                    "音频采样率/声道应不变：" + before.sampleRate + "/" + before.channels + " → " + after.sampleRate + "/" + after.channels);
            check(Math.abs(before.fps - after.fps) < 0.01, "帧率应不变：" + before.fps + " → " + after.fps);
            java.io.File f0 = new java.io.File(m("stereo48_av.mp4"));
            java.io.File f1 = new java.io.File(out);
            check(f1.length() < f0.length(), "裁剪后文件应变小：" + f0.length() + " → " + f1.length());
        }});

        t("视频精确裁剪：重编码模式，时长精确到约 2.0s", new Body() { public void run() throws Exception {
            String out = o("v_trim_exact.mp4");
            Spec s = Spec.video(m("stereo48_av.mp4"), out);
            s.videoCodec = "libx264"; s.crf = 23; s.audioCodec = "aac"; s.bitrateKbps = 128;
            s.trimStart = 1.0; s.trimEnd = 3.0;
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo after = probe(out);
            check(Math.abs(after.duration - 2.0) < 0.15, "精确裁剪应约 2.0 秒，实际 " + after.duration);
        }});

        t("视频静音：-an，输出没有音轨但视频还在", new Body() { public void run() throws Exception {
            String out = o("v_mute.mp4");
            Spec s = Spec.video(m("stereo48_av.mp4"), out);
            s.videoCodec = "copy";
            s.mute = true;
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo after = probe(out);
            check(!after.hasAudio, "应该没有音轨");
            check(after.hasVideo, "视频应还在");
        }});

        t("视频旋转 90°：输出宽高互换", new Body() { public void run() throws Exception {
            String out = o("v_rot90.mp4");
            MediaInfo before = probe(m("stereo48_av.mp4"));
            Spec s = Spec.video(m("stereo48_av.mp4"), out);
            s.videoCodec = "libx264"; s.crf = 23; s.audioCodec = "aac"; s.bitrateKbps = 128;
            s.rotate = 90;
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo after = probe(out);
            check(after.width == before.height && after.height == before.width,
                    "旋转 90° 后宽高应互换：" + before.width + "x" + before.height + " → " + after.width + "x" + after.height);
        }});

        t("视频裁剪：终点早于起点被拒", new Body() { public void run() throws Exception {
            Spec s = Spec.video(m("stereo48_av.mp4"), o("v_badtrim.mp4"));
            s.videoCodec = "copy";
            s.trimStart = 3.0; s.trimEnd = 1.0;
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应该报错");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("终点"), "错误消息应提到终点：" + e.getMessage());
            }
        }});
    }

    /** 音质相关的真实 ffmpeg 测试：最高音质复制、无损转码、无默认处理、元数据/封面、HRTF 环绕响度。 */
    static void qualityFeatures() throws Exception {
        t("最高音质：AAC→M4A 流复制，音频包完全一致，元数据与封面保留", new Body() { public void run() throws Exception {
            String src = o("q_src_cover.m4a");
            Run mk = ffmpegRaw("-hide_banner", "-nostdin", "-y", "-i", m("stereo48_av.mp4"),
                    "-i", m("photo_2000x1500.png"), "-map", "0:a:0", "-c:a", "copy",
                    "-map", "1:v", "-c:v", "copy", "-disposition:v:0", "attached_pic",
                    "-metadata", "title=源标题", "-metadata", "artist=源歌手", src);
            if (mk.rc != 0) throw new AssertionError("造样本失败 " + tail(mk.err, 200));
            String out = o("q_copy_out.m4a");
            Spec s = Spec.audio(src, out);
            s.audioCodec = "copy";
            s.info = probe(src);
            String args = java.util.Arrays.toString(FfmpegArgs.build(s));
            check(!args.contains("-af"), "最高音质不应加音频滤镜");
            ffmpeg(s, out);
            nonEmpty(out); decodeClean(out);
            check(packetMd5(src, "0:a:0").equals(packetMd5(out, "0:a:0")), "音频包应完全一致（零重编码）");
            MediaInfo i = probe(out);
            eq(i.audioCodec, "aac", "编码"); eq(i.sampleRate, 48000, "采样率"); eq(i.channels, 2, "声道");
            check(i.hasCover, "应保留封面");
            String json = ffprobeJson(out);
            check(json.contains("源标题") && json.contains("源歌手"), "元数据应保留");
        }});

        t("无损转码：FLAC 与 24bit WAV 解码后逐样本一致", new Body() { public void run() throws Exception {
            String in = m("stereo48_av.mp4");
            Spec f = Spec.audio(in, o("q_loss.flac"));
            f.audioCodec = "flac"; f.info = probe(in);
            ffmpeg(f, f.output); nonEmpty(f.output); decodeClean(f.output);
            Spec w = Spec.audio(in, o("q_loss.wav"));
            w.audioCodec = "pcm_s24le"; w.info = probe(in);
            ffmpeg(w, w.output); nonEmpty(w.output); decodeClean(w.output);
            eq(pcmMd5(f.output), pcmMd5(w.output), "解码 PCM md5");
            MediaInfo fl = probe(f.output);
            eq(fl.sampleRate, 48000, "采样率"); eq(fl.channels, 2, "声道");
            MediaInfo wv = probe(w.output);
            check(wv.audioBitsPerSample >= 24, "WAV 位深应 >= 24，实际 " + wv.audioBitsPerSample);
        }});

        t("MP3 高音质预设：不加滤镜、320k、保留声道与采样率", new Body() { public void run() throws Exception {
            String out = o("q_mp3_320.mp3");
            Spec s = withInfo(preset("mp3-hq", m("stereo48_av.mp4"), out));
            String args = java.util.Arrays.toString(FfmpegArgs.build(s));
            check(!args.contains("-af"), "不应有 -af");
            check(!args.contains("afftdn") && !args.contains("loudnorm") && !args.contains("haas")
                    && !args.contains("stereowiden") && !args.contains("extrastereo"), "不应有处理滤镜：" + args);
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "mp3", "编码"); eq(i.channels, 2, "声道"); eq(i.sampleRate, 48000, "采样率");
            near(i.bitrate / 1000.0, 320, 30, "码率");
        }});

        t("播客预设不再自动降噪/响度归一", new Body() { public void run() throws Exception {
            Spec s = withInfo(preset("podcast", m("stereo48_av.mp4"), o("q_podcast.mp3")));
            String args = java.util.Arrays.toString(FfmpegArgs.build(s));
            check(!args.contains("loudnorm") && !args.contains("afftdn") && !args.contains("-af"), "podcast 不应带处理：" + args);
            ffmpeg(s, s.output);
        }});

        t("双耳环绕预设：走 HRTF 双耳，响度不明显低于原声（需耳机）", new Body() { public void run() throws Exception {
            String out = o("q_surround.mp3");
            Spec s = withInfo(preset("asmr-surround", m("stereo48_av.mp4"), out));
            s.hrtfDir = hrtfDir();
            check(s.spatial != null && s.spatial.binaural, "预设应设置双耳 HRTF");
            ffmpeg(s, out); nonEmpty(out); decodeClean(out);
            MediaInfo i = probe(out);
            eq(i.audioCodec, "mp3", "编码"); eq(i.channels, 2, "声道"); eq(i.sampleRate, 48000, "采样率");
            double inL = lufs(m("stereo48_av.mp4"));
            double outL = lufs(out);
            check(outL >= inL - 1.5, "环绕输出不应比原声小超过 1.5 LU（原 " + inL + "，输出 " + outL + "）");
        }});

        t("最高音质预设配置：copy + 不处理", new Body() { public void run() throws Exception {
            Spec s = preset("audio-best", m("stereo48_av.mp4"), o("q_best.m4a"));
            eq(s.audioCodec, "copy", "audioCodec");
            eq(s.bitrateKbps, 0, "码率"); eq(s.sampleRate, 0, "采样率"); eq(s.channels, 0, "声道");
            check(!s.denoise && !s.loudnorm && s.surround == 0 && s.tempo == 1.0 && s.gainDb == 0, "不应有处理");
        }});
    }

    static void timelineFeatures() throws Exception {
        t("时间轴片段：一条声轨两段 + 中间留空 → 时长与静音都对", new Body() { public void run() throws Exception {
            String out = o("tl_gap.wav");
            Spec s = Spec.audio(m("stereo48_av.mp4"), out);
            s.audioCodec = "pcm_s16le";
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = false;
            SpatialSpec.Tap tap = new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0);
            tap.clips = Arrays.asList(new Clip(0, 1, 0), new Clip(2, 3, 1.5));
            sp.taps.add(tap);
            s.spatial = sp;
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo info = probe(out);
            check(Math.abs(info.duration - 2.5) < 0.15, "最后一段结束应在 2.5s，实际 " + info.duration);
            check(peakDbWindow(out, 1.05, 0.3) < -50.0, "1.05–1.35s 应该是空白");
            check(peakDbWindow(out, 1.6, 0.5) > -30.0, "1.6–2.1s 应该有声");
        }});

        t("时间轴片段：两条声轨各自定位，叠加后总时长取最晚结束", new Body() { public void run() throws Exception {
            String out = o("tl_tracks.wav");
            Spec s = Spec.audio(m("stereo48_av.mp4"), out);
            s.audioCodec = "pcm_s16le";
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = false;
            SpatialSpec.Tap a = new SpatialSpec.Tap(SpatialSpec.Channel.LEFT, 0, 270, 0, 0);
            a.clips = Arrays.asList(new Clip(0, 1, 0));
            SpatialSpec.Tap b = new SpatialSpec.Tap(SpatialSpec.Channel.RIGHT, 0, 90, 0, 0);
            b.clips = Arrays.asList(new Clip(1, 3, 1.0));
            sp.taps.add(a); sp.taps.add(b);
            s.spatial = sp;
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo info = probe(out);
            check(Math.abs(info.duration - 3.0) < 0.2, "应约 3 秒，实际 " + info.duration);
        }});

        t("时间轴片段 + HRTF 双耳也跑得通", new Body() { public void run() throws Exception {
            String out = o("tl_hrtf.wav");
            Spec s = spatialSpec(m("mono441_av.mp4"), out);
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = true;
            SpatialSpec.Tap tap = new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 90, 0, 0);
            tap.clips = Arrays.asList(new Clip(1, 2, 0.5));
            sp.taps.add(tap);
            s.spatial = sp;
            ffmpeg(s, out);
            decodeClean(out);
            MediaInfo info = probe(out);
            check(Math.abs(info.duration - 1.5) < 0.2, "应约 1.5 秒，实际 " + info.duration);
        }});

        t("时间轴片段：负的 at / 非法时间被拒", new Body() { public void run() throws Exception {
            Spec s = spatialSpec(m("mono441_av.mp4"), o("tl_bad.wav"));
            SpatialSpec sp = new SpatialSpec();
            sp.binaural = true;
            SpatialSpec.Tap tap = new SpatialSpec.Tap(SpatialSpec.Channel.BOTH, 0, 0, 0, 0);
            tap.clips = Arrays.asList(new Clip(1, 2, -1));
            sp.taps.add(tap);
            s.spatial = sp;
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应该报错");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("时间轴"), "错误消息应提到时间轴：" + e.getMessage());
            }
        }});
    }

    static void pureArgs() throws Exception {
        t("describe() 是一行以 ffmpeg 开头的命令", new Body() { public void run() {
            Spec s = Spec.audio(m("stereo48_av.mp4"), o("d.mp3"));
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 192;
            String d = FfmpegArgs.describe(s);
            check(d.startsWith("ffmpeg "), "应以 ffmpeg 开头：" + d);
            check(!d.contains("\n"), "应是一行");
            check(d.contains("-hide_banner -nostdin -y"), "应含头部参数：" + d);
        }});

        t("Spec.copy() 保留参数且清掉跨模式字段", new Body() { public void run() {
            Spec s = Spec.audio(m("a.mp4"), o("b.mp3"));
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 192; s.sampleRate = 44100;
            s.videoCodec = "libx264"; s.imageCodec = "png"; s.maxSide = 800;
            Spec c = s.copy();
            eq(c.audioCodec, "libmp3lame", "audioCodec");
            eq(c.bitrateKbps, 192, "bitrateKbps");
            eq(c.sampleRate, 44100, "sampleRate");
            eq(c.videoCodec, null, "AUDIO 的 copy 应清掉 videoCodec");
            eq(c.imageCodec, null, "AUDIO 的 copy 应清掉 imageCodec");
            eq(c.maxSide, 0, "AUDIO 的 copy 应清掉 maxSide");
            eq(c.input, s.input, "input"); eq(c.output, s.output, "output");
            eq(c.mode, Spec.Mode.AUDIO, "mode");
        }});

        t("Spec.copy() 不共享引用（改副本不影响原对象）", new Body() { public void run() {
            Spec s = Spec.audio(m("a.mp4"), o("b.mp3"));
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 128;
            Spec c = s.copy();
            c.bitrateKbps = 320;
            eq(s.bitrateKbps, 128, "原对象不应被改");
        }});

        t("Preset.apply() 不改 mode/input/output", new Body() { public void run() {
            Spec s = Spec.audio(m("a.mp4"), o("b.mp3"));
            Presets.byId("asmr-voice").apply(s);
            eq(s.mode, Spec.Mode.AUDIO, "mode");
            eq(s.input, m("a.mp4"), "input"); eq(s.output, o("b.mp3"), "output");
            eq(s.audioCodec, "libmp3lame", "audioCodec");
            eq(s.sampleRate, 0, "sampleRate 应为 0（跟随源）"); eq(s.channels, 0, "声道应保留源");
            eq(s.loudnorm, true, "loudnorm");
        }});

        t("Preset.apply() 之后 build() 不报跨模式错（预设只写本模式字段）", new Body() { public void run() throws Exception {
            for (Presets.Preset p : Presets.all()) {
                Spec s;
                String out;
                String ext;
                switch (p.mode) {
                    case VIDEO: ext = ".mp4"; break;
                    case IMAGE: ext = ".jpg"; break;
                    case REMUX: ext = ".mkv"; break;
                    default:
                        if (p.id.equals("audio-best")) ext = ".m4a";
                        else if (p.id.equals("aac-hq")) ext = ".m4a";
                        else if (p.id.equals("lossless-wav")) ext = ".wav";
                        else if (p.id.equals("flac-lossless")) ext = ".flac";
                        else ext = ".mp3";
                        break;
                }
                String in = p.mode == Spec.Mode.IMAGE ? m("photo_2000x1500.png") : m("stereo48_av.mp4");
                out = o("x" + ext);
                s = specOfMode(p.mode, in, out);
                p.apply(s);
                if (p.id.equals("asmr-surround")) s.hrtfDir = hrtfDir();
                try {
                    FfmpegArgs.build(s);
                } catch (IllegalArgumentException e) {
                    throw new AssertionError("预设 " + p.id + "（输出 " + out + "）套完 build 报错：" + e.getMessage());
                }
            }
        }});

        t("MediaInfo.parse 读出容器/编码/采样率/声道/宽高/帧率/时长", new Body() { public void run() throws Exception {
            MediaInfo i = probe(m("stereo48_av.mp4"));
            eq(i.hasAudio, true, "hasAudio"); eq(i.hasVideo, true, "hasVideo");
            eq(i.audioCodec, "aac", "audioCodec"); eq(i.videoCodec, "h264", "videoCodec");
            eq(i.sampleRate, 48000, "sampleRate"); eq(i.channels, 2, "声道");
            eq(i.width, 640, "宽"); eq(i.height, 360, "高");
            near(i.fps, 15.0, 0.5, "帧率");
            near(i.duration, 5.0, 0.3, "时长");
            check(i.size > 0, "size"); check(i.bitrate > 0, "bitrate");
        }});

        t("MediaInfo.parse 读出 5.1 声道", new Body() { public void run() throws Exception {
            MediaInfo i = probe(m("surround51.mkv"));
            eq(i.channels, 6, "声道"); eq(i.audioCodec, "aac", "audioCodec");
        }});

        t("MediaInfo.parse 读出纯音频（无视频）", new Body() { public void run() throws Exception {
            MediaInfo i = probe(m("audio_only.m4a"));
            eq(i.hasAudio, true, "hasAudio"); eq(i.hasVideo, false, "hasVideo");
            eq(i.width, 0, "宽");
        }});

        t("MediaInfo.parse 读出字幕流标记", new Body() { public void run() throws Exception {
            MediaInfo i = probe(m("with_subtitle.mkv"));
            eq(i.hasSubtitle, true, "hasSubtitle");
        }});

        t("MediaInfo.summary() 是一行中文摘要", new Body() { public void run() throws Exception {
            String s = probe(m("stereo48_av.mp4")).summary();
            check(!s.contains("\n"), "应是一行");
            check(s.contains("h264") && s.contains("640x360"), "应含视频信息：" + s);
            check(s.contains("aac") && s.contains("48000Hz"), "应含音频信息：" + s);
            check(s.contains("声道"), "应含声道：" + s);
        }});

        t("MediaInfo.parse 对坏 JSON 抛 IllegalArgumentException", new Body() { public void run() {
            try { MediaInfo.parse("{ not json"); }
            catch (IllegalArgumentException e) { return; }
            throw new AssertionError("应当抛 IllegalArgumentException");
        }});

        t("MediaInfo.parse 对 null 抛 IllegalArgumentException", new Body() { public void run() {
            try { MediaInfo.parse(null); }
            catch (IllegalArgumentException e) { return; }
            throw new AssertionError("应当抛 IllegalArgumentException");
        }});

        t("MediaInfo.parse 容忍 ffprobe 的转义字符", new Body() { public void run() {
            String json = "{\"format\":{\"duration\":\"3.5\",\"size\":\"1024\",\"bit_rate\":\"8000\"},"
                    + "\"streams\":[{\"codec_type\":\"audio\",\"codec_name\":\"aac\",\"sample_rate\":\"44100\",\"channels\":2},"
                    + "{\"codec_type\":\"video\",\"codec_name\":\"h264\",\"width\":1920,\"height\":1080,"
                    + "\"avg_frame_rate\":\"30000/1001\",\"tags\":{\"title\":\"a\\\"b\\u4e2d\"}}]}";
            MediaInfo i = MediaInfo.parse(json);
            near(i.duration, 3.5, 0.001, "duration");
            eq(i.size, 1024L, "size"); eq(i.bitrate, 8000L, "bitrate");
            eq(i.sampleRate, 44100, "sampleRate"); eq(i.channels, 2, "声道");
            eq(i.width, 1920, "宽"); eq(i.height, 1080, "高");
            near(i.fps, 29.97, 0.02, "帧率");
            check(i.summary().contains("1920x1080"), "summary：" + i.summary());
        }});

        t("MediaInfo.parse 读出 side_data 的 rotation", new Body() { public void run() throws Exception {
            // 用 -display_rotation 造一个带 displaymatrix 的 mp4
            String p = o("rot_display.mp4");
            Run r = ffmpegRaw("-hide_banner", "-loglevel", "error", "-y",
                    "-display_rotation", "90", "-i", m("stereo48_av.mp4"), "-c", "copy", p);
            check(r.rc == 0, "造旋转素材失败：" + tail(r.err, 200));
            MediaInfo i = probe(p);
            eq(i.rotation, 90, "rotation");
            check(i.summary().contains("旋转"), "summary 应含旋转：" + i.summary());
        }});

        t("Preset 公开构造器存在（签名 id/name/desc）", new Body() { public void run() {
            Presets.Preset p = new Presets.Preset("x", "名字", "说明");
            eq(p.id, "x", "id"); eq(p.name, "名字", "name"); eq(p.desc, "说明", "desc");
        }});

        t("Spec 四种模式的工厂方法都在", new Body() { public void run() {
            eq(Spec.audio("a", "b").mode, Spec.Mode.AUDIO, "audio");
            eq(Spec.video("a", "b").mode, Spec.Mode.VIDEO, "video");
            eq(Spec.image("a", "b").mode, Spec.Mode.IMAGE, "image");
            eq(Spec.remux("a", "b").mode, Spec.Mode.REMUX, "remux");
        }});

        t("build() 不改调用方的 Spec（可重复调用、结果一致）", new Body() { public void run() throws Exception {
            // AUDIO 模式 + faststart：faststart 对 AUDIO 仍然有效（aac→.m4a 要它），
            // 但 faststart=false 时 build 不会因为别处的默认值改动原对象。
            // 用「带 info 的副本 + 反复 build」验证 build 是幂等且无副作用的。
            Spec s = Spec.audio(m("stereo48_av.mp4"), o("x.mp3"));
            s.audioCodec = "libmp3lame"; s.bitrateKbps = 192;
            s.info = probe(m("stereo48_av.mp4"));
            String[] a1 = FfmpegArgs.build(s);
            eq(s.info != null, true, "原对象的 info 不该被 build 改掉");
            eq(s.audioCodec, "libmp3lame", "原对象的 audioCodec 不该被改掉");
            String[] a2 = FfmpegArgs.build(s);
            check(Arrays.equals(a1, a2), "两次 build 结果应完全一致");
            String[] a3 = FfmpegArgs.build(s);
            check(Arrays.equals(a1, a3), "第三次 build 结果仍应一致");

            // 显式验证：Spec.copy() 之后原对象独立
            Spec c = s.copy();
            c.bitrateKbps = 96;
            eq(s.bitrateKbps, 192, "copy 之后改副本不应影响原对象");
        }});

        t("跨模式的非法组合仍然报错（build 不因为复制而漏拦）", new Body() { public void run() {
            Spec s = Spec.audio(m("stereo48_av.mp4"), o("x.mp3"));
            s.audioCodec = "libmp3lame";
            s.videoCodec = "libx264";
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("AUDIO 配 videoCodec 应当报错");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("AUDIO"), "消息应点出模式：" + e.getMessage());
            }
        }});

        t("VIDEO 配了音频滤镜却没指定 audioCodec → 报错而不是悄悄丢掉", new Body() { public void run() throws Exception {
            Spec s = Spec.video(m("stereo48_av.mp4"), o("x.mp4"));
            s.videoCodec = "libx264"; s.crf = 30;
            s.gainDb = 3;             // 音频滤镜
            // audioCodec 留空（默认 copy）
            try {
                FfmpegArgs.build(s);
                throw new AssertionError("应当报错，而不是悄悄丢掉滤镜");
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("audioCodec"), "消息应点出 audioCodec：" + e.getMessage());
            }
        }});

        t("VIDEO 不带音频滤镜、没指定 audioCodec → 默认 -c:a copy", new Body() { public void run() throws Exception {
            Spec s = Spec.video(m("stereo48_av.mp4"), o("x.mp4"));
            s.videoCodec = "libx264"; s.crf = 30;
            String[] a = FfmpegArgs.build(s);
            boolean copy = false;
            for (int i = 0; i < a.length - 1; i++) if (a[i].equals("-c:a") && a[i + 1].equals("copy")) copy = true;
            check(copy, "应默认 -c:a copy：" + Arrays.toString(a));
        }});

        t("faststart 严格只认 mp4/m4a（mov/m4v/mkv 都不加）", new Body() { public void run() {
            // 音频模式：aac 可进 mp4/m4a/mov/m4v/mkv，容器限制不干扰这个用例
            String[] exts = {"mp4", "m4a", "mov", "m4v", "mkv", "webm"};
            for (String e : exts) {
                Spec s = Spec.audio(m("stereo48_av.mp4"), o("x." + e));
                s.audioCodec = "aac"; s.bitrateKbps = 128;
                s.faststart = true;
                if (e.equals("webm")) { s.audioCodec = "libopus"; }
                boolean has = false;
                for (String x : FfmpegArgs.build(s)) if (x.equals("+faststart")) has = true;
                boolean should = e.equals("mp4") || e.equals("m4a");
                if (should != has) {
                    throw new AssertionError("." + e + " faststart 应为 " + should + "，实际 " + has);
                }
            }
        }});

        // ---- 容器表逐条用真实 ffmpeg 核对（表里放行的组合必须真的能跑通）----
        t("容器表：放行的音视频组合都真的能跑通并完整解码", new Body() { public void run() throws Exception {
            String src = m("stereo48_av.mp4");
            // [codec, ext, 额外参数, 是不是视频]
            String[][] combos = {
                {"libmp3lame", "mp3", "-b:a", "128k", "a"},
                {"libmp3lame", "mp4", "-b:a", "128k", "a"},
                {"libmp3lame", "mkv", "-b:a", "128k", "a"},
                {"libmp3lame", "mka", "-b:a", "128k", "a"},
                {"libmp3lame", "wav", "-b:a", "128k", "a"},
                {"libmp3lame", "mov", "-b:a", "128k", "a"},
                {"libmp3lame", "avi", "-b:a", "128k", "a"},
                {"libmp3lame", "ts", "-b:a", "128k", "a"},
                {"aac", "m4a", "-b:a", "128k", "a"},
                {"aac", "aac", "-b:a", "128k", "a"},
                {"aac", "mp4", "-b:a", "128k", "a"},
                {"aac", "m4v", "-b:a", "128k", "a"},
                {"aac", "mkv", "-b:a", "128k", "a"},
                {"aac", "mka", "-b:a", "128k", "a"},
                {"aac", "mov", "-b:a", "128k", "a"},
                {"aac", "avi", "-b:a", "128k", "a"},
                {"aac", "ts", "-b:a", "128k", "a"},
                {"flac", "flac", null, null, "a"},
                {"flac", "mp4", null, null, "a"},
                {"flac", "mkv", null, null, "a"},
                {"flac", "mka", null, null, "a"},
                {"flac", "wav", null, null, "a"},
                {"flac", "opus", null, null, "a"},
                {"flac", "ogg", null, null, "a"},
                {"flac", "avi", null, null, "a"},
                {"libopus", "opus", "-b:a", "96k", "a"},
                {"libopus", "ogg", "-b:a", "96k", "a"},
                {"libopus", "webm", "-b:a", "96k", "a"},
                {"libopus", "mp4", "-b:a", "96k", "a"},
                {"libopus", "mkv", "-b:a", "96k", "a"},
                {"libopus", "mka", "-b:a", "96k", "a"},
                {"libopus", "ts", "-b:a", "96k", "a"},
                {"pcm_s16le", "wav", null, null, "a"},
                {"pcm_s16le", "mp4", null, null, "a"},
                {"pcm_s16le", "mkv", null, null, "a"},
                {"pcm_s16le", "mka", null, null, "a"},
                {"pcm_s16le", "mov", null, null, "a"},
                {"pcm_s16le", "avi", null, null, "a"},
                {"libx264", "mp4", "-crf", "30", "v"},
                {"libx264", "m4v", "-crf", "30", "v"},
                {"libx264", "mkv", "-crf", "30", "v"},
                {"libx264", "mov", "-crf", "30", "v"},
                {"libx264", "ts", "-crf", "30", "v"},
                {"libx264", "avi", "-crf", "30", "v"},
                {"libx265", "mp4", "-crf", "32", "v"},
                {"libx265", "mkv", "-crf", "32", "v"},
                {"libx265", "mov", "-crf", "32", "v"},
                {"libx265", "ts", "-crf", "32", "v"},
                {"libvpx-vp9", "webm", "-b:v 0 -crf 40", "", "v"},   // webm 音轨必须 opus，见下方单独设置
                {"libvpx-vp9", "mp4", "-b:v 0 -crf 40", "", "v"},
                {"libvpx-vp9", "mkv", "-b:v 0 -crf 40", "", "v"},
                {"libvpx-vp9", "avi", "-b:v 0 -crf 40", "", "v"},
                {"mpeg4", "mp4", "-q:v", "5", "v"},
                {"mpeg4", "m4v", "-q:v", "5", "v"},
                {"mpeg4", "mkv", "-q:v", "5", "v"},
                {"mpeg4", "mov", "-q:v", "5", "v"},
                {"mpeg4", "ts", "-q:v", "5", "v"},
                {"mpeg4", "avi", "-q:v", "5", "v"},
            };
            for (String[] c : combos) {
                String codec = c[0], ext = c[1], flag = c[4];
                String out = o("tbl_" + codec + "_" + ext + "." + ext);
                Spec s = "v".equals(flag) ? Spec.video(src, out) : Spec.audio(src, out);
                if ("v".equals(flag)) {
                    s.videoCodec = codec;
                    if (c[2] != null && c[3] != null && !c[3].isEmpty()) { s.crf = Integer.parseInt(c[3]); }
                    else if (c[2] != null) { s.crf = 40; } // vp9 那几行：crf + 自动 -b:v 0
                    s.audioCodec = "copy";
                    // vp9/mpeg4 走各自的码控分支，crf 够用
                } else {
                    s.audioCodec = codec;
                    if (c[2] != null) s.bitrateKbps = Integer.parseInt(c[3].replace("k", ""));
                }
                // webm 只收 opus 音轨，源是 aac，copy 会在封装阶段失败
                if (ext.equals("webm")) {
                    s.audioCodec = "libopus";
                    s.bitrateKbps = 96;
                }
                try {
                    ffmpeg(s, out);
                    decodeClean(out);
                } catch (AssertionError e) {
                    throw new AssertionError("表里放行但实际跑不通：" + codec + " → ." + ext + "  " + e.getMessage());
                }
            }
        }});

        t("容器表：被拒的组合确实都跑不通（ffmpeg rc≠0）", new Body() { public void run() throws Exception {
            String src = m("stereo48_av.mp4");
            String[][] bad = {
                {"libmp3lame", "m4a"}, {"libmp3lame", "flac"}, {"libmp3lame", "opus"},
                {"libmp3lame", "ogg"}, {"libmp3lame", "aac"}, {"libmp3lame", "webm"},
                {"aac", "mp3"}, {"aac", "flac"}, {"aac", "opus"}, {"aac", "ogg"}, {"aac", "webm"},
                {"flac", "mp3"}, {"flac", "m4a"}, {"flac", "mov"}, {"flac", "ts"}, {"flac", "webm"},
                {"libopus", "mp3"}, {"libopus", "m4a"}, {"libopus", "wav"}, {"libopus", "flac"},
                {"libopus", "aac"}, {"libopus", "mov"}, {"libopus", "avi"},
                {"pcm_s16le", "mp3"}, {"pcm_s16le", "m4a"}, {"pcm_s16le", "flac"},
                {"pcm_s16le", "opus"}, {"pcm_s16le", "ogg"}, {"pcm_s16le", "aac"},
                {"pcm_s16le", "webm"}, {"pcm_s16le", "ts"},
            };
            for (String[] c : bad) {
                String codec = c[0], ext = c[1];
                String out = o("bad_" + codec + "_" + ext + "." + ext);
                new File(out).delete();
                Spec s = Spec.audio(src, out);
                s.audioCodec = codec;
                // 引擎必须先拦下来
                try {
                    FfmpegArgs.build(s);
                    throw new AssertionError("引擎没拦住 " + codec + " → ." + ext);
                } catch (IllegalArgumentException expected) {
                    // 再确认 ffmpeg 自己也确实失败
                    List<String> cmd = new ArrayList<String>();
                    cmd.add(FFMPEG);
                    cmd.add("-hide_banner"); cmd.add("-loglevel"); cmd.add("error");
                    cmd.add("-y"); cmd.add("-i"); cmd.add(src);
                    cmd.add("-vn"); cmd.add("-map"); cmd.add("0:a:0?");
                    cmd.add("-c:a"); cmd.add(codec); cmd.add("-ar"); cmd.add("48000");
                    if (codec.equals("libmp3lame") || codec.equals("aac")) { cmd.add("-b:a"); cmd.add("128k"); }
                    if (codec.equals("libopus")) { cmd.add("-b:a"); cmd.add("96k"); }
                    cmd.add(out);
                    Run r = exec(cmd);
                    if (r.rc == 0) {
                        // 允许「能封装但解不出来」的情况也视作失败
                        Run d = ffmpegRaw("-hide_banner", "-nostdin", "-v", "error", "-i", out, "-f", "null", "-");
                        if (d.rc == 0 && d.err.trim().isEmpty()) {
                            throw new AssertionError("表里拒了但实际能跑通：" + codec + " → ." + ext);
                        }
                    }
                }
            }
        }});
    }
}
