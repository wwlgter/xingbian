package io.github.wwlgter.xingbian.core;

import io.github.wwlgter.xingbian.model.Item;

import java.io.File;

/** 队列里的一条任务。 */
public final class Task {

    public enum State { WAITING, RUNNING, DONE, FAILED, CANCELLED, SKIPPED }

    public final long id;
    public final Item item;
    public final String outName;
    public final File outFile;
    public final io.github.wwlgter.xingbian.engine.Spec spec;
    public final String presetName;

    public volatile State state = State.WAITING;
    public volatile int percent;
    public volatile String note = "";
    public volatile String error;
    public volatile double speed;      // 倍速
    public volatile long elapsedMs;
    public volatile long outSize;
    public volatile boolean probed;
    /** 完成时探测输出文件得到的一句事实描述（格式/采样率/声道/码率），给用户看实际质量。 */
    public volatile String outInfo;

    public Task(long id, Item item, String outName, File outFile,
                io.github.wwlgter.xingbian.engine.Spec spec, String presetName) {
        this.id = id;
        this.item = item;
        this.outName = outName;
        this.outFile = outFile;
        this.spec = spec;
        this.presetName = presetName;
    }

    public boolean isFinished() {
        return state == State.DONE || state == State.FAILED
                || state == State.CANCELLED || state == State.SKIPPED;
    }

    public String stateText() {
        switch (state) {
            case WAITING: return "排队中";
            case RUNNING: return percent + "%";
            case DONE: return "完成";
            case FAILED: return "失败";
            case CANCELLED: return "已取消";
            case SKIPPED: return "已跳过";
            default: return "";
        }
    }
}
