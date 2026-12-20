package io.github.wwlgter.xingbian.engine;

/**
 * 一次转换任务的全部参数。纯数据，不引用任何 Android 类型。
 *
 * <p>约定：数值为 0 / 布尔为 false / 字符串为 null 表示「不处理」。
 * {@link #copy()} 会按模式把无关字段清掉，可以放心在 Preset 上叠加。
 */
public final class Spec {
    public enum Mode { AUDIO, VIDEO, IMAGE, REMUX }

    public Mode mode;
    public String input, output;

    // 音频
    public String audioCodec;   // libmp3lame | aac | flac | libopus | pcm_s16le | copy
    public int bitrateKbps;     // CBR，0 表示改用 vbrQuality
    public int vbrQuality;      // mp3 VBR 0..9；其他编码 -1
    public int sampleRate;      // 0 = 保持
    public int channels;        // 0 保持，1 单声道，2 立体声
    public boolean loudnorm;
    public int targetLufs;      // 默认 -16
    public double truePeak;     // 默认 -1.5
    /**
     * 两遍线性响度归一：第一遍测出响度/真峰值，第二遍只套静态增益。
     * 单遍 loudnorm 是动态增益（慢、会改变动态范围）；两遍线性是 EBU R128 的标准做法，
     * 实测快 3 倍以上，而且不压缩动态。
     */
    public LoudnessMeasurement loudness;

    /** 第一遍测量结果（响度归一用）。 */
    public static final class LoudnessMeasurement {
        public double inputI;      // 实测积分响度 LUFS
        public double inputTp;     // 实测真峰值 dBTP
        public double inputLra;    // 实测响度范围 LU
        public double targetOffset;
        public boolean linearOk;   // 是否可以只套线性增益
        public LoudnessMeasurement() {}
        public LoudnessMeasurement(double i, double tp, double lra, double off, boolean ok) {
            inputI = i; inputTp = tp; inputLra = lra; targetOffset = off; linearOk = ok;
        }
    }
    public boolean denoise;
    public int denoiseStrength; // 0..100，映射成 afftdn 的 nr
    public int bassDb, trebleDb;// -12..+12，0 = 不加
    public int surround;        // 0 关，1 haas，2 stereowiden，3 extrastereo
    public double fadeIn, fadeOut; // 秒
    public double gainDb;
    public double tempo;        // 0.5..2.0，1 = 不变
    public double trimStart, trimEnd; // 秒，0 = 不裁

    // 视频
    public String videoCodec;   // copy | libx264 | libx265 | libvpx-vp9 | mpeg4
    public int crf;             // -1 不设
    public String preset;       // x264/x265 preset，null 不设
    public int scaleHeight;     // 0 保持
    public int fps;             // 0 保持
    public boolean mute;        // 视频：去掉音轨
    public int rotate;          // 视频：顺时针旋转 0/90/180/270 度

    // 图片
    public String imageCodec;   // mjpeg | png | libwebp | gif
    public int quality;         // 1..100
    public int maxSide;         // 0 保持

    // 通用
    public int threads;         // 0 自动
    public boolean stripMetadata;
    public String title, artist, album; // null = 不写
    public boolean faststart;   // mp4/m4a 的 -movflags +faststart

    // 空间声场（HRTF 双耳 3D / 多轨编排）
    public SpatialSpec spatial;   // null = 不用
    public String hrtfDir;        // HRIR 资源目录（含 manifest.txt），binaural 时必须有

    // 剪辑：保留这些源片段并按顺序拼接（null/空 = 整条）
    public java.util.List<Segment> segments;

    /**
     * 可选的输入信息（附加字段，不影响上面任何一个签名）。
     * UI 用 ffprobe 拿到后塞进来，build() 才能算准淡出起点、loudnorm 的输出采样率；
     * 不填也能跑，只是淡出会被省略、loudnorm 按 48k 收尾。
     */
    public MediaInfo info;

    private Spec(Mode m, String in, String out) {
        this.mode = m;
        this.input = in;
        this.output = out;
        // 全局默认值：这些是「有效值」，不是「不处理」，所以 copy() 不清它们
        this.targetLufs = -16;
        this.truePeak = -1.5;
        this.tempo = 1.0;
        this.denoiseStrength = 30;
        this.vbrQuality = -1;
        this.crf = -1;
        this.quality = 85;
        resetFields();
    }

    public static Spec audio(String in, String out) { return new Spec(Mode.AUDIO, in, out); }
    public static Spec video(String in, String out) { return new Spec(Mode.VIDEO, in, out); }
    public static Spec image(String in, String out) { return new Spec(Mode.IMAGE, in, out); }
    public static Spec remux(String in, String out) { return new Spec(Mode.REMUX, in, out); }

    /** 复制一份 Spec 并把不属于当前模式的字段清成「不处理」。 */
    public Spec copy() {
        Spec s = new Spec(mode, input, output);
        // 先整体照抄（new Spec 已带全局默认值，这里覆盖成源对象上的实际值）
        s.audioCodec = audioCodec;
        s.bitrateKbps = bitrateKbps;
        s.vbrQuality = vbrQuality;
        s.sampleRate = sampleRate;
        s.channels = channels;
        s.loudnorm = loudnorm;
        s.targetLufs = targetLufs;
        s.truePeak = truePeak;
        s.loudness = loudness;
        s.denoise = denoise;
        s.denoiseStrength = denoiseStrength;
        s.bassDb = bassDb;
        s.trebleDb = trebleDb;
        s.surround = surround;
        s.fadeIn = fadeIn;
        s.fadeOut = fadeOut;
        s.gainDb = gainDb;
        s.tempo = tempo;
        s.trimStart = trimStart;
        s.trimEnd = trimEnd;
        s.videoCodec = videoCodec;
        s.crf = crf;
        s.preset = preset;
        s.scaleHeight = scaleHeight;
        s.fps = fps;
        s.mute = mute;
        s.rotate = rotate;
        s.imageCodec = imageCodec;
        s.quality = quality;
        s.maxSide = maxSide;
        s.threads = threads;
        s.stripMetadata = stripMetadata;
        s.title = title;
        s.artist = artist;
        s.album = album;
        s.faststart = faststart;
        s.info = info;
        s.spatial = spatial == null ? null : spatial.copy();
        s.hrtfDir = hrtfDir;
        if (segments != null) {
            s.segments = new java.util.ArrayList<Segment>(segments);
        }
        // 再按模式清掉无关字段
        s.resetFields();
        return s;
    }

    /**
     * 把不属于当前模式的字段清成「不处理」。
     * build() 之前都会跑一遍，所以「IMAGE 模式配了音频参数」这类组合
     * 不会报错、只是被忽略——真正的非法组合由 FfmpegArgs.validate() 拦。
     */
    void normalize() { resetFields(); }

    /** 把不属于当前模式的字段清成「不处理」，属于的保留。 */
    private void resetFields() {
        switch (mode) {
            case AUDIO:
                videoCodec = null; crf = -1; preset = null; scaleHeight = 0; fps = 0; mute = false; rotate = 0;
                imageCodec = null; quality = 85; maxSide = 0;
                // faststart 留着：aac → .m4a 就是要它
                break;
            case VIDEO:
                spatial = null; hrtfDir = null; segments = null;
                imageCodec = null; quality = 85; maxSide = 0;
                // 视频支持裁剪（-ss/-to），淡入淡出/变速仍只属于纯音频
                fadeIn = 0; fadeOut = 0;
                tempo = 1.0;
                break;
            case IMAGE:
                spatial = null; hrtfDir = null; segments = null; mute = false; rotate = 0;
                audioCodec = null; bitrateKbps = 0; vbrQuality = -1; sampleRate = 0; channels = 0;
                loudnorm = false; denoise = false; denoiseStrength = 30;
                bassDb = 0; trebleDb = 0; surround = 0;
                fadeIn = 0; fadeOut = 0; gainDb = 0; tempo = 1.0;
                trimStart = 0; trimEnd = 0;
                videoCodec = null; crf = -1; preset = null; scaleHeight = 0; fps = 0;
                faststart = false;
                break;
            case REMUX:
                spatial = null; hrtfDir = null; segments = null; mute = false; rotate = 0;
                audioCodec = null; bitrateKbps = 0; vbrQuality = -1; sampleRate = 0; channels = 0;
                loudnorm = false; denoise = false; denoiseStrength = 30;
                bassDb = 0; trebleDb = 0; surround = 0;
                fadeIn = 0; fadeOut = 0; gainDb = 0; tempo = 1.0;
                trimStart = 0; trimEnd = 0;
                videoCodec = null; crf = -1; preset = null; scaleHeight = 0; fps = 0;
                imageCodec = null; quality = 85; maxSide = 0;
                // faststart 留着：REMUX 到 .mp4 时它仍然有意义
                break;
        }
    }
}
