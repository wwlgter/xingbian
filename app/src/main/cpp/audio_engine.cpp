// 实时双耳试听引擎（C++ / AAudio）
// 读 48k 立体声 float PCM，把每条声轨按方位/仰角选一个 HRIR 做卷积，输出双耳立体声。
// 拖动人头时只更新参数，声音立刻跟着变，不用重新渲染。

#include <jni.h>
#include <aaudio/AAudio.h>
#include <android/log.h>

#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <chrono>
#include <vector>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "xb_audio", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "xb_audio", __VA_ARGS__)

static const int MAX_TAPS = 16;
static const double PI = 3.14159265358979323846;

struct Hrir {
    float az; // SADIE 方位角（逆时针为正）
    float el;
    std::vector<float> l;
    std::vector<float> r;
};

struct Tap {
    float az = 0;
    float el = 0;
    int delayMs = 0;
    float gainDb = 0;
    float gainLinear = 1.f; // 预先算好，音频线程里不再做 powf
    int channel = 2; // 0 左 1 右 2 双
    bool enabled = true;
    int hrir = -1;   // 在 bank 里的下标
};

struct Engine {
    std::mutex mtx;
    std::vector<float> pcm; // 交错立体声
    int sampleRate = 48000;
    int channels = 2;

    std::vector<Hrir> bank;
    Tap taps[MAX_TAPS];
    int tapCount = 0;
    float rotationDegPerSec = 0;
    bool binaural = true;

    AAudioStream* stream = nullptr;
    std::atomic<bool> playing{false};
    std::atomic<bool> stopping{false};
    std::atomic<int> callbacks{0};
    std::atomic<long long> pos{0};
    double phase = 0;

    // 音频线程用的参数快照（避免持锁）
    Tap snapTaps[MAX_TAPS];
    int snapCount = 0;
    float snapRotation = 0;
    bool snapBinaural = true;

    void takeSnapshot() {
        std::lock_guard<std::mutex> lk(mtx);
        snapCount = tapCount;
        for (int i = 0; i < tapCount && i < MAX_TAPS; i++) snapTaps[i] = taps[i];
        snapRotation = rotationDegPerSec;
        snapBinaural = binaural;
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
    int outRate = 48000;
    resampleLinear(ls, rate, outRate, l);
    resampleLinear(rs, rate, outRate, r);
    sr = outRate;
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
        bank.push_back(h);
    }
    fclose(f);
    if (bank.empty()) return false;
    std::lock_guard<std::mutex> lk(e->mtx);
    e->bank = std::move(bank);
    // 重算所有 tap 的 HRIR 下标
    for (int i = 0; i < e->tapCount; i++) {
        e->taps[i].hrir = nearestHrir(e->bank, e->taps[i].az, e->taps[i].el);
    }
    return true;
}

struct CallbackGuard {
    std::atomic<int>* count;
    ~CallbackGuard() { count->fetch_sub(1); }
};

static aaudio_data_callback_result_t dataCallback(AAudioStream* stream, void* userData,
                                                  void* audioData, int32_t numFrames) {
    Engine* e = (Engine*) userData;
    if (!e || e->stopping.load()) return AAUDIO_CALLBACK_RESULT_STOP;
    e->callbacks.fetch_add(1);
    CallbackGuard guard{&e->callbacks};
    float* out = (float*) audioData;
    e->takeSnapshot();
    if (e->stopping.load()) return AAUDIO_CALLBACK_RESULT_STOP;

    const int channels = e->channels >= 1 ? e->channels : 1;
    const int frames = (int) (e->pcm.size() / (size_t) channels);
    if (frames <= 0 || e->snapCount <= 0) {
        memset(out, 0, sizeof(float) * (size_t) numFrames * 2);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    const float* pcm = e->pcm.data();
    long long p = e->pos.load();
    double ph = e->phase;
    const double rotW = 2.0 * PI * ((double) e->snapRotation / 360.0) / e->sampleRate;

    for (int n = 0; n < numFrames; n++) {
        float sumL = 0.f, sumR = 0.f;

        for (int ti = 0; ti < e->snapCount && ti < MAX_TAPS; ti++) {
            const Tap& tp = e->snapTaps[ti];
            if (!tp.enabled) continue;
            if (tp.hrir < 0 || tp.hrir >= (int) e->bank.size()) continue;
            const Hrir& h = e->bank[tp.hrir];

            float g = tp.gainLinear;
            if (g > 4.f) g = 4.f;

            // 源位置：先取当前时间、再按延迟往前找
            long long base = (p + n) - (long long) tp.delayMs * e->sampleRate / 1000;
            if (base < 0) continue;
            const int baseIdx = (int) (base % frames);
            const int hl = (int) h.l.size();
            const int hr = (int) h.r.size();
            const int hn = hl < hr ? hl : hr;

            // 直截卷积：y[n] = Σ h[k] * x[n - delay - k]
            for (int k = 0; k < hn; k++) {
                int si = baseIdx - k;
                if (si < 0) si += frames;
                const float* fr = pcm + (size_t) si * channels;
                float x;
                if (channels >= 2) {
                    if (tp.channel == 0) x = fr[0];
                    else if (tp.channel == 1) x = fr[1];
                    else x = 0.5f * (fr[0] + fr[1]);
                } else {
                    x = fr[0];
                }
                sumL += g * h.l[k] * x;
                sumR += g * h.r[k] * x;
            }
        }

        if (e->snapBinaural && e->snapRotation != 0.f) {
            double c = cos(ph), s = sin(ph);
            float rl = (float) (sumL * c - sumR * s);
            float rr = (float) (sumL * s + sumR * c);
            sumL = rl;
            sumR = rr;
            ph += rotW;
            if (ph > 2 * PI) ph -= 2 * PI;
            if (ph < -2 * PI) ph += 2 * PI;
        }

        // 只有接近削波时才做 tanh，省掉每样本两次昂贵的超越函数
        if (sumL > 1.f || sumL < -1.f) sumL = tanhf(sumL);
        if (sumR > 1.f || sumR < -1.f) sumR = tanhf(sumR);
        out[n * 2] = sumL;
        out[n * 2 + 1] = sumR;
    }

    e->pos.store((p + numFrames) % frames);
    e->phase = ph;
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
    // 等音频回调彻底退出再返回，避免释放 Engine 时回调还在用
    for (int i = 0; i < 500 && e->callbacks.load() > 0; i++) {
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    e->playing.store(false);
}

// ---------------------------------------------------------------------------
// JNI
// ---------------------------------------------------------------------------

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeCreate(JNIEnv*, jclass) {
    return (jlong) (new Engine());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeLoad(JNIEnv* env, jclass, jlong h, jstring path) {
    Engine* e = (Engine*) h;
    if (!e || e->stream != nullptr) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(path, nullptr);
    FILE* f = fopen(p, "rb");
    env->ReleaseStringUTFChars(path, p);
    if (!f) return JNI_FALSE;
    fseek(f, 0, SEEK_END);
    long sz = ftell(f);
    fseek(f, 0, SEEK_SET);
    if (sz <= 0 || (sz % 8) != 0) { fclose(f); return JNI_FALSE; }
    std::vector<float> buf((size_t) sz / sizeof(float));
    size_t got = fread(buf.data(), 1, sz, f);
    fclose(f);
    if (got != (size_t) sz) return JNI_FALSE;
    std::lock_guard<std::mutex> lk(e->mtx);
    e->pcm = std::move(buf);
    e->channels = 2;
    e->sampleRate = 48000;
    e->pos.store(0);
    e->phase = 0;
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetHrtfDir(JNIEnv* env, jclass, jlong h, jstring dir) {
    Engine* e = (Engine*) h;
    if (!e || e->stream != nullptr) return JNI_FALSE;
    const char* d = env->GetStringUTFChars(dir, nullptr);
    std::string s(d);
    env->ReleaseStringUTFChars(dir, d);
    return loadBank(e, s) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetTap(JNIEnv*, jclass, jlong h,
        jint index, jfloat az, jfloat el, jint delayMs, jfloat gainDb, jint channel, jboolean enabled) {
    Engine* e = (Engine*) h;
    if (!e || index < 0 || index >= MAX_TAPS) return;
    std::lock_guard<std::mutex> lk(e->mtx);
    if (index >= e->tapCount) e->tapCount = index + 1;
    Tap& t = e->taps[index];
    t.az = az; t.el = el; t.delayMs = delayMs; t.gainDb = gainDb;
    t.gainLinear = powf(10.f, gainDb / 20.f);
    if (t.gainLinear > 4.f) t.gainLinear = 4.f;
    t.channel = channel; t.enabled = enabled;
    t.hrir = nearestHrir(e->bank, az, el);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeSetTapCount(JNIEnv*, jclass, jlong h, jint n) {
    Engine* e = (Engine*) h;
    if (!e) return;
    std::lock_guard<std::mutex> lk(e->mtx);
    if (n < 0) n = 0;
    if (n > MAX_TAPS) n = MAX_TAPS;
    e->tapCount = n;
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

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeStart(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return JNI_FALSE;
    e->stopping.store(false);
    if (e->stream) {
        AAudioStream_requestStart(e->stream);
        e->playing.store(true);
        return JNI_TRUE;
    }
    AAudioStreamBuilder* b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK || !b) return JNI_FALSE;
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setSampleRate(b, 48000);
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
    r = AAudioStream_requestStart(stream);
    if (r != AAUDIO_OK) {
        LOGE("requestStart failed: %d", (int) r);
        AAudioStream_close(stream);
        e->stream = nullptr;
        return JNI_FALSE;
    }
    e->playing.store(true);
    e->pos.store(0);
    e->phase = 0;
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeStop(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return;
    stopStreamAndWait(e);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeRewind(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return;
    e->pos.store(0);
    e->phase = 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeIsPlaying(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    return (e && e->playing.load()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativePositionMs(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return 0;
    return (jlong) (e->pos.load() * 1000 / 48000);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_wwlgter_xingbian_core_NativeAudio_nativeRelease(JNIEnv*, jclass, jlong h) {
    Engine* e = (Engine*) h;
    if (!e) return;
    stopStreamAndWait(e);
    delete e;
}
