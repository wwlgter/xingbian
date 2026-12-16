package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.wwlgter.xingbian.core.Task
import java.util.Locale

@Composable
fun TasksScreen(tasks: List<TaskUi>, onCancel: (TaskUi) -> Unit, onOpen: (TaskUi) -> Unit) {
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            Modifier.fillMaxWidth().padding(20.dp, 18.dp, 20.dp, 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("任务", style = T28, modifier = Modifier.weight(1f))
            val done = tasks.count { it.state == Task.State.DONE }
            val total = tasks.count { it.isFinished }
            if (total > 0) Text("完成 $done / $total", style = T13)
        }

        if (tasks.isEmpty()) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier.size(64.dp).clip(RoundedCornerShape(32.dp)).background(Surface2),
                    contentAlignment = Alignment.Center
                ) { AppIcon(R.drawable.ic_list_checks, null, tint = TextLow, size = 26.dp) }
                Spacer(Modifier.height(14.dp))
                Text("还没有转换任务", style = T15)
                Spacer(Modifier.height(5.dp))
                Text("回「转换」页选好文件后开始", style = T11)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(tasks.sortedByDescending { it.id }, key = { it.id }) { t ->
                    TaskRow(t, onCancel, onOpen)
                }
            }
        }
    }
}

@Composable
private fun TaskRow(t: TaskUi, onCancel: (TaskUi) -> Unit, onOpen: (TaskUi) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp)).background(Surface)
            .clickable(enabled = t.state == Task.State.DONE) { onOpen(t) }
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                t.name, style = T15, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                when (t.state) {
                    Task.State.RUNNING -> "${t.percent}%"
                    Task.State.DONE -> "完成"
                    Task.State.FAILED -> "失败"
                    Task.State.CANCELLED -> "已取消"
                    Task.State.SKIPPED -> "跳过"
                    else -> "排队"
                },
                style = T13,
                color = when (t.state) {
                    Task.State.DONE -> Ok
                    Task.State.FAILED -> Bad
                    else -> TextMid
                }
            )
        }
        Spacer(Modifier.height(6.dp))
        val sub = when (t.state) {
            Task.State.RUNNING -> buildString {
                append(t.presetName).append(" → ").append(t.outName)
                if (t.speed > 0) append(" · ").append(String.format(Locale.US, "%.1fx", t.speed))
                if (t.elapsedMs > 0) append(" · ").append(dur(t.elapsedMs))
            }
            Task.State.DONE -> buildString {
                append(t.presetName).append(" → ").append(t.outName)
                append(" · ").append(size(t.outSize)).append(" · ").append(dur(t.elapsedMs))
                if (t.outInfo.isNotEmpty()) append("\n").append(t.outInfo)
            }
            Task.State.FAILED -> t.error ?: "出错了"
            else -> t.presetName
        }
        Text(sub, style = T11, maxLines = 2, overflow = TextOverflow.Ellipsis)

        if (t.state == Task.State.RUNNING) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Line)) {
                Box(
                    Modifier.fillMaxWidth(t.percent / 100f).height(4.dp)
                        .clip(RoundedCornerShape(2.dp)).background(Violet)
                )
            }
        }
        if (t.state == Task.State.RUNNING || t.state == Task.State.WAITING) {
            Spacer(Modifier.height(8.dp))
            Text("取消", style = T11, color = Bad,
                modifier = Modifier.clickable { onCancel(t) }.padding(vertical = 4.dp))
        }
    }
}
