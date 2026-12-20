package io.github.wwlgter.xingbian.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 把 Spec 变成 ffmpeg 的参数数组。纯 Java，不碰 android.*。
 *
 * <p>产出的参数数组不含可执行文件名，交给 ffmpeg-kit 时前面补上 "ffmpeg" 即可；
 * 在 JVM 里测试时前面补 "/usr/bin/ffmpeg"。
 *
 * <p>所有验证都在这里做，非法组合抛 {@link IllegalArgumentException}（中文消息），
 * 不会等到 ffmpeg 跑一半才失败。
 */
public final class FfmpegArgs {

    private FfmpegArgs() {}

    /** 完整参数数组，不含可执行文件名。 */
    public static String[] build(Spec s) {
        if (s == null) throw new IllegalArgumentException("Spec 不能为 null");
        // 先在原始对象上验证（跨模式的非法组合要报出来），再在副本上清掉无关字段，
        // 这样 build() 不会改调用方手里的 Spec。
        validate(s);
        Spec n = s.copy();

        List<String> a = new ArrayList<String>();
        a.add("-hide_banner");
        a.add("-nostdin");
        a.add("-y");

        // 输入端裁剪必须在 -i 之前（快）
        if (n.trimStart > 0) {
            a.add("-ss");
            a.add(sec(n.trimStart));
        }
        if (n.trimEnd > 0) {
            a.add("-to");
            a.add(sec(n.trimEnd));
        }

        a.add("-i");
        a.add(n.input);

        switch (n.mode) {
            case AUDIO: buildAudio(n, a); break;
            case VIDEO: buildVideo(n, a); break;
            case IMAGE: buildImage(n, a); break;
            case REMUX: buildRemux(n, a); break;
            default: throw new IllegalArgumentException("未知模式：" + n.mode);
        }

        appendCommon(n, a);
        a.add(n.output);
        return a.toArray(new String[0]);
    }

    /** 给人看的一行命令：含 ffmpeg，按需加引号。 */
    public static String describe(Spec s) {
        String[] args = build(s);
        StringBuilder sb = new StringBuilder("ffmpeg");
        for (String arg : args) {
            sb.append(' ').append(quote(arg));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // AUDIO
    // ------------------------------------------------------------------
    private static void buildAudio(Spec s, List<String> a) {
        String codec = s.audioCodec;

        boolean hasSegments = s.segments != null && !s.segments.isEmpty();
        // 空间声场：用 filter_complex 走多轨；普通模式仍然是简单的 -af。
        boolean spatial = s.spatial != null && s.spatial.hasEnabledTaps() && !"copy".equals(codec);

        if (spatial || hasSegments) {
            buildFilterGraph(s, a, spatial, hasSegments);
            // 滤镜链模式下映射的是滤镜输出，视频（含封面）不带
            a.add("-vn");
        } else {
            // 末尾的 ? 让「没有音轨」时 ffmpeg 直接报 Output file does not contain any stream，
            // 而不是悄悄产出空文件。显式只挑音频流；目标容器能带封面时不加 -vn，否则照旧禁视频
            a.add("-map");
            a.add("0:a:0?");
            if (!coverWanted(s)) a.add("-vn");
        }

        if ("copy".equals(codec)) {
            a.add("-c:a");
            a.add("copy");
            if (!spatial && !hasSegments) addCover(s, a);
            return;
        }

        if (!spatial && !hasSegments) {
            List<String> filters = audioChainWithLoudnorm(s);
            if (!filters.isEmpty()) {
                a.add("-af");
                a.add(join(filters, ","));
            }
        }

        a.add("-c:a");
        a.add(codec);
        if ("libmp3lame".equals(codec)) {
            if (s.bitrateKbps > 0) {
                a.add("-b:a");
                a.add(s.bitrateKbps + "k");
            } else {
                int q = s.vbrQuality >= 0 ? s.vbrQuality : 2;
                a.add("-q:a");
                a.add(String.valueOf(q));
            }
            // LAME 的最高心理声学质量档（不影响码率），320k CBR 下也值得开
            a.add("-compression_level");
            a.add("0");
        } else if ("aac".equals(codec) || "libopus".equals(codec)) {
            int kbps = s.bitrateKbps > 0 ? s.bitrateKbps : ("aac".equals(codec) ? 128 : 96);
            a.add("-b:a");
            a.add(kbps + "k");
        } else if ("flac".equals(codec)) {
            a.add("-compression_level");
            a.add("8");
        }
        // flac 是无损，pcm_* 走 wav 容器，都不吃 -b:a

        if (s.sampleRate > 0) {
            a.add("-ar");
            a.add(String.valueOf(s.sampleRate));
        }
        if (s.channels > 0) {
            a.add("-ac");
            a.add(String.valueOf(s.channels));
        }
        if (!spatial && !hasSegments) addCover(s, a);
    }

    private static boolean coverWanted(Spec s) {
        if (s.info == null || s.info.coverStreamIndex < 0) return false;
        String ext = ext(s.output);
        // Ogg/Opus 不支持 attached_pic 流（强行映射会让封装失败）；其他容器可以
        return "mp3".equals(ext) || "m4a".equals(ext) || "mp4".equals(ext)
                || "flac".equals(ext);
    }

    /** 封面（attached_pic）只在音频模式、目标容器支持时按原样复制，不进主视频流。 */
    private static void addCover(Spec s, List<String> a) {
        if (!coverWanted(s)) return;
        a.add("-map");
        a.add("0:" + s.info.coverStreamIndex);
        a.add("-c:v");
        a.add("copy");
        a.add("-disposition:v:0");
        a.add("attached_pic");
    }

    // ------------------------------------------------------------------
    // AUDIO：片段拼接 + 空间声场（filter_complex）
    // ------------------------------------------------------------------

    /** 单个声源的运动角（度）关于时间 t（秒）的 ffmpeg 表达式。 */
    private static String motionAngleExpr(SpatialSpec.Tap t) {
        switch (t.motion) {
            case CW:
                return "(" + num(t.motionSpeed, 3) + ")*t";
            case CCW:
                return "-(" + num(t.motionSpeed, 3) + ")*t";
            case SWING_LR:
            case SWING_FB: {
                double period = t.motionPeriod > 0 ? t.motionPeriod : 4.0;
                double w = 2.0 * Math.PI / period;
                String phase = num(Math.toRadians(t.motionPhase), 6);
                String inner = num(w, 6) + "*t" + (phase.startsWith("-") ? phase : "+" + phase);
                if (t.motion == SpatialSpec.Motion.SWING_LR) {
                    return num(t.motionRange, 3) + "*sin(" + inner + ")";
                }
                // 前后摆：0 → 180 → 0（range=180 时正好从前到后）
                return num(t.motionRange / 2.0, 3) + "*(1-cos(" + inner + "))";
            }
            default:
                return "0";
        }
    }

    /**
     * segments：把源文件切成若干保留片段，按顺序拼起来（删段、复制段、换序）。
     * spatial：在拼接结果之上再走多轨 HRTF 声场。
     */
    private static void buildFilterGraph(Spec s, List<String> a, boolean spatial, boolean hasSegments) {
        int rate = effectiveRate(s);
        StringBuilder fc = new StringBuilder();

        // ---- 1. 先做片段拼接 ----
        String srcLabel = "0:a";
        if (hasSegments) {
            List<Segment> segs = s.segments;
            int n = segs.size();
            fc.append("[0:a]asplit=").append(n);
            for (int i = 0; i < n; i++) fc.append("[sg").append(i).append("]");
            fc.append(";");
            for (int i = 0; i < n; i++) {
                Segment seg = segs.get(i);
                fc.append("[sg").append(i).append("]atrim=start=").append(sec(seg.start))
                  .append(":end=").append(sec(seg.end))
                  .append(",asetpts=PTS-STARTPTS[st").append(i).append("];");
            }
            if (n == 1) {
                fc.append("[st0]anull[xsrc];");
            } else {
                for (int i = 0; i < n; i++) fc.append("[st").append(i).append("]");
                fc.append("concat=n=").append(n).append(":v=0:a=1[xsrc];");
            }
            srcLabel = "xsrc";
        }

        if (spatial) {
            // ---- 2a. 空间声场：前置链 + 多条声轨 + HRTF ----
            SpatialSpec sp = s.spatial;
            List<SpatialSpec.Tap> taps = sp.enabledTaps();

            boolean stereoMix = sp.stereoMix;
            boolean hrtf = sp.binaural && !stereoMix;
            List<HrtfBank.Entry> bank = hrtf ? HrtfBank.load(s.hrtfDir) : null;
            if (hrtf && (s.hrtfDir == null || bank == null || bank.isEmpty())) {
                throw new IllegalArgumentException("空间声场要 3D 双耳渲染，但找不到 HRTF 数据："
                        + (s.hrtfDir == null ? "(未指定 hrtfDir)" : s.hrtfDir + "/manifest.txt"));
            }

            int n = taps.size();
            // 前置滤镜链（去掉旧的 surround，空间声场自己负责声像）
            Spec pre = s.copy();
            pre.surround = 0;
            List<String> chain = audioFilterChain(pre);
            chain.add("aformat=channel_layouts=stereo");
            // 先把主音频和 HRIR 统一到同一采样率，否则卷积会用到错位的采样率
            chain.add(0, "aresample=" + rate);
            fc.append("[").append(srcLabel).append("]").append(join(chain, ",")).append("[sp_src];");

            fc.append("[sp_src]asplit=").append(n);
            for (int i = 0; i < n; i++) fc.append("[sp_t").append(i).append("]");
            fc.append(";");

            int irInput = 1; // 输入 0 是主音频，HRIR 从 1 开始
            String[] mixLabels = new String[n];
            for (int i = 0; i < n; i++) {
                SpatialSpec.Tap t = taps.get(i);
                String chExpr;
                if (t.channel == SpatialSpec.Channel.LEFT) chExpr = "c0";
                else if (t.channel == SpatialSpec.Channel.RIGHT) chExpr = "c1";
                else chExpr = "0.5*c0+0.5*c1";

                // 时间轴片段：把这条声轨的源流按片段裁开，各自放到时间轴 at 秒，再混合成一条
                String tapLabel = "sp_t" + i;
                if (t.clips != null && !t.clips.isEmpty()) {
                    int k = t.clips.size();
                    fc.append("[sp_t").append(i).append("]asplit=").append(k);
                    for (int j = 0; j < k; j++) fc.append("[sp_c").append(i).append("_").append(j).append("]");
                    fc.append(";");
                    for (int j = 0; j < k; j++) {
                        Clip c = t.clips.get(j);
                        fc.append("[sp_c").append(i).append("_").append(j).append("]")
                          .append("atrim=start=").append(sec(c.srcStart))
                          .append(":end=").append(sec(c.srcEnd))
                          .append(",asetpts=PTS-STARTPTS");
                        if (c.gainDb != 0) {
                            fc.append(",volume=").append(num(c.gainDb, 2)).append("dB");
                        }
                        if (c.fadeIn > 0) {
                            fc.append(",afade=t=in:st=0:d=").append(num(c.fadeIn, 3));
                        }
                        if (c.fadeOut > 0) {
                            double st = Math.max(0, (c.srcEnd - c.srcStart) - c.fadeOut);
                            fc.append(",afade=t=out:st=").append(num(st, 3))
                              .append(":d=").append(num(c.fadeOut, 3));
                        }
                        if (c.at > 0) {
                            fc.append(",adelay=").append(String.valueOf((long) Math.round(c.at * 1000.0))).append(":all=1");
                        }
                        fc.append("[sp_seg").append(i).append("_").append(j).append("];");
                    }
                    for (int j = 0; j < k; j++) fc.append("[sp_seg").append(i).append("_").append(j).append("]");
                    fc.append("amix=inputs=").append(k).append(":normalize=0[sp_tap").append(i).append("];");
                    tapLabel = "sp_tap" + i;
                }

                if (stereoMix) {
                    // 3D 关闭：普通立体声直通混音。BOTH 原样保留 L/R，不下混单声道、不套 HRTF。
                    StringBuilder sb = new StringBuilder();
                    sb.append("[").append(tapLabel).append("]");
                    if (t.channel == SpatialSpec.Channel.LEFT) sb.append("pan=stereo|c0=c0|c1=0*c0");
                    else if (t.channel == SpatialSpec.Channel.RIGHT) sb.append("pan=stereo|c0=0*c1|c1=c1");
                    else sb.append("anull");
                    if ((t.clips == null || t.clips.isEmpty()) && t.delayMs > 0) {
                        sb.append(",adelay=").append(t.delayMs).append(":all=1");
                    }
                    if (t.gainDb != 0) sb.append(",volume=").append(num(t.gainDb, 2)).append("dB");
                    sb.append("[sp_o").append(i).append("];");
                    fc.append(sb);
                    mixLabels[i] = "sp_o" + i;
                    continue;
                }

                // 取声道 →（非片段模式才用 delayMs）→ 音量
                StringBuilder tap = new StringBuilder();
                tap.append("pan=mono|c0=").append(chExpr);
                if ((t.clips == null || t.clips.isEmpty()) && t.delayMs > 0) {
                    tap.append(",adelay=").append(t.delayMs).append(":all=1");
                }
                if (t.gainDb != 0) tap.append(",volume=").append(num(t.gainDb, 2)).append("dB");

                if (sp.binaural) {
                    HrtfBank.Entry e = HrtfBank.nearest(bank, t.azimuth, t.elevation);
                    a.add("-i");
                    a.add(e.path);
                    // 单声道复制成双声道，再用 2 声道 HRIR 卷积 → 左右耳各一路
                    fc.append("[").append(tapLabel).append("]").append(tap)
                      .append(",pan=stereo|c0=c0|c1=c0[sp_d").append(i).append("];");
                    // HRIR 按能量归一（左右耳同一增益，ILD 不变），否则不同方位响度差 5~9 dB
                    fc.append("[").append(irInput).append(":a]volume=").append(num(e.unitGain, 4))
                      .append(",aresample=").append(rate)
                      .append("[sp_ir").append(i).append("];");
                    fc.append("[sp_d").append(i).append("][sp_ir").append(i).append("]afir=gtype=none[sp_o").append(i).append("];");
                    irInput++;
                } else {
                    // 普通等功率声像：只按左右分配音量
                    double x = Math.sin(Math.toRadians(t.azimuth)); // -1 左 .. +1 右
                    double gl = Math.sqrt(Math.max(0, (1 - x) / 2));
                    double gr = Math.sqrt(Math.max(0, (1 + x) / 2));
                    fc.append("[").append(tapLabel).append("]").append(tap)
                      .append(",pan=stereo|c0=").append(num(gl, 4)).append("*c0|c1=").append(num(gr, 4)).append("*c0[sp_o")
                      .append(i).append("];");
                }
                mixLabels[i] = "sp_o" + i;
                // 每个声源自己的运动（静态 HRIR 的声像旋转近似）；全局旋转在混音后另加
                if (t.motion != SpatialSpec.Motion.NONE) {
                    String deg = "(" + motionAngleExpr(t) + ")";
                    String rad = "(" + deg + ")*PI/180";
                    String expr = "val(0)*cos(" + rad + ")-val(1)*sin(" + rad + ")|"
                            + "val(0)*sin(" + rad + ")+val(1)*cos(" + rad + ")";
                    fc.append("[sp_o").append(i).append("]aeval='").append(expr)
                      .append("'[sp_m").append(i).append("];");
                    mixLabels[i] = "sp_m" + i;
                }
            }

            // 混在一起
            for (int i = 0; i < n; i++) fc.append("[").append(mixLabels[i]).append("]");
            // 多声源余量按「同一声道组里启用的声源数量」分档，只衰减不放大（与实时引擎同一公式）。
            // 旧版按增益能量算 1/sqrt(sum g²)：调任一声源的音量都会改变全局余量，
            // 听感上像「调一个全都跟着变」。按数量分档后，只有增删同声道声源才动整体余量。
            // 左/右声道分开计数：双耳环绕的 LEFT+RIGHT 是两路独立素材，不互相衰减。
            double headroom = 1.0;
            if (!stereoMix) {
                int leftN = 0, rightN = 0, bothN = 0;
                for (SpatialSpec.Tap t : taps) {
                    if (t.channel == SpatialSpec.Channel.LEFT) leftN++;
                    else if (t.channel == SpatialSpec.Channel.RIGHT) rightN++;
                    else bothN++;
                }
                int maxGroup = Math.max(leftN, Math.max(rightN, bothN));
                if (maxGroup <= 1) headroom = 1.0;
                else if (maxGroup <= 2) headroom = 0.71;
                else if (maxGroup <= 4) headroom = 0.5;
                else if (maxGroup <= 8) headroom = 0.35;
                else headroom = 0.25;
            }
            if (n == 1) {
                fc.append("anull[sp_mix];");
            } else {
                fc.append("amix=inputs=").append(n).append(":normalize=0[sp_mix];");
            }

            String cur = "sp_mix";
            if (!stereoMix && sp.rotationDegPerSec != 0) {
                double hz = sp.rotationDegPerSec / 360.0; // 每秒转几圈
                String f = num(hz, 6);
                String expr = "val(0)*cos(2*PI*" + f + "*t)-val(1)*sin(2*PI*" + f + "*t)|"
                        + "val(0)*sin(2*PI*" + f + "*t)+val(1)*cos(2*PI*" + f + "*t)";
                fc.append("[sp_mix]aeval='").append(expr).append("'[sp_rot];");
                cur = "sp_rot";
            }
            if (headroom < 0.9999) {
                fc.append("[").append(cur).append("]volume=").append(num(headroom, 4))
                  .append("[sp_hr];");
                cur = "sp_hr";
            }
            if (s.loudnorm) {
                // 响度归一必须在多轨混音之后，否则多声源叠加会把目标顶偏。
                // 两遍线性：只套静态增益（快、不压缩动态）；没有测量结果时退回单遍。
                Spec.LoudnessMeasurement m = s.loudness;
                if (m != null && m.linearOk) {
                    double g = s.targetLufs - m.inputI + m.targetOffset;
                    if (g != 0.0) {
                        fc.append("[").append(cur).append("]volume=").append(num(g, 2)).append("dB[sp_ln];");
                        cur = "sp_ln";
                    }
                } else {
                    fc.append("[").append(cur).append("]loudnorm=I=")
                      .append(num(s.targetLufs, 1)).append(":TP=").append(num(s.truePeak, 2))
                      .append(":LRA=11,aresample=").append(rate).append("[sp_ln];");
                    cur = "sp_ln";
                }
            }

            // 直通模式（3D 关）不能加限幅，否则样本会变（与原音频不一致）
            if (!stereoMix) {
                fc.append("[").append(cur).append("]alimiter=limit=0.95:level=0:latency=1[spout];");
            } else {
                fc.append("[").append(cur).append("]anull[spout];");
            }

            a.add("-filter_complex");
            a.add(fc.toString());
            a.add("-map");
            a.add("[spout]");
        } else {
            // ---- 2b. 只有片段拼接：拼完照常走滤镜链 ----
            List<String> chain = audioChainWithLoudnorm(s);
            if (chain.isEmpty()) chain.add("anull");
            fc.append("[").append(srcLabel).append("]").append(join(chain, ",")).append("[xout];");
            a.add("-filter_complex");
            a.add(fc.toString());
            a.add("-map");
            a.add("[xout]");
        }
    }

    /** 环绕补偿增益：抵掉加宽造成的单声道抵消（实测 -10.3 dB 那一档）。 */
    private static final String[] SURROUND_COMP = {"0", "5", "6", "3"};
    /** 环绕早期反射：外放唯一能听出空间感的依据。 */
    private static final String[] SURROUND_ECHO = {
            "",
            "aecho=0.8:0.86:19|37:0.20|0.14",
            "aecho=0.8:0.86:19|37|59:0.20|0.15|0.10",
            "aecho=0.8:0.86:19|37|59:0.22|0.16|0.11"
    };

    public static List<String> audioFilterChain(Spec s) {
        List<String> f = new ArrayList<String>();

        if (s.denoise) {
            // denoiseStrength 0..100 → afftdn 的 nr 1..97（afftdn 自己的取值范围）
            double nr = 1 + (clamp(s.denoiseStrength, 0, 100) / 100.0) * 96;
            f.add("afftdn=nr=" + num(nr, 1));
        }


        // ---- 环绕 / 空间感 ----
        // 放在响度归一之前：归一要看到真正的输出，否则补偿增益会把目标响度顶偏。
        if (s.surround != 0) {
            // haas / stereowiden / extrastereo 只认立体声，先把布局定死。
            f.add("aformat=channel_layouts=stereo");
            // 这三个滤镜都靠「左右已有的差异」工作：源是单声道或左右完全相同时
            // 它们什么都不做（实测相关系数仍是 1.000）。ASMR 素材多数正是这种，
            // 所以先叠 haas 造出时间差，再叠扩展滤镜。
            f.add("haas=level_in=1:level_out=0.7:side_gain=0.6:left_delay=20:right_delay=27");
            if (s.surround == 2) {
                f.add("aformat=channel_layouts=stereo");
                f.add("stereowiden=delay=15:feedback=0.2:crossfeed=0.2:drymix=0.8");
            } else if (s.surround == 3) {
                f.add("aformat=channel_layouts=stereo");
                f.add("extrastereo=m=2.0:c=1");
            }
            if (!s.loudnorm) {
                // 加宽会让左右在单声道下互相抵消，实测整段掉 10.3 dB。
                // 用户听到的会是「怎么变小声了」而不是「变宽了」，必须补回来。
                f.add("volume=" + SURROUND_COMP[s.surround] + "dB");
                f.add("alimiter=limit=0.95:level=0:latency=1");
            }
            // 早期反射。耳机靠左右差判断宽度，手机外放只有一只喇叭，
            // 只能靠残响——实测尾巴 -14 ~ -16 dB，外放也听得出「空间变大」。
            f.add(SURROUND_ECHO[s.surround]);
            f.add("aformat=channel_layouts=stereo");
        }

        if (s.bassDb != 0) {
            f.add("bass=g=" + s.bassDb);
        }
        if (s.trebleDb != 0) {
            f.add("treble=g=" + s.trebleDb);
        }


        if (s.gainDb != 0) {
            f.add("volume=" + num(s.gainDb, 2) + "dB");
        }

        if (s.tempo != 1.0) {
            f.add("atempo=" + num(s.tempo, 4));
        }

        if (s.fadeIn > 0) {
            f.add("afade=t=in:st=0:d=" + num(s.fadeIn, 3));
        }
        if (s.fadeOut > 0) {
            double st = fadeOutStart(s);
            if (st >= 0) {
                f.add("afade=t=out:st=" + num(st, 3) + ":d=" + num(s.fadeOut, 3));
            }
            // 拿不到时长就整条省略，不给错的时间
        }
        return f;
    }

    /**
     * 普通音频滤镜链 + 响度归一（放在所有电平/音色处理之后）。
     * loudnorm 是 192k 内部处理、动态模式按 192k 输出，必须在链尾把它收回来，
     * 否则 flac/pcm 会变成 192k、aac 变成 96k（实测 6.1.1 的行为）。
     */
    static List<String> audioChainWithLoudnorm(Spec s) {
        List<String> f = audioFilterChain(s);
        if (s.loudnorm) {
            Spec.LoudnessMeasurement m = s.loudness;
            if (m != null && m.linearOk) {
                // 两遍线性归一：只套静态增益，不压缩动态（比单遍 loudnorm 快很多）
                double g = s.targetLufs - m.inputI + m.targetOffset;
                if (g != 0.0) f.add("volume=" + num(g, 2) + "dB");
            } else {
                f.add("loudnorm=I=" + num(s.targetLufs, 1) + ":TP=" + num(s.truePeak, 2) + ":LRA=11");
                f.add("aresample=" + effectiveRate(s));
            }
        }
        return f;
    }

    /** 淡出起点 = 输出时长 − 淡出长度；拿不到时长返回 -1（调用方省略淡出）。 */
    private static double fadeOutStart(Spec s) {
        double total = outputDuration(s);
        if (total <= 0) return -1;
        double st = total - s.fadeOut;
        return st < 0 ? 0 : st;
    }

    /** 输出时长（秒）：裁剪后的长度，再按 tempo 缩放。 */
    private static double outputDuration(Spec s) {
        double d = 0;
        if (s.segments != null && !s.segments.isEmpty()) {
            // 片段拼接：输出时长 = 所有保留片段之和
            for (Segment seg : s.segments) d += seg.length();
        } else if (s.info != null && s.info.duration > 0) {
            d = s.info.duration;
        } else if (s.trimEnd > 0) {
            // 只有裁剪终点时，-to 本身就是一个精确的输出时长上界
            d = s.trimEnd;
        }
        if (d <= 0) return 0;
        if (s.trimEnd > 0 && s.trimEnd < d) d = s.trimEnd;
        if (s.trimStart > 0) d = d - s.trimStart;
        if (d <= 0) return 0;
        if (s.tempo > 0 && s.tempo != 1.0) d = d / s.tempo;
        return d;
    }
    /**
     * loudnorm 之后要把采样率收回到多少。
     * 用户显式指定了就用它；否则：有 MediaInfo 用输入采样率，没有就 48000。
     */
    private static int effectiveRate(Spec s) {
        if (s.sampleRate > 0) return s.sampleRate;
        if (s.info != null && s.info.sampleRate > 0) return s.info.sampleRate;
        return 48000;
    }

    // ------------------------------------------------------------------
    // VIDEO
    // ------------------------------------------------------------------
    private static void buildVideo(Spec s, List<String> a) {
        // 保留全部轨道；-dn 丢掉时间码这类数据流（它进不了 mkv，mp4 里也常无 tag）
        a.add("-map");
        a.add("0");
        a.add("-dn");
        String outExt = ext(s.output);
        if (isMp4Family(outExt)) {
            // MP4/MOV 装不下字体附件；MKV 里的 ttf 会让整个转换在封装阶段失败
            a.add("-map");
            a.add("-0:t");
        }

        boolean vcopy = "copy".equals(s.videoCodec);
        if (vcopy) {
            a.add("-c:v");
            a.add("copy");
        } else {
            List<String> vf = new ArrayList<String>();
            if (s.rotate == 90) vf.add("transpose=1");
            else if (s.rotate == 180) vf.add("hflip,vflip");
            else if (s.rotate == 270) vf.add("transpose=2");
            if (s.scaleHeight > 0) {
                vf.add("scale=-2:" + s.scaleHeight);
            }
            // 宽高是奇数时 x264/x265 会直接失败（实测 "height not divisible by 2"），
            // 需要 MediaInfo 才判断得了；没有 MediaInfo 就只能交给 ffmpeg 报错
            if (s.info != null && s.scaleHeight == 0
                    && oddAfterRotate(s.info.width, s.info.height, s.rotate)) {
                vf.add("scale=trunc(iw/2)*2:trunc(ih/2)*2");
            }
            // 所有 -vf 必须合成一条；以前这里会重复 add("-vf")，前一条被丢掉
            if (!vf.isEmpty()) {
                a.add("-vf");
                a.add(join(vf, ","));
            }
            a.add("-c:v");
            a.add(s.videoCodec);
            if ("libvpx-vp9".equals(s.videoCodec)) {
                // VP9 的恒定质量模式必须配 -b:v 0，否则 crf 不生效（实测两个文件一样大）
                if (s.crf >= 0) {
                    a.add("-b:v");
                    a.add("0");
                    a.add("-crf");
                    a.add(String.valueOf(s.crf));
                }
            } else if ("mpeg4".equals(s.videoCodec)) {
                // mpeg4 没有 crf（实测 -crf 完全无效），用 -q:v 1..31 表达质量
                int q = s.crf >= 0 ? clamp(1 + (s.crf * 30) / 51, 1, 31) : 5;
                a.add("-q:v");
                a.add(String.valueOf(q));
            } else {
                if (s.crf >= 0) {
                    a.add("-crf");
                    a.add(String.valueOf(s.crf));
                }
                if (s.preset != null) {
                    a.add("-preset");
                    a.add(s.preset);
                }
            }
            if (s.fps > 0) {
                a.add("-r");
                a.add(String.valueOf(s.fps));
            }
        }
        boolean hevcOut = "libx265".equals(s.videoCodec)
                || ("copy".equals(s.videoCodec) && s.info != null
                    && "hevc".equals(s.info.videoCodec));
        if (hevcOut && isMp4Family(outExt)) {
            // MP4 里 HEVC 默认写成 hev1，iOS/QuickTime/部分播放器不认；hvc1 才通用
            a.add("-tag:v");
            a.add("hvc1");
        }

        // 音频
        if (s.mute) {
            a.add("-an");
        } else if (s.audioCodec == null) {
            // 没指定音频编码器时默认 copy；此时任何滤镜都会被 ffmpeg 拒绝，
            // 与其悄悄丢掉，不如报错让 UI 知道
            if (s.loudnorm || s.denoise || s.bassDb != 0 || s.trebleDb != 0
                    || s.surround != 0 || s.gainDb != 0) {
                throw new IllegalArgumentException("VIDEO 模式配了音频滤镜（降噪/响度/低音/高音/环绕/增益），"
                        + "就必须指定 audioCodec（否则音轨只能 copy，带不了滤镜）");
            }
            a.add("-c:a");
            a.add("copy");
        } else if ("copy".equals(s.audioCodec)) {
            a.add("-c:a");
            a.add("copy");
        } else {
            Spec audioOnly = Spec.audio(s.input, s.output);
            audioOnly.audioCodec = s.audioCodec;
            audioOnly.bitrateKbps = s.bitrateKbps;
            audioOnly.vbrQuality = s.vbrQuality;
            audioOnly.sampleRate = s.sampleRate;
            audioOnly.channels = s.channels;
            audioOnly.loudnorm = s.loudnorm;
            audioOnly.targetLufs = s.targetLufs;
            audioOnly.truePeak = s.truePeak;
            audioOnly.loudness = s.loudness;
            audioOnly.denoise = s.denoise;
            audioOnly.denoiseStrength = s.denoiseStrength;
            audioOnly.bassDb = s.bassDb;
            audioOnly.trebleDb = s.trebleDb;
            audioOnly.surround = s.surround;
            audioOnly.gainDb = s.gainDb;
            audioOnly.info = s.info;
            List<String> filters = audioChainWithLoudnorm(audioOnly);
            if (!filters.isEmpty()) {
                a.add("-af");
                a.add(join(filters, ","));
            }
            a.add("-c:a");
            a.add(s.audioCodec);
            if ("libmp3lame".equals(s.audioCodec)) {
                if (s.bitrateKbps > 0) {
                    a.add("-b:a");
                    a.add(s.bitrateKbps + "k");
                } else {
                    a.add("-q:a");
                    a.add(String.valueOf(s.vbrQuality >= 0 ? s.vbrQuality : 2));
                }
            } else if ("aac".equals(s.audioCodec) || "libopus".equals(s.audioCodec)) {
                int kbps = s.bitrateKbps > 0 ? s.bitrateKbps : ("aac".equals(s.audioCodec) ? 128 : 96);
                a.add("-b:a");
                a.add(kbps + "k");
            }
            if (s.sampleRate > 0) {
                a.add("-ar");
                a.add(String.valueOf(s.sampleRate));
            }
            if (s.channels > 0) {
                a.add("-ac");
                a.add(String.valueOf(s.channels));
            }
        }

        // 字幕：mkv/源里常有 subrip，直接 copy 进 mp4 会失败（实测 rc=234），
        // 按容器转换；没有字幕流时 -c:s 是空操作（实测不报错）
        String ext = outExt;
        if ("mp4".equals(ext) || "m4v".equals(ext) || "mov".equals(ext)) {
            a.add("-c:s");
            a.add("mov_text");
        } else if ("webm".equals(ext)) {
            a.add("-c:s");
            a.add("webvtt");
        } else if ("ts".equals(ext) || "mpegts".equals(ext)) {
            a.add("-c:s");
            a.add("copy");
        }
    }

    // ------------------------------------------------------------------
    // IMAGE
    // ------------------------------------------------------------------
    private static void buildImage(Spec s, List<String> a) {
        a.add("-an");
        a.add("-map");
        a.add("0:v:0");
        a.add("-frames:v");
        a.add("1");

        if (s.maxSide > 0) {
            // 保持长宽比、最长边不超过 maxSide；不放大。
            // mjpeg/webp/gif 走 4:2:0，再把宽高取成偶数；png 不动比例。
            boolean even = !"png".equals(s.imageCodec);
            String k = "min(1\\," + s.maxSide + "/max(iw\\,ih))";
            String w = even
                    ? "max(2\\,trunc(iw*" + k + "/2)*2)"
                    : "max(1\\,trunc(iw*" + k + "))";
            String h = even
                    ? "max(2\\,trunc(ih*" + k + "/2)*2)"
                    : "max(1\\,trunc(ih*" + k + "))";
            a.add("-vf");
            a.add("scale=w=" + w + ":h=" + h);
        }

        a.add("-c:v");
        a.add(s.imageCodec);
        if ("mjpeg".equals(s.imageCodec)) {
            // mjpeg 的 -q:v 是 1(最好)..31(最差)，quality 100 → 1、1 → 31
            int q = clamp(32 - (s.quality * 31) / 100, 1, 31);
            a.add("-q:v");
            a.add(String.valueOf(q));
        } else if ("libwebp".equals(s.imageCodec)) {
            a.add("-q:v");
            a.add(String.valueOf(clamp(s.quality, 1, 100)));
        }
        // png / gif 没有质量参数
    }

    // ------------------------------------------------------------------
    // REMUX
    // ------------------------------------------------------------------
    private static void buildRemux(Spec s, List<String> a) {
        a.add("-map");
        a.add("0");
        a.add("-dn");
        String outExt = ext(s.output);
        if (isMp4Family(outExt)) {
            a.add("-map");
            a.add("-0:t");
        }
        a.add("-c");
        a.add("copy");
        if (isMp4Family(outExt) && s.info != null
                && "hevc".equals(s.info.videoCodec)) {
            a.add("-tag:v");
            a.add("hvc1");
        }
        // 字幕：纯 copy 进 mp4 会被 subrip 顶掉（实测 rc=234）
        String ext = outExt;
        if ("mp4".equals(ext) || "m4v".equals(ext) || "mov".equals(ext)) {
            a.add("-c:s");
            a.add("mov_text");
        } else if ("webm".equals(ext)) {
            a.add("-c:s");
            a.add("webvtt");
        }
    }

    // ------------------------------------------------------------------
    // 通用尾巴
    // ------------------------------------------------------------------
    private static void appendCommon(Spec s, List<String> a) {
        if (s.stripMetadata) {
            a.add("-map_metadata");
            a.add("-1");
        } else {
            // 明确保留源文件的标题/艺术家/专辑等元数据（切片、重编码时也不丢）
            a.add("-map_metadata");
            a.add("0");
        }
        if (s.title != null) {
            a.add("-metadata");
            a.add("title=" + s.title);
        }
        if (s.artist != null) {
            a.add("-metadata");
            a.add("artist=" + s.artist);
        }
        if (s.album != null) {
            a.add("-metadata");
            a.add("album=" + s.album);
        }
        if (s.threads > 0) {
            a.add("-threads");
            a.add(String.valueOf(s.threads));
        }
        String ext = ext(s.output);
        // 规格：只有输出是 mp4/m4a 且 faststart 为真才加
        if (s.faststart && ("mp4".equals(ext) || "m4a".equals(ext))) {
            a.add("-movflags");
            a.add("+faststart");
        }
    }

    /** 旋转 90/270 会交换宽高，判断输出是否还是奇数。 */
    private static boolean oddAfterRotate(int w, int h, int rotate) {
        if (rotate == 90 || rotate == 270) {
            int t = w; w = h; h = t;
        }
        return (w % 2 != 0) || (h % 2 != 0);
    }

    private static boolean isMp4Family(String ext) {
        return "mp4".equals(ext) || "m4v".equals(ext) || "mov".equals(ext);
    }

    // ------------------------------------------------------------------
    // 验证
    // ------------------------------------------------------------------
    static void validate(Spec s) {
        if (s.mode == null) throw new IllegalArgumentException("Spec.mode 没设置");
        if (isEmpty(s.input)) throw new IllegalArgumentException("输入路径为空");
        if (isEmpty(s.output)) throw new IllegalArgumentException("输出路径为空");
        if (s.input.equals(s.output)) throw new IllegalArgumentException("输出路径不能和输入相同");
        if (s.threads < 0) throw new IllegalArgumentException("threads 不能为负数：" + s.threads);

        switch (s.mode) {
            case AUDIO: validateAudio(s); break;
            case VIDEO: validateVideo(s); break;
            case IMAGE: validateImage(s); break;
            case REMUX: validateRemux(s); break;
            default: break;
        }
        validateContainer(s);

        // 跨模式的非法组合：mode 之外的东西不能乱配
        if (s.mode != Spec.Mode.AUDIO && s.mode != Spec.Mode.VIDEO) {
            if (s.audioCodec != null) {
                throw new IllegalArgumentException(s.mode + " 模式不能配音频编码器 audioCodec=" + s.audioCodec);
            }
            if (s.bitrateKbps != 0 || s.vbrQuality != -1) {
                throw new IllegalArgumentException(s.mode + " 模式不能配码率或 VBR 质量");
            }
            if (s.sampleRate != 0 || s.channels != 0) {
                throw new IllegalArgumentException(s.mode + " 模式不能配采样率或声道数");
            }
            if (s.loudnorm || s.denoise) {
                throw new IllegalArgumentException(s.mode + " 模式不能配响度归一或降噪");
            }
            if (s.bassDb != 0 || s.trebleDb != 0) {
                throw new IllegalArgumentException(s.mode + " 模式不能配低音或高音");
            }
            if (s.surround != 0) {
                throw new IllegalArgumentException(s.mode + " 模式不能配环绕效果");
            }
            if (s.fadeIn != 0 || s.fadeOut != 0) {
                throw new IllegalArgumentException(s.mode + " 模式不能配淡入淡出");
            }
            if (s.gainDb != 0) {
                throw new IllegalArgumentException(s.mode + " 模式不能配增益");
            }
            if (s.tempo != 1.0) {
                throw new IllegalArgumentException(s.mode + " 模式不能配变速");
            }
            if (s.trimStart != 0 || s.trimEnd != 0) {
                throw new IllegalArgumentException(s.mode + " 模式不能配裁剪");
            }
        }
        if (s.mode != Spec.Mode.AUDIO && s.spatial != null) {
            throw new IllegalArgumentException(s.mode + " 模式不能配空间声场");
        }
        if (s.mode != Spec.Mode.VIDEO) {
            if (s.videoCodec != null) {
                throw new IllegalArgumentException(s.mode + " 模式不能配视频编码器 videoCodec=" + s.videoCodec);
            }
            if (s.crf != -1) {
                throw new IllegalArgumentException(s.mode + " 模式不能配 crf");
            }
            if (s.preset != null) {
                throw new IllegalArgumentException(s.mode + " 模式不能配 preset");
            }
            if (s.scaleHeight != 0 || s.fps != 0) {
                throw new IllegalArgumentException(s.mode + " 模式不能配分辨率或帧率");
            }
        }
        if (s.mode != Spec.Mode.IMAGE) {
            if (s.imageCodec != null) {
                throw new IllegalArgumentException(s.mode + " 模式不能配图片编码器 imageCodec=" + s.imageCodec);
            }
            if (s.maxSide != 0) {
                throw new IllegalArgumentException(s.mode + " 模式不能配 maxSide");
            }
        }
    }

    private static void validateAudio(Spec s) {
        if (isEmpty(s.audioCodec)) {
            throw new IllegalArgumentException("AUDIO 模式必须指定 audioCodec");
        }
        if (s.info != null && !s.info.hasAudio) {
            throw new IllegalArgumentException("这个文件没有音轨，不能转换音频");
        }
        if (!AUDIO_CODECS.contains(s.audioCodec)) {
            throw new IllegalArgumentException("不支持的音频编码器：" + s.audioCodec
                    + "（可选 " + join(AUDIO_CODECS, " / ") + "）");
        }
        if (s.bitrateKbps < 0) {
            throw new IllegalArgumentException("码率不能为负数：" + s.bitrateKbps);
        }
        if (s.vbrQuality < -1 || s.vbrQuality > 9) {
            throw new IllegalArgumentException("mp3 VBR 质量必须在 0..9 之间（-1 表示不用 VBR），现在是 " + s.vbrQuality);
        }
        if (s.vbrQuality >= 0 && !"libmp3lame".equals(s.audioCodec)) {
            throw new IllegalArgumentException("vbrQuality 只对 libmp3lame 有效，" + s.audioCodec + " 不支持");
        }
        if (s.vbrQuality >= 0 && s.bitrateKbps > 0) {
            throw new IllegalArgumentException("bitrateKbps 和 vbrQuality 不能同时设置");
        }
        if (s.sampleRate < 0) {
            throw new IllegalArgumentException("采样率不能为负数：" + s.sampleRate);
        }
        if (s.sampleRate > 0) {
            if ("libopus".equals(s.audioCodec) && !OPUS_RATES.contains(Integer.valueOf(s.sampleRate))) {
                throw new IllegalArgumentException("opus 只支持 48000/24000/16000/12000/8000 采样率，不能是 "
                        + s.sampleRate + "（ffmpeg 会直接报错）");
            }
            if ("libmp3lame".equals(s.audioCodec) && !MP3_RATES.contains(Integer.valueOf(s.sampleRate))) {
                throw new IllegalArgumentException("mp3 只支持 "
                        + joinInts(MP3_RATES) + " 采样率，不能是 " + s.sampleRate + "（ffmpeg 会直接报错）");
            }
            if ("aac".equals(s.audioCodec) && !AAC_RATES.contains(Integer.valueOf(s.sampleRate))) {
                throw new IllegalArgumentException("aac 只支持 "
                        + joinInts(AAC_RATES) + " 采样率，不能是 " + s.sampleRate + "（ffmpeg 会直接报错）");
            }
        }
        if (s.channels != 0 && s.channels != 1 && s.channels != 2) {
            throw new IllegalArgumentException("声道数只能是 0（保持）/1（单声道）/2（立体声），现在是 " + s.channels);
        }
        if ("flac".equals(s.audioCodec) && s.bitrateKbps > 0) {
            throw new IllegalArgumentException("flac 是无损编码，不能设码率（现在 bitrateKbps=" + s.bitrateKbps + "）");
        }
        if (s.audioCodec != null && s.audioCodec.startsWith("pcm_") && s.bitrateKbps > 0) {
            throw new IllegalArgumentException(s.audioCodec + " 是无损编码，不能设码率（现在 bitrateKbps=" + s.bitrateKbps + "）");
        }
        validateBitrate(s);
        if ("copy".equals(s.audioCodec)) {
            requireNoAudioFilter(s, "copy");
        }
        if (s.segments != null && !s.segments.isEmpty()) {
            if ("copy".equals(s.audioCodec)) {
                throw new IllegalArgumentException("片段拼接需要重新编码，不能 audioCodec=copy");
            }
            if (s.trimStart != 0 || s.trimEnd != 0) {
                throw new IllegalArgumentException("segments 与 trimStart/trimEnd 不能同时用");
            }
            if (s.segments.size() > 500) {
                throw new IllegalArgumentException("片段太多（" + s.segments.size() + "），最多 500 段");
            }
            for (Segment seg : s.segments) {
                if (!(seg.start >= 0) || !(seg.end > seg.start)) {
                    throw new IllegalArgumentException("片段时间不合法：" + seg.start + ".." + seg.end);
                }
                if (s.info != null && s.info.duration > 0 && seg.end > s.info.duration + 0.05) {
                    throw new IllegalArgumentException("片段超出音频长度：" + seg.end + " > " + s.info.duration);
                }
            }
        }
        if (s.spatial != null) {
            if (!s.spatial.hasEnabledTaps()) {
                throw new IllegalArgumentException("空间声场里没有启用的声轨");
            }
            for (SpatialSpec.Tap tap : s.spatial.enabledTaps()) {
                if (tap.gainDb < -60 || tap.gainDb > 12) {
                    throw new IllegalArgumentException("声源音量必须在 -60..+12 dB 之间，现在是 " + tap.gainDb);
                }
                if (tap.clips == null) continue;
                if (tap.clips.isEmpty()) {
                    throw new IllegalArgumentException("声轨的片段列表是空的");
                }
                if (tap.clips.size() > 64) {
                    throw new IllegalArgumentException("每轨最多 64 个片段（实时引擎的上限），现在有 "
                            + tap.clips.size());
                }
                for (Clip c : tap.clips) {
                    if (!(c.srcStart >= 0) || !(c.srcEnd > c.srcStart)) {
                        throw new IllegalArgumentException("片段时间不合法：" + c.srcStart + ".." + c.srcEnd);
                    }
                    if (c.at < 0) {
                        throw new IllegalArgumentException("片段时间轴位置不能为负：" + c.at);
                    }
                    if (s.info != null && s.info.duration > 0 && c.srcEnd > s.info.duration + 0.05) {
                        throw new IllegalArgumentException("片段超出音频长度：" + c.srcEnd + " > " + s.info.duration);
                    }
                    if (c.gainDb < -60 || c.gainDb > 12) {
                        throw new IllegalArgumentException("片段音量必须在 -60..+12 dB 之间，现在是 " + c.gainDb);
                    }
                    if (c.fadeIn < 0 || c.fadeOut < 0) {
                        throw new IllegalArgumentException("片段淡入淡出不能是负数");
                    }
                    if (c.fadeIn + c.fadeOut > (c.srcEnd - c.srcStart) + 1e-6) {
                        throw new IllegalArgumentException("片段淡入+淡出超过片段长度："
                                + c.fadeIn + "+" + c.fadeOut + " > " + (c.srcEnd - c.srcStart));
                    }
                }
            }
            if (s.spatial.taps.size() > 24) {
                throw new IllegalArgumentException("声轨最多 24 条，现在有 " + s.spatial.taps.size());
            }
            if ("copy".equals(s.audioCodec)) {
                throw new IllegalArgumentException("空间声场需要重新编码，不能 audioCodec=copy");
            }
            if (s.channels == 1) {
                throw new IllegalArgumentException("空间声场输出必须是立体声，不能改成单声道");
            }
            if (s.spatial.binaural && isEmpty(s.hrtfDir)) {
                throw new IllegalArgumentException("双耳 3D 需要 hrtfDir（HRIR 资源目录）");
            }
        }
        if (s.loudnorm) {
            if (s.targetLufs > -5 || s.targetLufs < -70) {
                throw new IllegalArgumentException("目标响度必须在 -70..-5 LUFS 之间，现在是 " + s.targetLufs);
            }
            if (s.truePeak > 0 || s.truePeak < -9) {
                throw new IllegalArgumentException("真峰值必须在 -9..0 dBTP 之间，现在是 " + s.truePeak);
            }
        }
        if (s.denoise && (s.denoiseStrength < 0 || s.denoiseStrength > 100)) {
            throw new IllegalArgumentException("降噪强度必须在 0..100 之间，现在是 " + s.denoiseStrength);
        }
        if (s.bassDb < -12 || s.bassDb > 12) {
            throw new IllegalArgumentException("低音增益必须在 -12..+12 dB 之间，现在是 " + s.bassDb);
        }
        if (s.trebleDb < -12 || s.trebleDb > 12) {
            throw new IllegalArgumentException("高音增益必须在 -12..+12 dB 之间，现在是 " + s.trebleDb);
        }
        if (s.surround < 0 || s.surround > 3) {
            throw new IllegalArgumentException("环绕模式只能是 0（关）/1（haas）/2（stereowiden）/3（extrastereo），现在是 " + s.surround);
        }
        if (s.fadeIn < 0 || s.fadeOut < 0) {
            throw new IllegalArgumentException("淡入淡出时长不能为负数");
        }
        if (s.tempo < 0.5 || s.tempo > 2.0) {
            throw new IllegalArgumentException("变速必须在 0.5..2.0 之间，现在是 " + s.tempo);
        }
        if (s.trimStart < 0 || s.trimEnd < 0) {
            throw new IllegalArgumentException("裁剪时间不能为负数");
        }
        if (s.trimEnd > 0 && s.trimEnd <= s.trimStart) {
            throw new IllegalArgumentException("裁剪终点必须大于起点（起点 " + s.trimStart + "s，终点 " + s.trimEnd + "s）");
        }
    }

    /** copy 不能带任何滤镜，也不能带 -ar/-ac。 */
    private static void requireNoAudioFilter(Spec s, String what) {
        if (s.loudnorm || s.denoise || s.bassDb != 0 || s.trebleDb != 0
                || s.surround != 0 || s.gainDb != 0 || s.tempo != 1.0
                || s.fadeIn != 0 || s.fadeOut != 0) {
            throw new IllegalArgumentException("音频 " + what + " 时不能配任何滤镜参数（降噪/响度/低音/高音/环绕/增益/变速/淡入淡出）");
        }
        if (s.sampleRate != 0 || s.channels != 0) {
            throw new IllegalArgumentException("音频 " + what + " 时不能改采样率或声道数");
        }
        if (s.bitrateKbps != 0 || s.vbrQuality != -1) {
            throw new IllegalArgumentException("音频 " + what + " 时不能设码率");
        }
    }

    private static void validateVideo(Spec s) {
        if (isEmpty(s.videoCodec)) {
            throw new IllegalArgumentException("VIDEO 模式必须指定 videoCodec");
        }
        if (!VIDEO_CODECS.contains(s.videoCodec)) {
            throw new IllegalArgumentException("不支持的视频编码器：" + s.videoCodec
                    + "（可选 " + join(VIDEO_CODECS, " / ") + "）");
        }
        if (s.crf < -1) {
            throw new IllegalArgumentException("crf 不能小于 -1（-1 表示不设），现在是 " + s.crf);
        }
        if (s.scaleHeight < 0) {
            throw new IllegalArgumentException("scaleHeight 不能为负数：" + s.scaleHeight);
        }
        if (s.scaleHeight > 0 && (s.scaleHeight % 2) != 0) {
            throw new IllegalArgumentException("scaleHeight 必须是偶数（x264/x265 要求宽高都能被 2 整除），现在是 " + s.scaleHeight);
        }
        if (s.fps < 0) {
            throw new IllegalArgumentException("帧率不能为负数：" + s.fps);
        }
        if (s.rotate != 0 && s.rotate != 90 && s.rotate != 180 && s.rotate != 270) {
            throw new IllegalArgumentException("旋转只能是 0/90/180/270 度，现在是 " + s.rotate);
        }
        if (s.trimStart < 0 || s.trimEnd < 0) {
            throw new IllegalArgumentException("裁剪时间不能为负数");
        }
        if (s.trimEnd > 0 && s.trimEnd <= s.trimStart) {
            throw new IllegalArgumentException("裁剪终点必须晚于起点（现在是 " + s.trimStart + " → " + s.trimEnd + "）");
        }
        if ("copy".equals(s.videoCodec)) {
            if (s.crf != -1) throw new IllegalArgumentException("视频 copy 时不能设 crf");
            if (s.preset != null) throw new IllegalArgumentException("视频 copy 时不能设 preset");
            if (s.scaleHeight != 0) throw new IllegalArgumentException("视频 copy 时不能缩放（scaleHeight=" + s.scaleHeight + "）");
            if (s.rotate != 0) throw new IllegalArgumentException("视频 copy 时不能旋转（rotate=" + s.rotate + "）");
            if (s.fps != 0) throw new IllegalArgumentException("视频 copy 时不能改帧率（fps=" + s.fps + "）");
        } else if (s.preset != null) {
            if ("mpeg4".equals(s.videoCodec)) {
                throw new IllegalArgumentException("mpeg4 没有 preset（实测 -preset 对输出没有任何影响），请改用 crf");
            }
            if ("libvpx-vp9".equals(s.videoCodec)) {
                throw new IllegalArgumentException("libvpx-vp9 没有 x264 那种 preset，它用的是 -deadline/-cpu-used；请不要填 preset");
            }
        }
        if (s.mute && s.audioCodec != null) {
            throw new IllegalArgumentException("静音（mute）时不能再指定音频编码器 audioCodec=" + s.audioCodec);
        }
        if (s.audioCodec != null) {
            if (!AUDIO_CODECS.contains(s.audioCodec)) {
                throw new IllegalArgumentException("不支持的音频编码器：" + s.audioCodec);
            }
            if ("flac".equals(s.audioCodec) && s.bitrateKbps > 0) {
                throw new IllegalArgumentException("flac 是无损编码，不能设码率");
            }
            if ("pcm_s16le".equals(s.audioCodec) && s.bitrateKbps > 0) {
                throw new IllegalArgumentException("pcm_s16le 是无损编码，不能设码率");
            }
            if ("libopus".equals(s.audioCodec) && s.sampleRate > 0
                    && !OPUS_RATES.contains(Integer.valueOf(s.sampleRate))) {
                throw new IllegalArgumentException("opus 只支持 48000/24000/16000/12000/8000 采样率，不能是 " + s.sampleRate);
            }
            validateBitrate(s);
            if ("copy".equals(s.audioCodec)) {
                requireNoAudioFilter(s, "copy");
            }
            if (s.tempo != 1.0) {
                throw new IllegalArgumentException("VIDEO 模式不能配变速");
            }
            if (s.fadeIn != 0 || s.fadeOut != 0) {
                throw new IllegalArgumentException("VIDEO 模式不能配淡入淡出");
            }
        }
    }

    private static void validateImage(Spec s) {
        if (isEmpty(s.imageCodec)) {
            throw new IllegalArgumentException("IMAGE 模式必须指定 imageCodec");
        }
        if (!IMAGE_CODECS.contains(s.imageCodec)) {
            throw new IllegalArgumentException("不支持的图片编码器：" + s.imageCodec
                    + "（可选 " + join(IMAGE_CODECS, " / ") + "）");
        }
        if (s.quality < 1 || s.quality > 100) {
            throw new IllegalArgumentException("图片质量必须在 1..100 之间，现在是 " + s.quality);
        }
        if (s.maxSide < 0) {
            throw new IllegalArgumentException("maxSide 不能为负数：" + s.maxSide);
        }
    }

    private static void validateRemux(Spec s) {
        // REMUX 就是 -c copy，任何重编码参数都不该出现（validate() 的跨模式检查已经拦掉）
    }

    /**
     * 输出容器能不能装下这个编码器。
     * 实测 6.1.1：opus 进 .m4a、flac 进 .m4a、mp3 进 .m4a、subrip 进 .mp4、vp9 进 .mov
     * 全是 ffmpeg 跑一半才失败，这里提前拦。
     */
    private static void validateContainer(Spec s) {
        String ext = ext(s.output);
        if (ext.length() == 0) {
            throw new IllegalArgumentException("输出路径没有扩展名，ffmpeg 无法判断容器：" + s.output);
        }
        if (s.mode == Spec.Mode.AUDIO || s.mode == Spec.Mode.VIDEO) {
            // webm 先判：它只收 opus 音轨，消息要说清「换成 opus」，而不是笼统的容器不支持
            if ("webm".equals(ext) && s.audioCodec != null && !"copy".equals(s.audioCodec)
                    && !"libopus".equals(s.audioCodec)) {
                throw new IllegalArgumentException("webm 只收 opus 音轨（实测 aac/mp3/flac/pcm 都会失败），"
                        + "现在 audioCodec=" + s.audioCodec + "，请改成 libopus");
            }
            // webm 连 copy 也挑：源是 aac/h264 时 -c:a copy / -c:v copy 一样在封装阶段失败。
            // 只有给了 MediaInfo 才判断得出，所以这里只在 info 有值时拦。
            if ("webm".equals(ext) && s.info != null) {
                if ("copy".equals(s.audioCodec) && s.info.hasAudio
                        && !"opus".equals(s.info.audioCodec) && !"vorbis".equals(s.info.audioCodec)) {
                    throw new IllegalArgumentException("webm 不能直接复制 " + s.info.audioCodec
                            + " 音轨（实测封装阶段失败），请把 audioCodec 改成 libopus");
                }
                if ("copy".equals(s.videoCodec) && s.info.hasVideo
                        && !"vp9".equals(s.info.videoCodec) && !"vp8".equals(s.info.videoCodec)
                        && !"av1".equals(s.info.videoCodec)) {
                    throw new IllegalArgumentException("webm 不能直接复制 " + s.info.videoCodec
                            + " 视频轨（实测封装阶段失败），请把 videoCodec 改成 libvpx-vp9");
                }
            }
            String ac = s.audioCodec;
            if (ac != null && !"copy".equals(ac)) {
                List<String> ok = AUDIO_CONTAINERS.get(ac);
                if (ok != null && !ok.contains(ext)) {
                    throw new IllegalArgumentException(ac + " 不能写进 ." + ext + " 容器（实测 ffmpeg 会失败），"
                            + "请改成 ." + join(ok, " / ."));
                }
            }
        }
        if (s.mode == Spec.Mode.VIDEO) {
            String vc = s.videoCodec;
            if (vc != null && !"copy".equals(vc)) {
                List<String> ok = VIDEO_CONTAINERS.get(vc);
                if (ok != null && !ok.contains(ext)) {
                    throw new IllegalArgumentException(vc + " 不能写进 ." + ext + " 容器（实测 ffmpeg 会失败或产出垃圾），"
                            + "请改成 ." + join(ok, " / ."));
                }
            }
        }
        if (s.mode == Spec.Mode.IMAGE) {
            List<String> ok = IMAGE_CONTAINERS.get(s.imageCodec);
            if (ok != null && !ok.contains(ext)) {
                throw new IllegalArgumentException(s.imageCodec + " 不能写进 ." + ext + " 容器（实测 ffmpeg 会失败），"
                        + "请改成 ." + join(ok, " / ."));
            }
        }
    }

    /** mp3 的码率表按 MPEG 层分；实测请求不存在的码率会被 libmp3lame 悄悄降到邻近值。 */
    private static void validateBitrate(Spec s) {
        if (s.bitrateKbps <= 0) return;
        if ("libopus".equals(s.audioCodec)) {
            if (s.bitrateKbps > 512) {
                throw new IllegalArgumentException("opus 码率上限是 512k（实测 513k 直接报错），现在是 " + s.bitrateKbps + "k");
            }
            return;
        }
        if (!"libmp3lame".equals(s.audioCodec)) return;

        int rate = s.sampleRate > 0 ? s.sampleRate
                : (s.info != null && s.info.sampleRate > 0 ? s.info.sampleRate : 0);
        if (rate <= 0) return; // 不知道 MPEG 层就无从判断，交给 ffmpeg

        List<Integer> table;
        String layer;
        if (rate >= 32000) { table = MP3_BR_MPEG1; layer = "MPEG1（" + rate + "Hz）"; }
        else if (rate >= 16000) { table = MP3_BR_MPEG2; layer = "MPEG2（" + rate + "Hz）"; }
        else { table = MP3_BR_MPEG25; layer = "MPEG2.5（" + rate + "Hz）"; }

        if (!table.contains(Integer.valueOf(s.bitrateKbps))) {
            throw new IllegalArgumentException("mp3 在 " + layer + " 下没有 " + s.bitrateKbps + "k 这个码率，"
                    + "ffmpeg 会悄悄降到邻近值；可选 " + joinInts(table) + "（k）");
        }
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------
    static final List<String> AUDIO_CODECS = Arrays.asList(
            "libmp3lame", "aac", "flac", "libopus", "pcm_s16le", "pcm_s24le", "pcm_s32le", "copy");
    static final List<String> VIDEO_CODECS = Arrays.asList(
            "copy", "libx264", "libx265", "libvpx-vp9", "mpeg4");
    static final List<String> IMAGE_CODECS = Arrays.asList(
            "mjpeg", "png", "libwebp", "gif");

    static final List<Integer> OPUS_RATES = Arrays.asList(48000, 24000, 16000, 12000, 8000);
    // 实测 libmp3lame 6.1.1：64000/88200/96000 直接报错
    static final List<Integer> MP3_RATES = Arrays.asList(
            8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000);
    // 实测 aac 6.1.1：192000 直接报错
    static final List<Integer> AAC_RATES = Arrays.asList(
            7350, 8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000, 64000, 88200, 96000);

    // 实测 mp3 码率表：请求表外的值会被 libmp3lame 悄悄降档
    static final List<Integer> MP3_BR_MPEG1 = Arrays.asList(
            32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320);
    static final List<Integer> MP3_BR_MPEG2 = Arrays.asList(
            8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160);
    static final List<Integer> MP3_BR_MPEG25 = Arrays.asList(
            8, 16, 24, 32, 40, 48, 56, 64);

    // 实测（6.1.1）编码器 × 容器可行组合：只收「能封装且能完整解码无报错」的组合。
    // 像 flac→.ts、pcm→.ts、vp9→.ts 这种 ffmpeg 肯写但解出来是 bin_data 的，一律不放。
    private static final Map<String, List<String>> AUDIO_CONTAINERS = new LinkedHashMap<String, List<String>>();
    private static final Map<String, List<String>> VIDEO_CONTAINERS = new LinkedHashMap<String, List<String>>();
    private static final Map<String, List<String>> IMAGE_CONTAINERS = new LinkedHashMap<String, List<String>>();
    static {
        AUDIO_CONTAINERS.put("libmp3lame", Arrays.asList("mp3", "mp4", "mkv", "mka", "wav", "mov", "avi", "ts"));
        // aac 不放 .wav：实测能封装但解码报 "channel element is not allocated"，是个坏文件
        AUDIO_CONTAINERS.put("aac", Arrays.asList("m4a", "aac", "mp4", "m4v", "mkv", "mka", "mov", "avi", "ts"));
        AUDIO_CONTAINERS.put("flac", Arrays.asList("flac", "mp4", "mkv", "mka", "wav", "opus", "ogg", "avi"));
        AUDIO_CONTAINERS.put("libopus", Arrays.asList("opus", "ogg", "webm", "mp4", "mkv", "mka", "ts"));
        AUDIO_CONTAINERS.put("pcm_s16le", Arrays.asList("wav", "mp4", "mkv", "mka", "mov", "avi"));

        VIDEO_CONTAINERS.put("libx264", Arrays.asList("mp4", "m4v", "mkv", "mov", "ts", "avi"));
        VIDEO_CONTAINERS.put("libx265", Arrays.asList("mp4", "mkv", "mov", "ts"));
        VIDEO_CONTAINERS.put("libvpx-vp9", Arrays.asList("webm", "mp4", "mkv", "avi"));
        VIDEO_CONTAINERS.put("mpeg4", Arrays.asList("mp4", "m4v", "mkv", "mov", "ts", "avi"));

        IMAGE_CONTAINERS.put("mjpeg", Arrays.asList("jpg", "jpeg", "png", "bmp", "tiff", "mp4", "mkv", "avi", "mov"));
        IMAGE_CONTAINERS.put("png", Arrays.asList("png", "jpg", "jpeg", "bmp", "tiff", "mp4", "mkv", "avi", "mov"));
        IMAGE_CONTAINERS.put("libwebp", Arrays.asList("webp", "png", "jpg", "jpeg", "bmp", "tiff"));
        IMAGE_CONTAINERS.put("gif", Arrays.asList("gif", "png", "jpg", "jpeg", "bmp", "tiff", "mkv", "mov"));
    }

    private static boolean isEmpty(String v) { return v == null || v.trim().length() == 0; }

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private static String joinInts(List<Integer> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    /** 秒数：去掉多余的小数位，0.5 -> "0.5"，1.0 -> "1" */
    private static String sec(double v) { return num(v, 3); }

    private static String num(double v, int decimals) {
        if (v == Math.floor(v) && !Double.isInfinite(v) && Math.abs(v) < 1e15) {
            return String.valueOf((long) v);
        }
        String s = String.format(Locale.US, "%." + decimals + "f", v);
        // 去掉尾随的 0
        if (s.indexOf('.') >= 0) {
            int end = s.length();
            while (end > 0 && s.charAt(end - 1) == '0') end--;
            if (end > 0 && s.charAt(end - 1) == '.') end--;
            s = s.substring(0, end);
        }
        return s;
    }

    /** 小写扩展名，不含点；没有扩展名返回空串。 */
    static String ext(String path) {
        if (path == null) return "";
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return "";
        return name.substring(dot + 1).toLowerCase(Locale.US);
    }

    private static String quote(String arg) {
        if (arg.length() == 0) return "''";
        boolean safe = true;
        for (int i = 0; i < arg.length(); i++) {
            char c = arg.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' || c == '/'
                    || c == ':' || c == '=' || c == '+' || c == ',' || c == '\\')) {
                safe = false;
                break;
            }
        }
        return safe ? arg : "'" + arg.replace("'", "'\\''") + "'";
    }
}
