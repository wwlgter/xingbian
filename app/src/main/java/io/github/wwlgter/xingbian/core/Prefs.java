package io.github.wwlgter.xingbian.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/** 所有可调参数集中在这里，设置页、转换页、任务队列都读同一份。 */
public final class Prefs {

    public static final String NAME = "xingbian";

    // 输出
    public static final String K_OUT_DIR = "outDir";
    public static final String K_OUT_TREE = "outTreeUri";
    public static final String K_OVERWRITE = "overwrite";
    public static final String K_PREFIX = "prefix";
    public static final String K_SUFFIX = "suffix";
    public static final String K_SAME_DIR = "sameDir";

    // 音频
    public static final String K_BITRATE = "bitrate";
    public static final String K_VBR = "vbrQuality";
    public static final String K_SRATE = "sampleRate";
    public static final String K_CHANNELS = "channels";
    public static final String K_LOUDNORM = "loudnorm";
    public static final String K_LUFS = "targetLufs";
    public static final String K_PEAK = "truePeak";
    public static final String K_DENOISE = "denoise";
    public static final String K_DENOISE_NR = "denoiseNr";
    public static final String K_BASS = "bassDb";
    public static final String K_TREBLE = "trebleDb";
    public static final String K_SURROUND = "surround";
    public static final String K_GAIN = "gainDb";
    public static final String K_TEMPO = "tempo";
    public static final String K_FADE_IN = "fadeIn";
    public static final String K_FADE_OUT = "fadeOut";

    // 视频
    public static final String K_VCODEC = "videoCodec";
    public static final String K_CRF = "crf";
    public static final String K_PRESET = "preset";
    public static final String K_SCALE_H = "scaleHeight";
    public static final String K_FPS = "fps";

    // 图片
    public static final String K_IMG_QUALITY = "imgQuality";
    public static final String K_IMG_MAXSIDE = "imgMaxSide";

    // 通用
    public static final String K_THREADS = "threads";
    public static final String K_STRIP_META = "stripMeta";
    public static final String K_FASTSTART = "faststart";
    public static final String K_HW = "hwAccel";
    public static final String K_AFTER = "afterDone";
    public static final String K_KEEP_AWAKE = "keepAwake";
    public static final String K_THEME = "theme";
    public static final String K_THEME_MODE = "themeMode";   // 0 跟随系统 1 暖白 2 石墨黑
    public static final String K_HOME_LAYOUT = "homeLayout"; // 首页模块顺序/显示 JSON
    public static final String K_SHOW_HIDDEN = "showHidden";
    public static final String K_HIDE_SMALL = "hideSmall";
    public static final String K_LAST_DIR = "lastDir";
    public static final String K_PRESET_ID = "presetId";

    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        sp = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public SharedPreferences raw() { return sp; }

    public String str(String k, String def) { return sp.getString(k, def); }
    public void put(String k, String v) { sp.edit().putString(k, v).apply(); }

    public int i(String k, int def) { return sp.getInt(k, def); }
    public void put(String k, int v) { sp.edit().putInt(k, v).apply(); }

    public long l(String k, long def) { return sp.getLong(k, def); }
    public void put(String k, long v) { sp.edit().putLong(k, v).apply(); }

    public float f(String k, float def) { return sp.getFloat(k, def); }
    public void put(String k, float v) { sp.edit().putFloat(k, v).apply(); }

    public boolean b(String k, boolean def) { return sp.getBoolean(k, def); }
    public void put(String k, boolean v) { sp.edit().putBoolean(k, v).apply(); }

    public Set<String> set(String k) {
        return new LinkedHashSet<>(sp.getStringSet(k, new HashSet<String>()));
    }
    public void put(String k, Set<String> v) { sp.edit().putStringSet(k, v).apply(); }

    // ---- 默认值 ----

    public String outDir() {
        String d = str(K_OUT_DIR, defaultOutDir());
        if (d == null || d.isEmpty()) d = defaultOutDir();
        return d;
    }

    public static String defaultOutDir() {
        return "/sdcard/Download/形变";
    }

    public int bitrate() { return i(K_BITRATE, 192); }
    public int vbr() { return i(K_VBR, -1); }
    public int sampleRate() { return i(K_SRATE, 0); }
    public int channels() { return i(K_CHANNELS, 0); }
    public boolean loudnorm() { return b(K_LOUDNORM, false); }
    public int lufs() { return i(K_LUFS, -16); }
    public double peak() { return Double.parseDouble(str(K_PEAK, "-1.5")); }
    public boolean denoise() { return b(K_DENOISE, false); }
    public int denoiseNr() { return i(K_DENOISE_NR, 12); }
    public int bass() { return i(K_BASS, 0); }
    public int treble() { return i(K_TREBLE, 0); }
    public int surround() { return i(K_SURROUND, 0); }
    public double gain() { return Double.parseDouble(str(K_GAIN, "0")); }
    public double tempo() { return Double.parseDouble(str(K_TEMPO, "1")); }
    public double fadeIn() { return Double.parseDouble(str(K_FADE_IN, "0")); }
    public double fadeOut() { return Double.parseDouble(str(K_FADE_OUT, "0")); }
    public String vCodec() { return str(K_VCODEC, "copy"); }
    public int crf() { return i(K_CRF, 23); }
    public String preset() { return str(K_PRESET, "veryfast"); }
    public int scaleHeight() { return i(K_SCALE_H, 0); }
    public int fps() { return i(K_FPS, 0); }
    public int imgQuality() { return i(K_IMG_QUALITY, 92); }
    public int imgMaxSide() { return i(K_IMG_MAXSIDE, 0); }
    public int threads() { return i(K_THREADS, 0); }
    public boolean stripMeta() { return b(K_STRIP_META, false); }
    public boolean faststart() { return b(K_FASTSTART, true); }
    public boolean hwAccel() { return b(K_HW, false); }
    public int afterDone() { return i(K_AFTER, 0); }
    public boolean keepAwake() { return b(K_KEEP_AWAKE, true); }
    public boolean showHidden() { return b(K_SHOW_HIDDEN, false); }
    public boolean hideSmall() { return b(K_HIDE_SMALL, true); }

    /** 输出目录可写就返回它，否则退回应用私有目录。 */
    public File resolvedOutDir(Context ctx) {
        String d = outDir();
        File f = new File(d);
        if (!f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.mkdirs();
        }
        if (f.isDirectory() && f.canWrite()) return f;
        File alt = new File(ctx.getExternalFilesDir(null), "output");
        if (!alt.exists()) {
            //noinspection ResultOfMethodCallIgnored
            alt.mkdirs();
        }
        return alt;
    }

    public void resetAudio() {
        sp.edit()
                .putInt(K_BITRATE, 192).putInt(K_VBR, -1).putInt(K_SRATE, 0).putInt(K_CHANNELS, 0)
                .putBoolean(K_LOUDNORM, false).putInt(K_LUFS, -16).putString(K_PEAK, "-1.5")
                .putBoolean(K_DENOISE, false).putInt(K_DENOISE_NR, 12)
                .putInt(K_BASS, 0).putInt(K_TREBLE, 0).putInt(K_SURROUND, 0)
                .putString(K_GAIN, "0").putString(K_TEMPO, "1")
                .putString(K_FADE_IN, "0").putString(K_FADE_OUT, "0")
                .apply();
    }

    public void resetAll() {
        sp.edit().clear().apply();
    }

    public static final String[] IMAGE_EXTS = {
            "jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "tif", "tiff", "dng", "avif"};
    public static final String[] AUDIO_EXTS = {
            "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "amr", "ape", "aiff", "aif",
            "mp2", "ac3", "dts", "mka", "caf", "mid", "midi"};
    public static final String[] VIDEO_EXTS = {
            "mp4", "mkv", "mov", "avi", "webm", "m4v", "3gp", "ts", "mts", "m2ts", "flv", "wmv",
            "rmvb", "rm", "vob", "mpg", "mpeg", "asf", "ogv", "f4v"};

    public static boolean isMedia(String ext) {
        return Arrays.asList(IMAGE_EXTS).contains(ext)
                || Arrays.asList(AUDIO_EXTS).contains(ext)
                || Arrays.asList(VIDEO_EXTS).contains(ext);
    }
}
