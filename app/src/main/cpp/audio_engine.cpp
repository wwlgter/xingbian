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
};

struct Engine {
    std::mutex mtx;

    // 源 PCM（mmap）
    const int16_t* pcm = nullptr;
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
    float masterGainDb = 0;
    float masterGainLinear = 1.f;
    long long durationFrames = 0; // 时间轴总帧数

    AAudioStream* stream = nullptr;
    std::atomic<bool> playing{false};
    std::atomic<bool> stopping{false};
    std::atomic<bool> paused{false};
    std::atomic<int> callbacks{0};
    std::atomic<long long> pos{0};
    std::atomic<long long> seekPos{0};
    std::atomic<bool> seekReq{false};

    // 每次回调用的快照
    Track snapTracks[MAX_TRACKS];
    int snapCount = 0;
    float snapRotation = 0;
    bool snapBinaural = true;
    float snapMaster = 1.f;
    long long snapDuration = 0;

    // 音频线程专用：每条声轨的输入环形缓冲（卷积历史）
    float ring[MAX_TRACKS][RING];
    int ringHead = 0;

    Engine() {
        memset(ring, 0, sizeof(ring));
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
        for (int i = 0; i < n; i++) snapTracks[i] = tracks[i];
        snapRotation = rotationDegPerSec;
        snapBinaural = binaural;
        snapMaster = masterGainLinear;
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
    sr = SR;
    return true;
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
    }
    const int frames = e->frames;
    const int16_t* pcm = e->pcm;
    const long long dur = e->snapDuration;

    if (!pcm || frames <= 0 || dur <= 0) {
        memset(out, 0, sizeof(float) * (size_t) numFrames * 2);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    const int sr = e->sampleRate;
    const double rotW = 2.0 * PI * ((double) e->snapRotation / 360.0) / sr;
    double ph = 2.0 * PI * ((double) e->snapRotation / 360.0) * ((double) p / sr);
    const int trackCount = e->snapCount;
    const bool doConv = e->snapBinaural;
    const int maxLen = e->maxHrirLen;
    const float master = e->snapMaster;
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
                continue;
            }
            float x = 0.f;
            if (tr.clipCount > 0) {
                for (int ci = 0; ci < tr.clipCount && ci < MAX_CLIPS; ci++) {
                    const ClipF& c = tr.clips[ci];
                    double len = (double) c.srcEnd - (double) c.srcStart;
                    if (len <= 0.0) continue;
                    if (t >= (double) c.at && t < (double) c.at + len) {
                        double st = (double) c.srcStart + (t - (double) c.at);
                        long long si = (long long) (st * (double) sr);
                        if (si >= 0 && si < frames) {
                            const int16_t* fr = pcm + (size_t) si * 2;
                            float l = fr[0] / 32768.0f;
                            float r = fr[1] / 32768.0f;
                            if (tr.channel == 0) x += l;
                            else if (tr.channel == 1) x += r;
                            else x += 0.5f * (l + r);
                        }
                    }
                }
            } else {
                // 兼容旧语义：整条源，延迟 delayMs 后从 0 播
                double st = t - tr.delayMs / 1000.0;
                if (st >= 0.0) {
                    long long si = (long long) (st * (double) sr);
                    if (si >= 0 && si < frames) {
                        const int16_t* fr = pcm + (size_t) si * 2;
                        float l = fr[0] / 32768.0f;
                        float r = fr[1] / 32768.0f;
                        if (tr.channel == 0) x += l;
                        else if (tr.channel == 1) x += r;
                        else x += 0.5f * (l + r);
                    }
                }
            }

            float gain = tr.gainLinear;
            if (gain > 4.f) gain = 4.f;
            gain *= master;

            e->ring[ti][e->ringHead] = x;
            if (doConv) {
                if (tr.hrir >= 0 && tr.hrir < (int) e->bank.size()) {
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
                    sumL += gain * yl;
                    sumR += gain * yr;
                }
            } else {
                // 普通声像：和导出引擎一致（mono 后按方位做等功率声像）
                double px = sin((double) tr.az * PI / 180.0);
                float gl = (float) sqrt(px <= -1.0 ? 0.0 : (px >= 1.0 ? 1.0 : (1.0 - px) / 2.0));
                float gr = (float) sqrt(px <= -1.0 ? 1.0 : (px >= 1.0 ? 0.0 : (1.0 + px) / 2.0));
                sumL += x * gain * gl;
                sumR += x * gain * gr;
            }
        }
        e->ringHead++;
        if (e->ringHead >= RING) e->ringHead = 0;

        if (e->snapRotation != 0.f) {
            double c = cos(ph), s = sin(ph);
            float rl = (float) (sumL * c - sumR * s);
            float rr = (float) (sumL * s + sumR * c);
            sumL = rl;
            sumR = rr;
        }
        if (sumL > 1.f || sumL < -1.f) sumL = tanhf(sumL);
        if (sumR > 1.f || sumR < -1.f) sumR = tanhf(sumR);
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
    for (int i = 0; i < 500 && e->callbacks.load() > 0; i++) {
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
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

// ---------------------------------------------------------------------------
// JNI
// ---------------------------------------------------------------------------

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeCreate(JNIEnv*, jclass) {
    return (jlong) (new Engine());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeLoad16(JNIEnv* env, jclass, jlong h, jstring path) {
    Engine* e = (Engine*) h;
    if (!e || e->stream != nullptr) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(path, nullptr);
    int fd = p ? open(p, O_RDONLY) : -1;
    env->ReleaseStringUTFChars(path, p);
    if (fd < 0) return JNI_FALSE;
    struct stat st;
    if (fstat(fd, &st) != 0 || st.st_size < 4) { close(fd); return JNI_FALSE; }
    size_t bytes = (size_t) st.st_size;
    bytes -= bytes % 4;
    void* map = mmap(nullptr, bytes, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (map == MAP_FAILED) return JNI_FALSE;
    std::lock_guard<std::mutex> lk(e->mtx);
    unmapPcm(e);
    e->pcm = (const int16_t*) map;
    e->pcmBytes = bytes;
    e->channels = 2;
    e->sampleRate = SR;
    e->frames = (int) (bytes / 4);
    e->pos.store(0);
    e->seekReq.store(false);
    e->paused.store(false);
    e->ringHead = 0;
    memset(e->ring, 0, sizeof(e->ring));
    recalcLocked(e);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetHrtfDir(JNIEnv* env, jclass, jlong h, jstring dir) {
    Engine* e = (Engine*) h;
    if (!e || e->stream != nullptr) return JNI_FALSE;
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
    e->stopping.store(false);
    if (e->stream) {
        long long dur = 0;
        { std::lock_guard<std::mutex> lk(e->mtx); dur = e->durationFrames; }
        if (dur > 0 && e->pos.load() >= dur) {
            e->seekPos.store(0);
            e->seekReq.store(true);
        }
        e->paused.store(false);
        e->playing.store(true);
        return JNI_TRUE;
    }
    AAudioStreamBuilder* b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK || !b) return JNI_FALSE;
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setSampleRate(b, SR);
    AAudioStreamBuilder_setDataCallback(b, dataCallback, e);
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_MEDIA);
    AAudioStreamBuilder_setContentType(b, AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStream* stream = nullptr;
    aaudio_result_t r = AAudioStreamBuilder_openStream(b, &stream);
    AAudioStreamBuilder_delete(b);
    if (r != AAUDIO_OK || !stream) {
        LOGE("openStream failed: %d", (int) r);
        return JNI_FALSE;
    }
    e->stream = stream;
    e->paused.store(false);
    r = AAudioStream_requestStart(stream);
    if (r != AAUDIO_OK) {
        LOGE("requestStart failed: %d", (int) r);
        AAudioStream_close(stream);
        e->stream = nullptr;
        return JNI_FALSE;
    }
    e->playing.store(true);
    return JNI_TRUE;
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
