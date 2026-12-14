package io.github.wwlgter.xingbian.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 内置预设。名字中文，id 英文小写。
 * {@link Preset#apply(Spec)} 只往 Spec 上写参数，不改 mode/input/output。
 */
public final class Presets {

    private Presets() {}

    public static final class Preset {
        public final String id, name, desc;
        /** 这个预设产出什么：音频 / 视频 / 图片 / 只换容器。
         *  以前靠「套一遍再看 mode」猜，但 apply() 根本不动 mode，所以视频和图片预设
         *  一直是按音频模式跑的——等于从没生效过。这里把模式显式写死。 */
        public final Spec.Mode mode;

        /** 内置预设的套用逻辑；用公开构造器建的 Preset 没有这个。 */
        private final Applier applier;

        /** 公开构造器：只有展示信息，apply() 会抛异常（没有可套用的参数）。 */
        public Preset(String id, String name, String desc) {
            this.id = id;
            this.name = name;
            this.desc = desc;
            this.mode = Spec.Mode.AUDIO;
            this.applier = null;
        }

        private Preset(String id, String name, String desc, Spec.Mode mode, Applier applier) {
            this.id = id;
            this.name = name;
            this.desc = desc;
            this.mode = mode;
            this.applier = applier;
        }

        /** 往 Spec 上套参数。 */
        public void apply(Spec s) {
            if (s == null) throw new IllegalArgumentException("Spec 不能为 null");
            if (applier == null) {
                throw new IllegalArgumentException("预设 " + id + " 只有 id/name/desc，没有可套用的参数");
            }
            s.normalize();
            applier.apply(s);
        }

        @Override
        public String toString() { return id; }
    }

    private interface Applier { void apply(Spec s); }

    private static final Preset[] ITEMS = new Preset[] {
        new Preset("asmr-voice", "ASMR 人声",
            "人声清楚、底噪干净，文件不大",
            Spec.Mode.AUDIO, new Applier() { public void apply(Spec s) {
                s.audioCodec = "libmp3lame";
                s.bitrateKbps = 192;
                s.vbrQuality = -1;
                s.sampleRate = 0;   // 0 = 跟随源，不主动降采样
                s.channels = 1;
                s.denoise = true;
                s.denoiseStrength = 15;
                s.loudnorm = true;
                s.targetLufs = -16;
                s.truePeak = -1.5;
                s.bassDb = 0; s.trebleDb = 0; s.surround = 0;
                s.gainDb = 0; s.tempo = 1.0;
                s.fadeIn = 0; s.fadeOut = 0;
                s.trimStart = 0; s.trimEnd = 0;
            }}),

        new Preset("asmr-surround", "ASMR 环绕",
            "声音从耳边展开，有包围感",
            Spec.Mode.AUDIO, new Applier() { public void apply(Spec s) {
                s.audioCodec = "libmp3lame";
                s.bitrateKbps = 256;
                s.vbrQuality = -1;
                s.sampleRate = 0;   // 0 = 跟随源，不主动降采样
                s.channels = 2;
                s.denoise = true;
                s.denoiseStrength = 10;
                s.loudnorm = true;
                s.targetLufs = -16;
                s.truePeak = -1.5;
                s.bassDb = 0; s.trebleDb = 0;
                s.surround = 2;          // stereowiden
                s.gainDb = 0; s.tempo = 1.0;
                s.fadeIn = 0; s.fadeOut = 0;
                s.trimStart = 0; s.trimEnd = 0;
            }}),

        new Preset("asmr-wide", "ASMR 超宽",
            "左右拉得很开，敲击、翻书更立体",
            Spec.Mode.AUDIO, new Applier() { public void apply(Spec s) {
                s.audioCodec = "libmp3lame";
                s.bitrateKbps = 256;
                s.vbrQuality = -1;
                s.sampleRate = 0;   // 0 = 跟随源，不主动降采样
                s.channels = 2;
                s.denoise = true;
                s.denoiseStrength = 10;
                s.loudnorm = false;
                s.bassDb = 2; s.trebleDb = 0;
                s.surround = 3;          // extrastereo
                s.gainDb = 0; s.tempo = 1.0;
                s.fadeIn = 0; s.fadeOut = 0;
                s.trimStart = 0; s.trimEnd = 0;
            }}),

        new Preset("asmr-binaural", "ASMR 双耳",
            "细节最多，发烧友向",
            Spec.Mode.AUDIO, new Applier() { public void apply(Spec s) {
                s.audioCodec = "libmp3lame";
                s.bitrateKbps = 320;
                s.vbrQuality = -1;
                s.sampleRate = 0;   // 0 = 跟随源，不主动降采样
                s.channels = 2;
                s.denoise = false;
                s.loudnorm = false;
                s.bassDb = 0; s.trebleDb = 0;
                s.surround = 1;          // haas
                s.gainDb = 0; s.tempo = 1.0;
                s.fadeIn = 0; s.fadeOut = 0;
                s.trimStart = 0; s.trimEnd = 0;
            }}),

        new Preset("podcast", "播客",
            "对谈直接能发，不用再调音量",
            Spec.Mode.AUDIO, new Applier() { public void apply(Spec s) {
                s.audioCodec = "libmp3lame";
                s.bitrateKbps = 128;
                s.vbrQuality = -1;
                s.sampleRate = 0;   // 0 = 跟随源
                s.channels = 2;
                s.denoise = true;
                s.denoiseStrength = 30;
                s.loudnorm = true;
                s.targetLufs = -16;
                s.truePeak = -1.5;
                s.bassDb = 0; s.trebleDb = 0; s.surround = 0;
                s.gainDb = 0; s.tempo = 1.0;
                s.fadeIn = 0; s.fadeOut = 0;
                s.trimStart = 0; s.trimEnd = 0;
            }}),

        new Preset("music-hifi", "音乐高保真",
            "原汁原味，不动动态",
            Spec.Mode.AUDIO, new Applier() { public void apply(Spec s) {
                s.audioCodec = "libmp3lame";
                s.bitrateKbps = 320;
                s.vbrQuality = -1;
                s.sampleRate = 0;
                s.channels = 2;
                s.denoise = false;
                s.denoiseStrength = 30;
                s.loudnorm = false;
                s.targetLufs = -16;
                s.truePeak = -1.5;
                s.bassDb = 0; s.trebleDb = 0; s.surround = 0;
                s.gainDb = 0; s.tempo = 1.0;
                s.fadeIn = 0; s.fadeOut = 0;
                s.trimStart = 0; s.trimEnd = 0;
            }}),

        new Preset("audiobook", "有声书",
            "长章节省空间，通勤听够用",
            Spec.Mode.AUDIO, new Applier() { public void apply(Spec s) {
                s.audioCodec = "libmp3lame";
                s.bitrateKbps = 64;
                s.vbrQuality = -1;
                s.sampleRate = 22050;
                s.channels = 1;
                s.denoise = false;
                s.denoiseStrength = 30;
                s.loudnorm = true;
                s.targetLufs = -18;
                s.truePeak = -1.5;
                s.bassDb = 0; s.trebleDb = 0; s.surround = 0;
                s.gainDb = 0; s.tempo = 1.0;
                s.fadeIn = 0; s.fadeOut = 0;
                s.trimStart = 0; s.trimEnd = 0;
            }}),

        new Preset("ringtone", "手机铃声",
            "取前 30 秒，结尾自动淡出",
            Spec.Mode.AUDIO, new Applier() { public void apply(Spec s) {
                s.audioCodec = "libmp3lame";
                s.bitrateKbps = 128;
                s.vbrQuality = -1;
                s.sampleRate = 0;   // 0 = 跟随源
                s.channels = 2;
                s.denoise = false;
                s.denoiseStrength = 30;
                s.loudnorm = false;
                s.targetLufs = -16;
                s.truePeak = -1.5;
                s.bassDb = 0; s.trebleDb = 0; s.surround = 0;
                s.gainDb = 0; s.tempo = 1.0;
                s.fadeIn = 0;
                s.fadeOut = 1.0;
                s.trimStart = 0;
                s.trimEnd = 30;
            }}),

        new Preset("lossless-wav", "无损 WAV",
            "一点不压，无损",
            Spec.Mode.AUDIO, new Applier() { public void apply(Spec s) {
                s.audioCodec = "pcm_s16le";
                s.bitrateKbps = 0;
                s.vbrQuality = -1;
                s.sampleRate = 0;
                s.channels = 0;
                s.denoise = false;
                s.denoiseStrength = 30;
                s.loudnorm = false;
                s.targetLufs = -16;
                s.truePeak = -1.5;
                s.bassDb = 0; s.trebleDb = 0; s.surround = 0;
                s.gainDb = 0; s.tempo = 1.0;
                s.fadeIn = 0; s.fadeOut = 0;
                s.trimStart = 0; s.trimEnd = 0;
            }}),

        new Preset("video-mp4-1080p", "MP4 1080p",
            "1080p 高清，能直接发",
            Spec.Mode.VIDEO, new Applier() { public void apply(Spec s) {
                s.videoCodec = "libx264";
                s.crf = 23;
                s.preset = "medium";
                s.scaleHeight = 1080;
                s.fps = 0;
                s.audioCodec = "aac";
                s.bitrateKbps = 192;
                s.vbrQuality = -1;
                s.sampleRate = 0;
                s.channels = 0;
                s.denoise = false; s.loudnorm = false;
                s.bassDb = 0; s.trebleDb = 0; s.surround = 0;
                s.gainDb = 0;
                s.faststart = true;
            }}),

        new Preset("video-mp4-720p", "MP4 720p",
            "720p 省空间，发得出去",
            Spec.Mode.VIDEO, new Applier() { public void apply(Spec s) {
                s.videoCodec = "libx264";
                s.crf = 26;
                s.preset = "medium";
                s.scaleHeight = 720;
                s.fps = 0;
                s.audioCodec = "aac";
                s.bitrateKbps = 128;
                s.vbrQuality = -1;
                s.sampleRate = 0;
                s.channels = 0;
                s.denoise = false; s.loudnorm = false;
                s.bassDb = 0; s.trebleDb = 0; s.surround = 0;
                s.gainDb = 0;
                s.faststart = true;
            }}),

        new Preset("video-copy-remux", "视频原样封装",
            "不重编码，几秒完事，画质不掉",
            Spec.Mode.REMUX, new Applier() { public void apply(Spec s) {
                // REMUX 本身就是 -c copy，不能再写编码器：写了会被跨模式校验拦下来
                s.videoCodec = null;
                s.crf = -1;
                s.preset = null;
                s.scaleHeight = 0;
                s.fps = 0;
                s.audioCodec = null;
                s.bitrateKbps = 0;
                s.vbrQuality = -1;
                s.sampleRate = 0;
                s.channels = 0;
                s.denoise = false; s.loudnorm = false;
                s.bassDb = 0; s.trebleDb = 0; s.surround = 0;
                s.gainDb = 0;
                s.faststart = true;
            }}),

        new Preset("image-jpg", "JPG 图片",
            "画质够好，体积小",
            Spec.Mode.IMAGE, new Applier() { public void apply(Spec s) {
                s.imageCodec = "mjpeg";
                s.quality = 85;
                s.maxSide = 1920;
            }}),

        // WebP 编码器（libwebp）不在 ffmpeg-kit 8.1.9 的打包列表里 —— 我解包 AAR
        // 看过 res/raw 下的许可清单，没有 libwebp。WebP 只能读不能写，所以不提供输出。
        new Preset("image-png", "PNG 图片",
            "无损，适合截图和带透明的图",
            Spec.Mode.IMAGE, new Applier() { public void apply(Spec s) {
                s.imageCodec = "png";
                s.quality = 100;
                s.maxSide = 0;
            }})
    };

    /** 全部预设。 */
    public static List<Preset> all() {
        return new ArrayList<Preset>(Arrays.asList(ITEMS));
    }

    /** 按 id 找预设，找不到返回 null。 */
    public static Preset byId(String id) {
        for (Preset p : ITEMS) {
            if (p.id.equals(id)) return p;
        }
        return null;
    }
}
