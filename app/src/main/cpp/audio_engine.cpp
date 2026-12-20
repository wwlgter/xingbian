// 实时双耳时间轴混音引擎（C++ / AAudio）
//
// 输入：ffmpeg 解码出来的 48k 立体声 16bit PCM（缓存文件，mmap 按需读，不占内存地支持长文件）。
// 模型：声轨 → 片段（源区间 + 时间轴位置）；每轨可设声道、音量、3D 方位/仰角；
//       实时音频线程按时间轴把片段混合，再按 3D 做 HRIR 卷积（或普通声像）。
// 编辑时只更新参数（加锁拷一份小快照），音频线程在下一个 buffer 生效，不需要重新渲染。

#include <jni.h>
#include <aaudio/AAudio.h>
#include <android/log.h>

#include <atomic>
#include <cstdint>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <mutex>
#include <string>
#include <thread>
#include <chrono>
#include <vector>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "xb_audio", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "xb_audio", __VA_ARGS__)

static const int MAX_TRACKS = 24;
static const int MAX_CLIPS = 64;
static const int RING = 512; // > HRIR 长度（256 @44.1k → 279 @48k）
static const int SR = 48000;
static const double PI = 3.14159265358979323846;

struct Hrir {
    float az;
    float el;
    std::vector<float> l;
    std::vector<float> r;
};

struct ClipF {
    float srcStart; // 秒
    float srcEnd;
    float at;       // 时间轴秒
    float gainLinear = 1.f;
    float fadeIn = 0.f;   // 秒
    float fadeOut = 0.f;  // 秒
};

struct Track {
    float az = 0;
    float el = 0;
    int delayMs = 0;      // 只在 clips 为空时作为「整条源晚多久开始」用
    float gainDb = 0;
    float gainLinear = 1.f;
    int channel = 2;      // 0 左 1 右 2 双
    bool enabled = true;
    int hrir = -1;
    int clipCount = 0;
    ClipF clips[MAX_CLIPS];
    // 0.9.2 每个声源独立的运动（静态 HRIR 的声像旋转近似）
    int motion = 0;          // 0 none 1 CW 2 CCW 3 swingLR 4 swingFB
    float motionSpeed = 60.f;
    float motionRange = 90.f;
    float motionPeriod = 4.f;
    float motionPhase = 0.f;
};

/** 音频线程专用：双二阶滤波系数与状态（低音/高音搁架，最终混音上处理）。 */
struct Biquad {
    float b0 = 1.f, b1 = 0.f, b2 = 0.f, a1 = 0.f, a2 = 0.f;
};

struct BiquadState {
    float z1L = 0.f, z2L = 0.f, z1R = 0.f, z2R = 0.f;
};

struct Engine {
    std::mutex mtx;

    // 源 PCM（mmap）
    const float* pcm = nullptr;
    size_t pcmBytes = 0;
    int frames = 0; // 源帧数
    int channels = 2;
    int sampleRate = SR;

    std::vector<Hrir> bank;
    int maxHrirLen = 1;

    Track tracks[MAX_TRACKS];
    int trackCount = 0;
    float rotationDegPerSec = 0;
    bool binaural = true;
    bool stereoMix = false;
    float masterGainDb = 0;
    float masterGainLinear = 1.f;
    float bassDb = 0;
    float trebleDb = 0;
    long long durationFrames = 0; // 时间轴总帧数

    AAudioStream* stream = nullptr;
    std::atomic<bool> playing{false};
    std::atomic<bool> stopping{false};
    std::atomic<bool> paused{false};
    std::atomic<int> callbacks{0};
    std::atomic<long long> pos{0};
    std::atomic<long long> seekPos{0};
    std::atomic<bool> seekReq{false};
    std::atomic<int> lastError{0};

    // 每次回调用的快照
    Track snapTracks[MAX_TRACKS];
    int snapCount = 0;
    float snapRotation = 0;
    bool snapBinaural = true;
    bool snapStereoMix = false;
    float snapMaster = 1.f;
    float snapHeadroom = 1.f;
    float snapBass = 0.f;
    float snapTreble = 0.f;
    long long snapDuration = 0;

    // 音频线程专用：每条声轨的输入环形缓冲（卷积历史）
    float ring[MAX_TRACKS][RING];
    int ringHead = 0;
    // 每条轨连续静音了多少个采样；超过 HRIR 长度就不用再做卷积尾巴了
    int silent[MAX_TRACKS];
    // 新启用一条轨时清掉它的卷积历史，避免把停用前的旧尾巴带回来
    bool wasEnabled[MAX_TRACKS];
    BiquadState loState;
    BiquadState hiState;

    Engine() {
        memset(ring, 0, sizeof(ring));
        memset(silent, 0, sizeof(silent));
        memset(wasEnabled, 0, sizeof(wasEnabled));
        for (int i = 0; i < MAX_TRACKS; i++) snapTracks[i] = Track();
    }

    void recalcDurationLocked() {
        double srcDur = sampleRate > 0 ? (double) frames / (double) sampleRate : 0.0;
        double maxEnd = 0;
        for (int i = 0; i < trackCount; i++) {
            Track& t = tracks[i];
            if (!t.enabled) continue;
            if (t.clipCount > 0) {
                for (int j = 0; j < t.clipCount; j++) {
                    ClipF c = t.clips[j];
                    double e = (double) c.at + ((double) c.srcEnd - (double) c.srcStart);
                    if (e > maxEnd) maxEnd = e;
                }
            } else {
                double e = srcDur + t.delayMs / 1000.0;
                if (e > maxEnd) maxEnd = e;
            }
        }
        durationFrames = (long long) (maxEnd * sampleRate + 0.5);
    }

    void takeSnapshot() {
        std::lock_guard<std::mutex> lk(mtx);
        int n = trackCount < MAX_TRACKS ? trackCount : MAX_TRACKS;
        snapCount = n;
        for (int i = 0; i < n; i++) {
            const Track& src = tracks[i];
            Track& dst = snapTracks[i];
            dst.az = src.az;
            dst.el = src.el;
            dst.delayMs = src.delayMs;
            dst.gainDb = src.gainDb;
            dst.gainLinear = src.gainLinear;
            dst.channel = src.channel;
            dst.enabled = src.enabled;
            dst.hrir = src.hrir;
            dst.motion = src.motion;
            dst.motionSpeed = src.motionSpeed;
            dst.motionRange = src.motionRange;
            dst.motionPeriod = src.motionPeriod;
            dst.motionPhase = src.motionPhase;
            int cc = src.clipCount < MAX_CLIPS ? src.clipCount : MAX_CLIPS;
            dst.clipCount = cc;
            for (int j = 0; j < cc; j++) dst.clips[j] = src.clips[j];
        }
        snapRotation = rotationDegPerSec;
        snapBinaural = binaural;
        snapStereoMix = stereoMix;
        snapMaster = masterGainLinear;
        // 余量按「同一声道组里启用的声源数量」分档，只衰减不放大。
        // 以前按增益能量算（1/sqrt(sum g²)），调任一声源音量都会引起全局响度跳变——
        // 用户感知为「调一个全都跟着变」。改成按数量分档后，
        // 只有增删同声道声源时整体响度变一次，调单轨音量互不影响。
        // 左/右声道分开计数：双耳环绕的 LEFT+RIGHT 是两路独立素材，不互相衰减。
        if (stereoMix) {
            snapHeadroom = 1.f;
        } else {
            int leftN = 0, rightN = 0, bothN = 0;
            for (int i = 0; i < n; i++) {
                if (!snapTracks[i].enabled) continue;
                if (snapTracks[i].channel == 0) leftN++;
                else if (snapTracks[i].channel == 1) rightN++;
                else bothN++;
            }
            int maxGroup = leftN > rightN ? leftN : rightN;
            if (bothN > maxGroup) maxGroup = bothN;
            if (maxGroup <= 1) snapHeadroom = 1.f;
            else if (maxGroup <= 2) snapHeadroom = 0.71f;
            else if (maxGroup <= 4) snapHeadroom = 0.5f;
            else if (maxGroup <= 8) snapHeadroom = 0.35f;
            else snapHeadroom = 0.25f;
        }
        snapBass = bassDb;
        snapTreble = trebleDb;
        snapDuration = durationFrames;
    }
};

static void resampleLinear(const std::vector<float>& in, int from, int to, std::vector<float>& out) {
    out.clear();
    if (in.empty()) return;
    if (from == to) { out = in; return; }
    double ratio = (double) to / (double) from;
    int n = (int) ((in.size() - 1) * ratio) + 1;
    out.resize(n);
    for (int i = 0; i < n; i++) {
        double p = (double) i / ratio;
        int i0 = (int) p;
        int i1 = i0 + 1;
        if (i0 >= (int) in.size()) i0 = (int) in.size() - 1;
        if (i1 >= (int) in.size()) i1 = (int) in.size() - 1;
        double f = p - i0;
        out[i] = (float) (in[i0] * (1.0 - f) + in[i1] * f);
    }
}

/** 只认 16bit PCM 立体声 WAV（SADIE II 的 HRIR 就是这个格式）。 */
static bool loadHrirWav(const std::string& path, std::vector<float>& l, std::vector<float>& r, int& sr) {
    FILE* f = fopen(path.c_str(), "rb");
    if (!f) return false;
    char hdr[12];
    if (fread(hdr, 1, 12, f) != 12 || memcmp(hdr, "RIFF", 4) != 0 || memcmp(hdr + 8, "WAVE", 4) != 0) {
        fclose(f);
        return false;
    }
    int ch = 0, bits = 0, rate = 0;
    std::vector<int16_t> raw;
    while (true) {
        char id[4];
        uint32_t sz = 0;
        if (fread(id, 1, 4, f) != 4) break;
        if (fread(&sz, 4, 1, f) != 1) break;
        if (memcmp(id, "fmt ", 4) == 0) {
            uint8_t b[16];
            if (sz < 16 || fread(b, 1, 16, f) != 16) break;
            ch = b[2] | (b[3] << 8);
            rate = b[4] | (b[5] << 8) | (b[6] << 16) | ((int) b[7] << 24);
            bits = b[14] | (b[15] << 8);
            if (sz > 16) fseek(f, sz - 16, SEEK_CUR);
        } else if (memcmp(id, "data", 4) == 0) {
            size_t n = sz / 2;
            raw.resize(n);
            size_t got = fread(raw.data(), 2, n, f);
            raw.resize(got);
            break;
        } else {
            fseek(f, sz, SEEK_CUR);
        }
    }
    fclose(f);
    if (ch != 2 || bits != 16 || rate <= 0 || raw.empty()) return false;
    int frames = (int) raw.size() / 2;
    std::vector<float> ls(frames), rs(frames);
    for (int i = 0; i < frames; i++) {
        ls[i] = raw[i * 2] / 32768.0f;
        rs[i] = raw[i * 2 + 1] / 32768.0f;
    }
    resampleLinear(ls, rate, SR, l);
    resampleLinear(rs, rate, SR, r);
    // 同一方向左右耳共用同一增益，归一到白噪能量 1；ILD/ITD 保留
    double energy = 0.0;
    size_t n = l.size() < r.size() ? l.size() : r.size();
    for (size_t i = 0; i < n; i++) energy += (double) l[i] * l[i] + (double) r[i] * r[i];
    if (energy > 1e-12) {
        float g = (float) (1.0 / std::sqrt(energy));
        for (size_t i = 0; i < l.size(); i++) l[i] *= g;
        for (size_t i = 0; i < r.size(); i++) r[i] *= g;
    }
    sr = SR;
    return true;
}

/** 最终混音上的搁架滤波：与导出 ffmpeg bass/treble 使用相同的频段（100Hz / 3kHz）。 */
static Biquad lowShelf(float db, float f0, float fs) {
    Biquad q;
    if (fabsf(db) < 0.0001f) return q;
    float A = powf(10.f, db / 40.f);
    float w0 = 2.f * (float) PI * f0 / fs;
    float cw = cosf(w0), sw = sinf(w0);
    float alpha = sw / 2.f * sqrtf(2.f); // RBJ shelf，斜率 S=1
    float b0 = A * ((A + 1.f) - (A - 1.f) * cw + 2.f * sqrtf(A) * alpha);
    float b1 = 2.f * A * ((A - 1.f) - (A + 1.f) * cw);
    float b2 = A * ((A + 1.f) - (A - 1.f) * cw - 2.f * sqrtf(A) * alpha);
    float a0 = (A + 1.f) + (A - 1.f) * cw + 2.f * sqrtf(A) * alpha;
    float a1 = -2.f * ((A - 1.f) + (A + 1.f) * cw);
    float a2 = (A + 1.f) + (A - 1.f) * cw - 2.f * sqrtf(A) * alpha;
    q.b0 = b0 / a0; q.b1 = b1 / a0; q.b2 = b2 / a0;
    q.a1 = a1 / a0; q.a2 = a2 / a0;
    return q;
}

static Biquad highShelf(float db, float f0, float fs) {
    Biquad q;
    if (fabsf(db) < 0.0001f) return q;
    float A = powf(10.f, db / 40.f);
    float w0 = 2.f * (float) PI * f0 / fs;
    float cw = cosf(w0), sw = sinf(w0);
    float alpha = sw / 2.f * sqrtf(2.f);
    float b0 = A * ((A + 1.f) + (A - 1.f) * cw + 2.f * sqrtf(A) * alpha);
    float b1 = -2.f * A * ((A - 1.f) + (A + 1.f) * cw);
    float b2 = A * ((A + 1.f) + (A - 1.f) * cw - 2.f * sqrtf(A) * alpha);
    float a0 = (A + 1.f) - (A - 1.f) * cw + 2.f * sqrtf(A) * alpha;
    float a1 = 2.f * ((A - 1.f) - (A + 1.f) * cw);
    float a2 = (A + 1.f) - (A - 1.f) * cw - 2.f * sqrtf(A) * alpha;
    q.b0 = b0 / a0; q.b1 = b1 / a0; q.b2 = b2 / a0;
    q.a1 = a1 / a0; q.a2 = a2 / a0;
    return q;
}

static inline void processBiquad(const Biquad& c, BiquadState& st, float& l, float& r) {
    float yl = c.b0 * l + st.z1L;
    st.z1L = c.b1 * l - c.a1 * yl + st.z2L;
    st.z2L = c.b2 * l - c.a2 * yl;
    float yr = c.b0 * r + st.z1R;
    st.z1R = c.b1 * r - c.a1 * yr + st.z2R;
    st.z2R = c.b2 * r - c.a2 * yr;
    l = yl; r = yr;
}

/** 连续软限幅（拐点 0.8，上限 0.95）。以前是 |x|>1 才 tanh，阈值处有 -2.4dB 跳变。 */
static inline float softLimit(float x) {
    const float knee = 0.8f, limit = 0.95f;
    float a = fabsf(x);
    if (a <= knee) return x;
    float y = knee + (limit - knee) * (1.f - expf(-(a - knee) / (limit - knee)));
    return x < 0.f ? -y : y;
}

/** 单个声源运动角（弧度），与 Java 导出端 motionAngleExpr 同一公式。 */
static double motionAngleRad(const Track& tr, double t) {
    double deg = 0.0;
    if (tr.motion == 1) {
        deg = (double) tr.motionSpeed * t;
    } else if (tr.motion == 2) {
        deg = -(double) tr.motionSpeed * t;
    } else if (tr.motion == 3) {
        double period = tr.motionPeriod > 0.f ? (double) tr.motionPeriod : 4.0;
        deg = (double) tr.motionRange * sin(2.0 * PI * t / period + (double) tr.motionPhase * PI / 180.0);
    } else if (tr.motion == 4) {
        double period = tr.motionPeriod > 0.f ? (double) tr.motionPeriod : 4.0;
        deg = (double) tr.motionRange * 0.5 * (1.0 - cos(2.0 * PI * t / period + (double) tr.motionPhase * PI / 180.0));
    }
    return deg * PI / 180.0;
}

static void dirVector(double sadieAz, double el, double& x, double& y, double& z) {
    double a = sadieAz * PI / 180.0;
    double e = el * PI / 180.0;
    x = -cos(e) * sin(a);
    y = sin(e);
    z = cos(e) * cos(a);
}

/** 按 UI 方位角（顺时针，0=前）找最近的 HRIR。 */
static int nearestHrir(const std::vector<Hrir>& bank, double uiAz, double el) {
    if (bank.empty()) return -1;
    double sadieAz = fmod(360.0 - fmod(uiAz, 360.0) + 360.0, 360.0);
    double cx, cy, cz;
    dirVector(sadieAz, el, cx, cy, cz);
    int best = -1;
    double bestDot = -2;
    for (int i = 0; i < (int) bank.size(); i++) {
        double ux, uy, uz;
        dirVector(bank[i].az, bank[i].el, ux, uy, uz);
        double d = ux * cx + uy * cy + uz * cz;
        if (d > bestDot) { bestDot = d; best = i; }
    }
    return best;
}

static bool loadBank(Engine* e, const std::string& dir) {
    std::vector<Hrir> bank;
    std::string mp = dir + "/manifest.txt";
    FILE* f = fopen(mp.c_str(), "r");
    if (!f) return false;
    char line[512];
    int maxLen = 1;
    while (fgets(line, sizeof(line), f)) {
        if (line[0] == '#' || line[0] == '\n' || line[0] == '\r') continue;
        double az = 0, el = 0;
        char name[256];
        if (sscanf(line, "%lf %lf %255s", &az, &el, name) != 3) continue;
        Hrir h;
        h.az = (float) az;
        h.el = (float) el;
        int sr = 0;
        std::string path = dir + "/" + name;
        if (!loadHrirWav(path, h.l, h.r, sr)) continue;
        int hn = (int) (h.l.size() < h.r.size() ? h.l.size() : h.r.size());
        if (hn > maxLen) maxLen = hn;
        bank.push_back(h);
    }
    fclose(f);
    if (bank.empty()) return false;
    if (maxLen > RING) maxLen = RING;
    std::lock_guard<std::mutex> lk(e->mtx);
    e->bank = std::move(bank);
    e->maxHrirLen = maxLen;
    for (int i = 0; i < e->trackCount; i++) {
        e->tracks[i].hrir = nearestHrir(e->bank, e->tracks[i].az, e->tracks[i].el);
    }
    return true;
}

struct CallbackGuard {
    std::atomic<int>* count;
    ~CallbackGuard() { count->fetch_sub(1); }
};

/** 音频线程：按时间轴混音 + HRIR 卷积。不分配、不调 JNI、不做长锁。 */
static aaudio_data_callback_result_t dataCallback(AAudioStream* stream, void* userData,
                                                  void* audioData, int32_t numFrames) {
    Engine* e = (Engine*) userData;
    if (!e || e->stopping.load()) return AAUDIO_CALLBACK_RESULT_STOP;
    e->callbacks.fetch_add(1);
    CallbackGuard guard{&e->callbacks};
    float* out = (float*) audioData;

    if (e->paused.load()) {
        memset(out, 0, sizeof(float) * (size_t) numFrames * 2);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    e->takeSnapshot();
    if (e->stopping.load()) return AAUDIO_CALLBACK_RESULT_STOP;

    long long p = e->pos.load();
    if (e->seekReq.exchange(false)) {
        p = e->seekPos.load();
        memset(e->ring, 0, sizeof(e->ring));
        e->ringHead = 0;
        for (int i = 0; i < MAX_TRACKS; i++) {
            e->silent[i] = 0;
            e->wasEnabled[i] = false;
        }
        e->loState = BiquadState();
        e->hiState = BiquadState();
    }
    const int frames = e->frames;
    const float* pcm = e->pcm;
    const long long dur = e->snapDuration;

    if (!pcm || frames <= 0 || dur <= 0) {
        memset(out, 0, sizeof(float) * (size_t) numFrames * 2);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    const int sr = e->sampleRate;
    const double rotW = 2.0 * PI * ((double) e->snapRotation / 360.0) / sr;
    double ph = 2.0 * PI * ((double) e->snapRotation / 360.0) * ((double) p / sr);
    const int trackCount = e->snapCount;
    const bool stereoMix = e->snapStereoMix;
    const bool doConv = e->snapBinaural && !stereoMix;
    const int maxLen = e->maxHrirLen;
    const float master = e->snapMaster;
    const bool useLo = fabsf(e->snapBass) > 0.001f;
    const bool useHi = fabsf(e->snapTreble) > 0.001f;
    const Biquad loCoef = useLo ? lowShelf(e->snapBass, 100.f, (float) sr) : Biquad();
    const Biquad hiCoef = useHi ? highShelf(e->snapTreble, 3000.f, (float) sr) : Biquad();
    if (!useLo) e->loState = BiquadState();
    if (!useHi) e->hiState = BiquadState();
    bool ended = false;

    for (int n = 0; n < numFrames; n++) {
        long long ts = p + n; // 时间轴帧
        if (ts >= dur) {
            ended = true;
            out[n * 2] = 0.f;
            out[n * 2 + 1] = 0.f;
            continue;
        }
        double t = (double) ts / sr;
        float sumL = 0.f, sumR = 0.f;

        for (int ti = 0; ti < trackCount && ti < MAX_TRACKS; ti++) {
            const Track& tr = e->snapTracks[ti];
            if (!tr.enabled) {
                e->ring[ti][e->ringHead] = 0.f;
                e->silent[ti] = maxLen + 2;
                e->wasEnabled[ti] = false;
                continue;
            }
            if (!e->wasEnabled[ti]) {
                memset(e->ring[ti], 0, sizeof(e->ring[ti]));
                e->silent[ti] = maxLen + 2;
                e->wasEnabled[ti] = true;
            }
            float x = 0.f, xl = 0.f, xr = 0.f;
            if (tr.clipCount > 0) {
                for (int ci = 0; ci < tr.clipCount && ci < MAX_CLIPS; ci++) {
                    const ClipF& c = tr.clips[ci];
                    double len = (double) c.srcEnd - (double) c.srcStart;
                    if (len <= 0.0) continue;
                    if (t >= (double) c.at && t < (double) c.at + len) {
                        double local = t - (double) c.at;
                        double st = (double) c.srcStart + (t - (double) c.at);
                        long long si = (long long) (st * (double) sr);
                        if (si >= 0 && si < frames) {
                            const float* fr = pcm + (size_t) si * 2;
                            float l = fr[0];
                            float r = fr[1];
                            float cg = c.gainLinear;
                            if (c.fadeIn > 0.f && local < (double) c.fadeIn) {
                                cg *= (float) (local / (double) c.fadeIn);
                            }
                            if (c.fadeOut > 0.f && local > len - (double) c.fadeOut) {
                                double rem = (len - local) / (double) c.fadeOut;
                                if (rem < 0.0) rem = 0.0;
                                cg *= (float) rem;
                            }
                            if (stereoMix) {
                                if (tr.channel == 0) xl += l * cg;
                                else if (tr.channel == 1) xr += r * cg;
                                else { xl += l * cg; xr += r * cg; }
                            } else {
                                if (tr.channel == 0) x += l * cg;
                                else if (tr.channel == 1) x += r * cg;
                                else x += 0.5f * (l + r) * cg;
                            }
                        }
                    }
                }
            } else {
                // 兼容旧语义：整条源，延迟 delayMs 后从 0 播
                double st = t - tr.delayMs / 1000.0;
                if (st >= 0.0) {
                    long long si = (long long) (st * (double) sr);
                    if (si >= 0 && si < frames) {
                        const float* fr = pcm + (size_t) si * 2;
                        float l = fr[0];
                        float r = fr[1];
                        if (stereoMix) {
                            if (tr.channel == 0) xl += l;
                            else if (tr.channel == 1) xr += r;
                            else { xl += l; xr += r; }
                        } else {
                            if (tr.channel == 0) x += l;
                            else if (tr.channel == 1) x += r;
                            else x += 0.5f * (l + r);
                        }
                    }
                }
            }

            float gain = tr.gainLinear;
            if (gain > 4.f) gain = 4.f;
            gain *= master;

            if (stereoMix) {
                // 3D 关闭：立体声直通混音；不卷积、不旋转、不自动余量
                sumL += xl * gain;
                sumR += xr * gain;
                continue;
            }

            e->ring[ti][e->ringHead] = x;
            if (x == 0.f) {
                if (e->silent[ti] < maxLen + 2) e->silent[ti]++;
            } else {
                e->silent[ti] = 0;
            }
            bool needConv = e->silent[ti] <= maxLen;
            float outL = 0.f, outR = 0.f;
            if (doConv) {
                if (needConv && tr.hrir >= 0 && tr.hrir < (int) e->bank.size()) {
                    const Hrir& h = e->bank[tr.hrir];
                    int hl = (int) h.l.size();
                    int hr = (int) h.r.size();
                    int hn = hl < hr ? hl : hr;
                    if (hn > maxLen) hn = maxLen;
                    if (hn > RING) hn = RING;
                    float yl = 0.f, yr = 0.f;
                    int idx = e->ringHead;
                    const float* ring = e->ring[ti];
                    for (int k = 0; k < hn; k++) {
                        float v = ring[idx];
                        yl += h.l[k] * v;
                        yr += h.r[k] * v;
                        if (--idx < 0) idx += RING;
                    }
                    outL = gain * yl;
                    outR = gain * yr;
                }
            } else {
                // 普通声像：和导出引擎一致（mono 后按方位做等功率声像）
                double px = sin((double) tr.az * PI / 180.0);
                float gl = (float) sqrt(px <= -1.0 ? 0.0 : (px >= 1.0 ? 1.0 : (1.0 - px) / 2.0));
                float gr = (float) sqrt(px <= -1.0 ? 1.0 : (px >= 1.0 ? 0.0 : (1.0 + px) / 2.0));
                outL = x * gain * gl;
                outR = x * gain * gr;
            }
            // 每个声源自己的运动：对该声源的立体声声像做旋转（静态 HRIR 近似）
            if (tr.motion != 0) {
                double ang = motionAngleRad(tr, t);
                float mc = (float) cos(ang), ms = (float) sin(ang);
                float rl = outL * mc - outR * ms;
                float rr = outL * ms + outR * mc;
                outL = rl;
                outR = rr;
            }
            sumL += outL;
            sumR += outR;
        }
        e->ringHead++;
        if (e->ringHead >= RING) e->ringHead = 0;

        if (!stereoMix && e->snapRotation != 0.f) {
            double c = cos(ph), s = sin(ph);
            float rl = (float) (sumL * c - sumR * s);
            float rr = (float) (sumL * s + sumR * c);
            sumL = rl;
            sumR = rr;
        }
        // 多声源能量余量 → 低音/高音实时搁架 → 连续软限幅（上限 0.95）
        if (!stereoMix) {
            sumL *= e->snapHeadroom;
            sumR *= e->snapHeadroom;
        }
        if (useLo) processBiquad(loCoef, e->loState, sumL, sumR);
        if (useHi) processBiquad(hiCoef, e->hiState, sumL, sumR);
        sumL = softLimit(sumL);
        sumR = softLimit(sumR);
        out[n * 2] = ended ? 0.f : sumL;
        out[n * 2 + 1] = ended ? 0.f : sumR;
        ph += rotW;
        if (ph > 2 * PI) ph -= 2 * PI;
        if (ph < -2 * PI) ph += 2 * PI;
    }

    if (ended) {
        e->pos.store(dur);
        e->playing.store(false);
    } else {
        e->pos.store(p + numFrames);
    }
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

static void stopStreamAndWait(Engine* e) {
    if (!e) return;
    e->stopping.store(true);
    AAudioStream* stream = e->stream;
    e->stream = nullptr;
    if (stream) {
        AAudioStream_requestStop(stream);
        AAudioStream_close(stream);
    }
    for (int i = 0; i < 2000 && e->callbacks.load() > 0; i++) {
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    if (e->callbacks.load() > 0) {
        LOGE("audio callback still active after close: %d", e->callbacks.load());
    }
    e->playing.store(false);
    e->paused.store(false);
}

static void unmapPcm(Engine* e) {
    if (e->pcm && e->pcm != MAP_FAILED) {
        munmap((void*) e->pcm, e->pcmBytes);
    }
    e->pcm = nullptr;
    e->pcmBytes = 0;
    e->frames = 0;
}

static void recalcLocked(Engine* e) { e->recalcDurationLocked(); }

static void errorCallback(AAudioStream* stream, void* userData, aaudio_result_t error) {
    (void) stream;
    Engine* e = (Engine*) userData;
    if (!e) return;
    e->lastError.store((int) error);
    e->playing.store(false);
    e->paused.store(true);
    LOGE("AAudio error: %d", (int) error);
}

/** 打开输出流并核对实际采样率/格式/声道；不一致就拒绝，避免按 48k 播放却听到变速/噪声。 */
static AAudioStream* openOutputStream(Engine* e, aaudio_performance_mode_t mode, int* err) {
    if (err) *err = 0;
    AAudioStreamBuilder* b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK || !b) {
        if (err) *err = -10;
        return nullptr;
    }
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setSampleRate(b, SR);
    AAudioStreamBuilder_setDataCallback(b, dataCallback, e);
    AAudioStreamBuilder_setErrorCallback(b, errorCallback, e);
    AAudioStreamBuilder_setPerformanceMode(b, mode);
    AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_MEDIA);
    AAudioStreamBuilder_setContentType(b, AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStream* stream = nullptr;
    aaudio_result_t r = AAudioStreamBuilder_openStream(b, &stream);
    AAudioStreamBuilder_delete(b);
    if (r != AAUDIO_OK || !stream) {
        if (err) *err = (int) r;
        return nullptr;
    }
    int32_t rate = AAudioStream_getSampleRate(stream);
    aaudio_format_t fmt = AAudioStream_getFormat(stream);
    int32_t ch = AAudioStream_getChannelCount(stream);
    if (rate != SR || fmt != AAUDIO_FORMAT_PCM_FLOAT || ch != 2) {
        LOGE("unexpected stream: rate=%d fmt=%d ch=%d", (int) rate, (int) fmt, (int) ch);
        if (err) *err = -20;
        AAudioStream_close(stream);
        return nullptr;
    }
    return stream;
}

// ---------------------------------------------------------------------------
// JNI
// ---------------------------------------------------------------------------

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeCreate(JNIEnv*, jclass) {
    return (jlong) (new Engine());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeLoadF32(JNIEnv* env, jclass, jlong h, jstring path) {
    Engine* e = (Engine*) h;
    if (!e || e->stream != nullptr) return JNI_FALSE;
    if (path == nullptr) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(path, nullptr);
    int fd = p ? open(p, O_RDONLY) : -1;
    if (p) env->ReleaseStringUTFChars(path, p);
    if (fd < 0) return JNI_FALSE;
    struct stat st;
    if (fstat(fd, &st) != 0 || st.st_size < 8) { close(fd); return JNI_FALSE; }
    size_t bytes = (size_t) st.st_size;
    bytes -= bytes % 8; // 立体声 float32：每帧 2×4 字节
    void* map = mmap(nullptr, bytes, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (map == MAP_FAILED) return JNI_FALSE;
    std::lock_guard<std::mutex> lk(e->mtx);
    unmapPcm(e);
    e->pcm = (const float*) map;
    e->pcmBytes = bytes;
    e->channels = 2;
    e->sampleRate = SR;
    e->frames = (int) (bytes / 8);
    e->pos.store(0);
    e->seekReq.store(false);
    e->paused.store(false);
    e->lastError.store(0);
    e->ringHead = 0;
    memset(e->ring, 0, sizeof(e->ring));
    memset(e->silent, 0, sizeof(e->silent));
    memset(e->wasEnabled, 0, sizeof(e->wasEnabled));
    e->loState = BiquadState();
    e->hiState = BiquadState();
    recalcLocked(e);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetHrtfDir(JNIEnv* env, jclass, jlong h, jstring dir) {
    Engine* e = (Engine*) h;
    if (!e || e->stream != nullptr) return JNI_FALSE;
    if (dir == nullptr) return JNI_FALSE;
    const char* d = env->GetStringUTFChars(dir, nullptr);
    std::string s(d ? d : "");
    if (d) env->ReleaseStringUTFChars(dir, d);
    return loadBank(e, s) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetTap(JNIEnv*, jclass, jlong h,
        jint index, jfloat az, jfloat el, jint delayMs, jfloat gainDb, jint channel, jboolean enabled) {
    Engine* e = (Engine*) h;
    if (!e || index < 0 || index >= MAX_TRACKS) return;
    std::lock_guard<std::mutex> lk(e->mtx);
    if (index >= e->trackCount) e->trackCount = index + 1;
    Track& t = e->tracks[index];
    t.az = az; t.el = el; t.delayMs = delayMs; t.gainDb = gainDb;
    t.gainLinear = powf(10.f, gainDb / 20.f);
    if (t.gainLinear > 4.f) t.gainLinear = 4.f;
    t.channel = channel; t.enabled = enabled;
    t.hrir = nearestHrir(e->bank, az, el);
    recalcLocked(e);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetTapCount(JNIEnv*, jclass, jlong h, jint n) {
    Engine* e = (Engine*) h;
    if (!e) return;
    std::lock_guard<std::mutex> lk(e->mtx);
    if (n < 0) n = 0;
    if (n > MAX_TRACKS) n = MAX_TRACKS;
    e->trackCount = n;
    recalcLocked(e);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetClipCount(JNIEnv*, jclass, jlong h, jint track, jint count) {
    Engine* e = (Engine*) h;
    if (!e || track < 0 || track >= MAX_TRACKS) return;
    std::lock_guard<std::mutex> lk(e->mtx);
    if (track >= e->trackCount) e->trackCount = track + 1;
    if (count < 0) count = 0;
    if (count > MAX_CLIPS) count = MAX_CLIPS;
    e->tracks[track].clipCount = count;
    recalcLocked(e);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetClip(JNIEnv*, jclass, jlong h,
        jint track, jint idx, jdouble srcStart, jdouble srcEnd, jdouble at) {
    Engine* e = (Engine*) h;
    if (!e || track < 0 || track >= MAX_TRACKS || idx < 0 || idx >= MAX_CLIPS) return;
    std::lock_guard<std::mutex> lk(e->mtx);
    if (track >= e->trackCount) e->trackCount = track + 1;
    ClipF& c = e->tracks[track].clips[idx];
    c.srcStart = (float) srcStart;
    c.srcEnd = (float) srcEnd;
    c.at = (float) at;
    recalcLocked(e);
}

/**
 * 一次性原子提交整个时间轴（声轨 + 片段 + 旋转/双耳/主增益/音色）。
 * 以前 Kotlin 侧逐字段调用 JNI，24 轨 × 64 段要一千多次加锁，还会让音频线程看到半更新状态。
 */
extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetTimeline(JNIEnv* env, jclass, jlong h,
        jint tapCount,
        jfloatArray azArr, jfloatArray elArr, jintArray delayArr, jfloatArray gainArr,
        jintArray channelArr, jintArray enabledArr, jintArray clipCountArr,
        jdoubleArray clipStartArr, jdoubleArray clipEndArr, jdoubleArray clipAtArr,
        jfloatArray clipGainArr, jfloatArray clipFadeInArr, jfloatArray clipFadeOutArr,
        jint clipTotal,
        jfloat rotation, jint binaural, jfloat masterGainDb,
        jfloat bassDb, jfloat trebleDb, jint stereoMix,
        jintArray motionModeArr, jfloatArray motionSpeedArr, jfloatArray motionRangeArr,
        jfloatArray motionPeriodArr, jfloatArray motionPhaseArr) {
    Engine* e = (Engine*) h;
    if (!e) return;
    if (tapCount < 0) tapCount = 0;
    if (tapCount > MAX_TRACKS) tapCount = MAX_TRACKS;
    if (clipTotal < 0) clipTotal = 0;
    if (clipTotal > MAX_TRACKS * MAX_CLIPS) clipTotal = MAX_TRACKS * MAX_CLIPS;
    if (tapCount > 0) {
        if (!azArr || !elArr || !delayArr || !gainArr || !channelArr || !enabledArr
                || !clipCountArr || !motionModeArr || !motionSpeedArr || !motionRangeArr
                || !motionPeriodArr || !motionPhaseArr) return;
        if (env->GetArrayLength(azArr) < tapCount || env->GetArrayLength(elArr) < tapCount
                || env->GetArrayLength(delayArr) < tapCount
                || env->GetArrayLength(gainArr) < tapCount
                || env->GetArrayLength(channelArr) < tapCount
                || env->GetArrayLength(enabledArr) < tapCount
                || env->GetArrayLength(clipCountArr) < tapCount
                || env->GetArrayLength(motionModeArr) < tapCount
                || env->GetArrayLength(motionSpeedArr) < tapCount
                || env->GetArrayLength(motionRangeArr) < tapCount
                || env->GetArrayLength(motionPeriodArr) < tapCount
                || env->GetArrayLength(motionPhaseArr) < tapCount) return;
    }
    if (clipTotal > 0) {
        if (!clipStartArr || !clipEndArr || !clipAtArr || !clipGainArr
                || !clipFadeInArr || !clipFadeOutArr) return;
        if (env->GetArrayLength(clipStartArr) < clipTotal
                || env->GetArrayLength(clipEndArr) < clipTotal
                || env->GetArrayLength(clipAtArr) < clipTotal
                || env->GetArrayLength(clipGainArr) < clipTotal
                || env->GetArrayLength(clipFadeInArr) < clipTotal
                || env->GetArrayLength(clipFadeOutArr) < clipTotal) return;
    }

    std::vector<float> az(tapCount), el(tapCount), gain(tapCount);
    std::vector<int> delay(tapCount), channel(tapCount), enabled(tapCount), clipCount(tapCount);
    std::vector<float> motionSpeed(tapCount), motionRange(tapCount), motionPeriod(tapCount), motionPhase(tapCount);
    std::vector<int> motionMode(tapCount);
    if (tapCount > 0) {
        env->GetFloatArrayRegion(azArr, 0, tapCount, az.data());
        env->GetFloatArrayRegion(elArr, 0, tapCount, el.data());
        env->GetFloatArrayRegion(gainArr, 0, tapCount, gain.data());
        env->GetIntArrayRegion(delayArr, 0, tapCount, delay.data());
        env->GetIntArrayRegion(channelArr, 0, tapCount, channel.data());
        env->GetIntArrayRegion(enabledArr, 0, tapCount, enabled.data());
        env->GetIntArrayRegion(clipCountArr, 0, tapCount, clipCount.data());
        env->GetIntArrayRegion(motionModeArr, 0, tapCount, motionMode.data());
        env->GetFloatArrayRegion(motionSpeedArr, 0, tapCount, motionSpeed.data());
        env->GetFloatArrayRegion(motionRangeArr, 0, tapCount, motionRange.data());
        env->GetFloatArrayRegion(motionPeriodArr, 0, tapCount, motionPeriod.data());
        env->GetFloatArrayRegion(motionPhaseArr, 0, tapCount, motionPhase.data());
    }
    std::vector<double> cs(clipTotal), ce(clipTotal), ca(clipTotal);
    std::vector<float> cg(clipTotal), cfi(clipTotal), cfo(clipTotal);
    if (clipTotal > 0) {
        env->GetDoubleArrayRegion(clipStartArr, 0, clipTotal, cs.data());
        env->GetDoubleArrayRegion(clipEndArr, 0, clipTotal, ce.data());
        env->GetDoubleArrayRegion(clipAtArr, 0, clipTotal, ca.data());
        env->GetFloatArrayRegion(clipGainArr, 0, clipTotal, cg.data());
        env->GetFloatArrayRegion(clipFadeInArr, 0, clipTotal, cfi.data());
        env->GetFloatArrayRegion(clipFadeOutArr, 0, clipTotal, cfo.data());
    }

    std::lock_guard<std::mutex> lk(e->mtx);
    bool modeChanged = (e->stereoMix != (stereoMix != 0)) || (e->binaural != (binaural != 0));
    e->trackCount = tapCount;
    int offset = 0;
    for (int i = 0; i < tapCount; i++) {
        Track& t = e->tracks[i];
        t.az = az[i];
        t.el = el[i];
        t.delayMs = delay[i];
        t.gainDb = gain[i];
        t.gainLinear = powf(10.f, gain[i] / 20.f);
        if (t.gainLinear > 4.f) t.gainLinear = 4.f;
        t.channel = channel[i] == 0 ? 0 : (channel[i] == 1 ? 1 : 2);
        t.enabled = enabled[i] != 0;
        t.hrir = nearestHrir(e->bank, t.az, t.el);
        t.motion = motionMode[i] < 0 ? 0 : (motionMode[i] > 4 ? 4 : motionMode[i]);
        t.motionSpeed = motionSpeed[i];
        t.motionRange = motionRange[i];
        t.motionPeriod = motionPeriod[i];
        t.motionPhase = motionPhase[i];
        int n = clipCount[i];
        if (n < 0) n = 0;
        if (n > MAX_CLIPS) n = MAX_CLIPS;
        t.clipCount = n;
        for (int j = 0; j < n; j++) {
            if (offset >= clipTotal) {
                t.clipCount = j;
                break;
            }
            ClipF& c = t.clips[j];
            c.srcStart = (float) cs[offset];
            c.srcEnd = (float) ce[offset];
            c.at = (float) ca[offset];
            c.gainLinear = powf(10.f, cg[offset] / 20.f);
            if (c.gainLinear > 4.f) c.gainLinear = 4.f;
            c.fadeIn = cfi[offset];
            c.fadeOut = cfo[offset];
            offset++;
        }
    }
    e->rotationDegPerSec = rotation;
    e->binaural = binaural != 0;
    e->stereoMix = stereoMix != 0;
    e->masterGainDb = masterGainDb;
    float mg = powf(10.f, masterGainDb / 20.f);
    if (mg > 4.f) mg = 4.f;
    e->masterGainLinear = mg;
    e->bassDb = bassDb;
    e->trebleDb = trebleDb;
    if (modeChanged) {
        memset(e->ring, 0, sizeof(e->ring));
        memset(e->wasEnabled, 0, sizeof(e->wasEnabled));
        memset(e->silent, 0, sizeof(e->silent));
        e->ringHead = 0;
    }
    recalcLocked(e);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetRotation(JNIEnv*, jclass, jlong h, jfloat deg) {
    Engine* e = (Engine*) h;
    if (!e) return;
    std::lock_guard<std::mutex> lk(e->mtx);
    e->rotationDegPerSec = deg;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetBinaural(JNIEnv*, jclass, jlong h, jboolean b) {
    Engine* e = (Engine*) h;
    if (!e) return;
    std::lock_guard<std::mutex> lk(e->mtx);
    e->binaural = b != 0;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetMasterGain(JNIEnv*, jclass, jlong h, jfloat db) {
    Engine* e = (Engine*) h;
    if (!e) return;
    std::lock_guard<std::mutex> lk(e->mtx);
    e->masterGainDb = db;
    float g = powf(10.f, db / 20.f);
    if (g > 4.f) g = 4.f;
    e->masterGainLinear = g;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSeek(JNIEnv*, jclass, jlong h, jlong ms) {
    Engine* e = (Engine*) h;
    if (!e) return;
    long long f = ms * (long long) e->sampleRate / 1000;
    if (f < 0) f = 0;
    e->seekPos.store(f);
    e->seekReq.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativePause(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return;
    e->paused.store(true);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeStart(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return JNI_FALSE;
    long long dur = 0;
    { std::lock_guard<std::mutex> lk(e->mtx); dur = e->durationFrames; }
    if (dur <= 0) {
        e->lastError.store(-3);
        return JNI_FALSE;
    }
    // 出错后的旧流先关掉；正常暂停/播完的流直接恢复（seek 请求由回调处理）
    if (e->stream) {
        if (e->lastError.load() == 0) {
            e->paused.store(false);
            e->playing.store(true);
            return JNI_TRUE;
        }
        stopStreamAndWait(e);
    }
    e->stopping.store(false);
    e->paused.store(false);
    e->lastError.store(0);
    int openErr = 0;
    AAudioStream* stream = openOutputStream(e, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY, &openErr);
    if (!stream) {
        stream = openOutputStream(e, AAUDIO_PERFORMANCE_MODE_NONE, &openErr);
    }
    if (!stream) {
        e->lastError.store(openErr != 0 ? openErr : -4);
        LOGE("openStream failed: %d", openErr);
        return JNI_FALSE;
    }
    e->stream = stream;
    aaudio_result_t r = AAudioStream_requestStart(stream);
    if (r != AAUDIO_OK) {
        LOGE("requestStart failed: %d", (int) r);
        e->lastError.store((int) r);
        AAudioStream_close(stream);
        e->stream = nullptr;
        return JNI_FALSE;
    }
    e->playing.store(true);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeLastError(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    return e ? (jint) e->lastError.load() : 0;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeStop(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return;
    stopStreamAndWait(e);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeIsPlaying(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    return (e && e->playing.load() && !e->paused.load()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativePositionMs(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return 0;
    return (jlong) (e->pos.load() * 1000 / e->sampleRate);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeRewind(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return;
    e->seekPos.store(0);
    e->seekReq.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeRelease(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return;
    stopStreamAndWait(e);
    {
        std::lock_guard<std::mutex> lk(e->mtx);
        unmapPcm(e);
    }
    delete e;
}
