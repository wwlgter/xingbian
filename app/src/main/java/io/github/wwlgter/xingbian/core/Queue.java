package io.github.wwlgter.xingbian.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback;
import com.arthenica.ffmpegkit.Log;
import com.arthenica.ffmpegkit.LogCallback;
import com.arthenica.ffmpegkit.ReturnCode;
import com.arthenica.ffmpegkit.Statistics;
import com.arthenica.ffmpegkit.StatisticsCallback;

import io.github.wwlgter.xingbian.engine.FfmpegArgs;
import io.github.wwlgter.xingbian.engine.Spec;
import io.github.wwlgter.xingbian.model.Item;
import io.github.wwlgter.xingbian.model.MediaMeta;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** 转换队列：串行执行（避免 8 核同时跑几个转码把内存打爆），带实时进度、可取消、失败可重试。 */
public final class Queue {

    public interface Listener {
        void onTaskChanged(Task t);
        void onQueueIdle(int ok, int fail, int skipped);
    }

    private static Queue instance;

    public static synchronized Queue get(Context ctx) {
        if (instance == null) instance = new Queue(ctx.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final Prefs prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Task> tasks = new CopyOnWriteArrayList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicLong seq = new AtomicLong(1);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile boolean stopRequested;
    private volatile Task current;
    private volatile long currentSessionId;

    private Queue(Context ctx) {
        this.ctx = ctx;
        this.prefs = new Prefs(ctx);
    }

    public void addListener(Listener l) { listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    public List<Task> all() { return new ArrayList<>(tasks); }

    public int waitingCount() {
        int n = 0;
        for (Task t : tasks) if (t.state == Task.State.WAITING) n++;
        return n;
    }

    public boolean isRunning() { return running.get(); }

    public Task currentTask() { return current; }

    public void add(Task t) {
        tasks.add(t);
        notifyChanged(t);
        pump();
    }

    public void addAll(List<Task> ts) {
        tasks.addAll(ts);
        for (Task t : ts) notifyChanged(t);
        pump();
    }

    public void remove(Task t) {
        if (t == current) { cancel(t); return; }
        tasks.remove(t);
    }

    public void clearFinished() {
        for (Task t : tasks) {
            if (t.isFinished()) tasks.remove(t);
        }
    }

    public void cancel(Task t) {
        if (t.state == Task.State.RUNNING) {
            t.state = Task.State.CANCELLED;
            t.note = "正在取消…";
            FFmpegKit.cancel();
            notifyChanged(t);
            return;
        }
        if (t.state == Task.State.WAITING) {
            t.state = Task.State.CANCELLED;
            notifyChanged(t);
        }
    }

    public void cancelAll() {
        stopRequested = true;
        for (Task t : tasks) {
            if (t.state == Task.State.WAITING) {
                t.state = Task.State.CANCELLED;
                notifyChanged(t);
            }
        }
        if (current != null) cancel(current);
    }

    /** 失败/取消的任务重新排队。 */
    public void retry(Task t) {
        if (t.state == Task.State.FAILED || t.state == Task.State.CANCELLED || t.state == Task.State.SKIPPED) {
            t.state = Task.State.WAITING;
            t.percent = 0;
            t.error = null;
            t.note = "";
            t.speed = 0;
            t.elapsedMs = 0;
            notifyChanged(t);
            pump();
        }
    }

    public void retryAllFailed() {
        for (Task t : tasks) {
            if (t.state == Task.State.FAILED) {
                t.state = Task.State.WAITING;
                t.percent = 0;
                t.error = null;
                t.note = "";
                notifyChanged(t);
            }
        }
        pump();
    }

    // ---------------------------------------------------------------- 执行

    private void pump() {
        if (running.get()) return;
        final Task next = firstWaiting();
        if (next == null) {
            fireIdle();
            return;
        }
        if (!running.compareAndSet(false, true)) return;
        stopRequested = false;
        // 拉起前台服务：转码动辄几分钟到几十分钟，用户一定会切走，
        // 没有前台服务进程会被系统回收，转了一半的文件直接报废。
        try { ConvertService.start(ctx); } catch (Exception ignored) { }
        new Thread(new Runnable() {
            public void run() {
                try {
                    runOne(next);
                } finally {
                    running.set(false);
                    current = null;
                    ui.post(new Runnable() { public void run() { pump(); } });
                }
            }
        }, "conv-worker").start();
    }

    private Task firstWaiting() {
        for (Task t : tasks) if (t.state == Task.State.WAITING) return t;
        return null;
    }

    private void runOne(final Task t) {
        current = t;
        t.state = Task.State.RUNNING;
        t.percent = 0;
        t.note = "准备中";
        final long started = System.currentTimeMillis();
        notifyChanged(t);

        // 引擎的淡出起点、容器兼容校验都要靠 MediaInfo，先探测一次
        if (t.spec.info == null) {
            try {
                String in = t.item.file != null ? t.item.file.getAbsolutePath()
                        : io.github.wwlgter.xingbian.engine.Probe.rawInputFor(ctx, t.item);
                if (in != null) {
                    io.github.wwlgter.xingbian.engine.MediaInfo info =
                            io.github.wwlgter.xingbian.engine.Probe.probeInfo(in);
                    if (info != null) {
                        t.spec.info = info;
                        if (t.item.meta == null) {
                            t.item.meta = io.github.wwlgter.xingbian.engine.Probe.toMeta(info);
                        }
                    }
                }
            } catch (Throwable ignored) {
                // 探测失败不阻断转换，只是少了容器校验和淡出起点
            }
        }

        try {
            File outDir = prefs.resolvedOutDir(ctx);
            if (!outDir.exists() && !outDir.mkdirs()) throw new IllegalStateException("输出目录建不了：" + outDir);

            if (t.item.file == null && t.item.uri != null) {
                // SAF 文档：ffmpeg-kit 支持直接读 content://（saf:... 参数），
                // 不用再整份复制到缓存 —— 大视频少一道读写，启动也快。
                String saf = io.github.wwlgter.xingbian.engine.Probe.rawInputFor(ctx, t.item);
                if (saf != null) {
                    t.spec.input = saf;
                    runFfmpeg(t, started, 0);
                } else {
                    // 极少数设备/URI 拿不到 saf 参数时退回拷贝
                    File tmp = new File(ctx.getCacheDir(), "in_" + t.id + "_" + safeName(t.item.name));
                    t.note = "读取源文件";
                    notifyChanged(t);
                    final AtomicBoolean cancelled = new AtomicBoolean(false);
                    Fs.copyUri(ctx, t.item.uri, tmp, new Prober.Progress() {
                        public void onPercent(int p) {
                            t.percent = p / 5; // 读取阶段占 0–19%
                            t.note = "读取源文件 " + p + "%";
                            notifyChanged(t);
                        }
                    }, new Fs.BooleanSupplier() {
                        public boolean get() { return cancelled.get() || stopRequested; }
                    });
                    t.spec.input = tmp.getAbsolutePath();
                    runFfmpeg(t, started, 20);
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            } else {
                if (!t.item.exists()) throw new IllegalStateException("源文件不存在");
                t.spec.input = t.item.file.getAbsolutePath();
                runFfmpeg(t, started, 0);
            }
        } catch (Throwable e) {
            if (t.state != Task.State.CANCELLED) {
                t.state = Task.State.FAILED;
                t.error = humanize(e);
            }
            t.elapsedMs = System.currentTimeMillis() - started;
            cleanupPartial(t);
            notifyChanged(t);
        }
    }

    private void runFfmpeg(final Task t, final long started, final int basePercent) {
        t.note = "转换中";
        notifyChanged(t);
        final int base = Math.max(0, Math.min(90, basePercent));

        final String[] args = FfmpegArgs.build(t.spec);
        final AtomicLong lastTick = new AtomicLong(0);

        FFmpegKit.executeWithArgumentsAsync(args,
                new FFmpegSessionCompleteCallback() {
                    public void apply(FFmpegSession session) {
                        if (ReturnCode.isCancel(session.getReturnCode())) {
                            t.state = Task.State.CANCELLED;
                            cleanupPartial(t);
                        } else if (ReturnCode.isSuccess(session.getReturnCode())) {
                            t.state = Task.State.DONE;
                            t.percent = 100;
                            t.outSize = t.outFile.exists() ? t.outFile.length() : 0;
                            t.note = "完成";
                            t.outInfo = describeOutput(t);
                            Fs.scan(ctx, t.outFile);
                            afterDone(t);
                        } else {
                            t.state = Task.State.FAILED;
                            t.error = tailOfError(session);
                            cleanupPartial(t);
                        }
                        t.elapsedMs = System.currentTimeMillis() - started;
                        notifyChanged(t);
                    }
                },
                new LogCallback() {
                    public void apply(Log log) {
                        // 留着，最后出错时用
                        lastErrorLine = log.getMessage();
                    }
                },
                new StatisticsCallback() {
                    public void apply(Statistics s) {
                        long now = System.currentTimeMillis();
                        if (now - lastTick.get() < 120) return;
                        lastTick.set(now);
                        double time = s.getTime(); // 已处理的输出时长（毫秒）
                        double dur = t.item.meta != null ? t.item.meta.duration * 1000 : 0;
                        if (dur > 0) {
                            // 把已处理时长映射到 base..99，避免读取阶段占的百分比把进度顶飞
                            int p = base + (int) ((99 - base) * Math.min(1.0, time / dur));
                            t.percent = Math.max(t.percent, Math.min(99, p));
                        }
                        t.speed = s.getSpeed();
                        t.elapsedMs = now - started;
                        t.note = "转换中";
                        notifyChanged(t);
                    }
                });

        // executeWithArgumentsAsync 是异步的，这里等它结束
        long guard = 0;
        while (t.state == Task.State.RUNNING && guard < 24L * 3600 * 1000) {
            try { Thread.sleep(100); } catch (InterruptedException ignored) {}
            guard += 100;
            if (t.state != Task.State.RUNNING) break;
        }
        if (t.state == Task.State.RUNNING) {
            // 回调迟迟不来（极少见），按失败处理
            t.state = Task.State.FAILED;
            t.error = "转换超时或无响应";
            cleanupPartial(t);
            notifyChanged(t);
        }
    }

    /** 转换完成后探测输出文件，给用户看「实际输出了什么」。 */
    private String describeOutput(Task t) {
        try {
            if (!t.outFile.isFile()) return "";
            io.github.wwlgter.xingbian.engine.MediaInfo oi =
                    io.github.wwlgter.xingbian.engine.Probe.probeInfo(t.outFile.getAbsolutePath());
            if (oi == null || !oi.hasAudio) return "";
            StringBuilder sb = new StringBuilder();
            sb.append("音频 ").append(oi.audioCodec == null ? "?" : oi.audioCodec.toUpperCase());
            sb.append(" · ").append(oi.sampleRate).append("Hz");
            sb.append(" · ").append(oi.channels).append("声道");
            if (oi.audioBitRate > 0) sb.append(" · ").append(Math.round(oi.audioBitRate / 1000.0)).append("kbps");
            if (oi.audioBitsPerSample > 0) sb.append(" · ").append(oi.audioBitsPerSample).append("bit");
            boolean copy = "copy".equals(t.spec.audioCodec)
                    || ("copy".equals(t.spec.videoCodec) && t.spec.mode == io.github.wwlgter.xingbian.engine.Spec.Mode.REMUX);
            if (copy) sb.append(" · 流复制，未重编码");
            return sb.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    private volatile String lastErrorLine;

    private String tailOfError(FFmpegSession s) {
        try {
            String out = s.getAllLogsAsString();
            if (out != null && out.length() > 0) {
                String[] lines = out.split("\n");
                for (int i = lines.length - 1; i >= 0; i--) {
                    String l = lines[i].trim();
                    if (l.isEmpty()) continue;
                    if (l.contains("Error") || l.contains("error") || l.contains("Invalid")
                            || l.contains("failed") || l.contains("No such")) {
                        return shorten(l);
                    }
                }
                return shorten(lines[lines.length - 1]);
            }
        } catch (Throwable ignored) {
        }
        return lastErrorLine != null ? shorten(lastErrorLine) : "转换失败";
    }

    private static String shorten(String s) {
        String r = s.replaceFirst("^\\[\\w+\\]\\s*", "").trim();
        return r.length() > 90 ? r.substring(0, 90) + "…" : r;
    }

    private static String humanize(Throwable e) {
        String m = e.getMessage();
        if (m == null || m.isEmpty()) m = e.getClass().getSimpleName();
        return shorten(m);
    }

    private static String safeName(String n) {
        return n.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private void cleanupPartial(Task t) {
        if (t.outFile != null && t.outFile.exists() && t.state != Task.State.DONE) {
            //noinspection ResultOfMethodCallIgnored
            t.outFile.delete();
        }
    }

    private void afterDone(Task t) {
        int mode = prefs.afterDone();
        if (mode == 1 && t.item.file != null) {
            //noinspection ResultOfMethodCallIgnored
            t.item.file.delete();
            t.note = "完成（已删除源文件）";
        }
    }

    private void notifyChanged(final Task t) {
        ui.post(new Runnable() {
            public void run() {
                for (Listener l : listeners) l.onTaskChanged(t);
            }
        });
    }

    private void fireIdle() {
        int ok = 0, fail = 0, skip = 0;
        for (Task t : tasks) {
            if (t.state == Task.State.DONE) ok++;
            else if (t.state == Task.State.FAILED) fail++;
            else if (t.state == Task.State.CANCELLED || t.state == Task.State.SKIPPED) skip++;
        }
        final int fok = ok, ffail = fail, fskip = skip;
        ui.post(new Runnable() {
            public void run() {
                for (Listener l : listeners) l.onQueueIdle(fok, ffail, fskip);
            }
        });
        try { ConvertService.stop(ctx); } catch (Exception ignored) { }
    
    }
}
