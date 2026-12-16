package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.core.Task

/**
 * 任务页/首页用的不可变快照。
 *
 * Task 本身是可变对象（后台线程改字段），Compose 拿到的列表里如果还是同一批 Task，
 * 列表相等就不会重组 —— 进度条永远停在第一格。所以每帧改成这个快照数据类，
 * 任何字段变了都会触发刷新。
 */
data class TaskUi(
    val id: Long,
    val name: String,
    val state: Task.State,
    val percent: Int,
    val note: String,
    val error: String?,
    val speed: Double,
    val elapsedMs: Long,
    val outSize: Long,
    val outName: String,
    val presetName: String,
    val outInfo: String,
    val ref: Task
) {
    val isFinished: Boolean
        get() = state == Task.State.DONE || state == Task.State.FAILED ||
                state == Task.State.CANCELLED || state == Task.State.SKIPPED
}

fun Task.toUi(): TaskUi = TaskUi(
    id = id,
    name = item.name,
    state = state,
    percent = percent,
    note = note,
    error = error,
    speed = speed,
    elapsedMs = elapsedMs,
    outSize = outSize,
    outName = outName,
    presetName = presetName,
    outInfo = outInfo ?: "",
    ref = this
)
