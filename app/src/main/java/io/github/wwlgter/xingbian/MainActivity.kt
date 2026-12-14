package io.github.wwlgter.xingbian

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.wwlgter.xingbian.core.Fs
import io.github.wwlgter.xingbian.core.Prefs
import io.github.wwlgter.xingbian.core.Queue
import io.github.wwlgter.xingbian.core.Task
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.model.Item
import io.github.wwlgter.xingbian.ui.*
import kotlinx.coroutines.delay
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { XingTheme { Root() } }
    }
}

@Composable
private fun Root() {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<List<Item>>(emptyList()) }
    var preset by remember { mutableStateOf(Presets.byId("asmr-voice") ?: Presets.all().first()) }
    var surround by remember { mutableIntStateOf(0) }
    var showPicker by remember { mutableStateOf(false) }
    var showPreset by remember { mutableStateOf(false) }
    var showDirPicker by remember { mutableStateOf(false) }
    val view = LocalView.current
    val prefs = remember { Prefs(ctx) }
    var tasks by remember { mutableStateOf<List<Task>>(emptyList()) }

    // 权限
    val needPerm = remember {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) Toast.makeText(ctx, "没给存储权限，读不到文件", Toast.LENGTH_SHORT).show()
    }
    // 通知权限：转换期间靠通知栏显示进度，没有它就看不到进度条
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (needPerm) permLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // 任务轮询：Queue 里的 Task 是原地修改的，靠轮询刷新
    LaunchedEffect(Unit) {
        while (true) {
            tasks = runCatching { Queue.get(ctx).all().toList() }.getOrDefault(emptyList())
            delay(400)
        }
    }

    val busy = tasks.any { it.state == Task.State.RUNNING || it.state == Task.State.WAITING }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> HomeScreen(
                        picked = picked, preset = preset, surround = surround, busy = busy,
                        onPick = { showPicker = true },
                        onRemove = { picked = picked - it },
                        onOpenPreset = { showPreset = true },
                        onSurround = { surround = it; Haptics.light(view) },
                        onStart = {
                            val (list, err) = buildTasks(ctx, picked, preset, surround)
                            if (err != null) {
                                Toast.makeText(ctx, err, Toast.LENGTH_LONG).show()
                            } else {
                                enqueue(ctx, list)
                                Haptics.medium(view)
                                picked = emptyList()
                                tab = 1
                            }
                        }
                    )
                    1 -> TasksScreen(
                        tasks = tasks,
                        onCancel = { runCatching { Queue.get(ctx).cancel(it) } },
                        onOpen = { t -> runCatching { Fs.openWith(ctx, t.outFile) } }
                    )
                    else -> SettingsScreen(onPickDir = { showDirPicker = true })
                }
            }
            BottomBar(tab) { if (it != tab) { Haptics.light(view); tab = it } }
        }

        if (showDirPicker) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                DirPicker(
                    start = File(prefs.outDir()),
                    onDone = { d -> prefs.put(Prefs.K_OUT_DIR, d.absolutePath); showDirPicker = false },
                    onCancel = { showDirPicker = false }
                )
            }
        }
        if (showPicker) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                FilePicker(
                    onDone = { picked = (picked + it).distinctBy { p -> p.path() }; showPicker = false },
                    onCancel = { showPicker = false }
                )
            }
        }
        if (showPreset) {
            Box(Modifier.fillMaxSize().background(Bg.copy(alpha = 0.55f)).clickable { showPreset = false })
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                PresetSheet(preset, onPick = { preset = it; showPreset = false }, onClose = { showPreset = false })
            }
        }
    }
}

@Composable
private fun BottomBar(tab: Int, onTab: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Surface).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf("转换", "任务", "设置").forEachIndexed { i, n ->
            Text(
                n,
                style = if (i == tab) T15.copy(color = Violet) else T13,
                modifier = Modifier.clickable { onTab(i) }.padding(horizontal = 40.dp, vertical = 10.dp)
            )
        }
    }
}
