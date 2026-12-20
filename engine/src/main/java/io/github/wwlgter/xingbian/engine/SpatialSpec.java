package io.github.wwlgter.xingbian.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * 空间声场：多条声轨 + 声像位置 + 顺时针/逆时针旋转。纯数据，不依赖 Android。
 */
public final class SpatialSpec {

    public enum Channel { LEFT, RIGHT, BOTH }

    /** 声源自身的运动（0.9.2 基础：静态 HRIR 的声像旋转近似）。 */
    public enum Motion { NONE, CW, CCW, SWING_LR, SWING_FB }

    /** 一条声轨：从原声取哪个声道、延迟多久出现、摆在哪个方向、音量多少。 */
    public static final class Tap {
        public Channel channel = Channel.BOTH;
        public int delayMs = 0;
        /** 水平方位：0=正前，90=正右（顺时针），180=正后，270=正左 */
        public double azimuth = 0;
        /** 仰角：-90=正下，+90=正上 */
        public double elevation = 0;
        public double gainDb = 0;
        public boolean enabled = true;
        /** 非空时：这条声轨由若干片段组成，每个片段在自己的 at 秒出现（时间轴编辑用）。 */
        public java.util.List<Clip> clips;
        /** 每个声源独立的运动，不影响其它声源。 */
        public Motion motion = Motion.NONE;
        /** 环绕速度（度/秒，CW/CCW 用）。 */
        public double motionSpeed = 60.0;
        /** 摆动幅度（度，SWING_LR 用）。 */
        public double motionRange = 90.0;
        /** 摆动周期（秒，SWING_LR/SWING_FB 用）。 */
        public double motionPeriod = 4.0;
        /** 起始相位（度）。 */
        public double motionPhase = 0.0;

        public Tap() {}

        public Tap(Channel channel, int delayMs, double azimuth, double elevation, double gainDb) {
            this.channel = channel;
            this.delayMs = delayMs;
            this.azimuth = azimuth;
            this.elevation = elevation;
            this.gainDb = gainDb;
        }

        /** 深拷贝：clips/enabled 一起带走，源列表不共享。 */
        public Tap copy() {
            Tap n = new Tap(channel, delayMs, azimuth, elevation, gainDb);
            n.enabled = enabled;
            if (clips != null) n.clips = new ArrayList<Clip>(clips);
            n.motion = motion;
            n.motionSpeed = motionSpeed;
            n.motionRange = motionRange;
            n.motionPeriod = motionPeriod;
            n.motionPhase = motionPhase;
            return n;
        }
    }

    public final List<Tap> taps = new ArrayList<Tap>();

    /** 整体旋转速度（度/秒）：正数=顺时针，负数=逆时针，0=不转。 */
    public double rotationDegPerSec = 0;

    /** true=双耳 HRTF（能听出前后上下），false=普通左右等功率声像。 */
    public boolean binaural = true;
    /** true=普通立体声直通混音（3D 关闭）：不 HRTF、不下混单声道、不自动余量。 */
    public boolean stereoMix = false;

    /** 只看启用的声轨。 */
    public List<Tap> enabledTaps() {
        List<Tap> out = new ArrayList<Tap>();
        for (Tap t : taps) if (t.enabled) out.add(t);
        return out;
    }

    public boolean hasEnabledTaps() { return !enabledTaps().isEmpty(); }

    public SpatialSpec copy() {
        SpatialSpec c = new SpatialSpec();
        c.rotationDegPerSec = rotationDegPerSec;
        c.binaural = binaural;
        c.stereoMix = stereoMix;
        for (Tap t : taps) {
            c.taps.add(t.copy());
        }
        return c;
    }
}
