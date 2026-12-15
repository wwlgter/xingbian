package io.github.wwlgter.xingbian

import android.Manifest
import android.content.Intent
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
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.engine.SpatialSpec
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
    var spatial by remember { mutableStateOf<SpatialSpec?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    var showPreset by remember { mutableStateOf(false) }
    var showDirPicker by remember { mutableStateOf(false) }
    var showSpatial by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Item?>(null) }
    val view = LocalView.current
    val prefs = remember { Prefs(ctx) }
    LaunchedEffect(Unit) { Hrtf.preload(ctx) }
    var tasks by remember { mutableStateOf<List<Task>>(emptyList()) }

    // ---------------- 存储权限 ----------------
    // Android 11+：READ_EXTERNAL_STORAGE 只覆盖媒体，要读 /sdcard 下任意文件
    // （包括别人放的、Download 里的、各种 App 目录）必须拿「所有文件访问权限」。
    // Android 10 及以下：靠 READ/WRITE_EXTERNAL_STORAGE，加上 manifest 里的
    // requestLegacyExternalStorage 才能绕过分区存储。
    var storageOk by remember { mutableStateOf(Fs.directAccessOk()) }

    val legacyPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { storageOk = Fs.directAccessOk() }

    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // 从系统设置页回来后重新检查
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) storageOk = Fs.directAccessOk()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT < 30) {
            val need = ArrayList<String>()
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            if (need.isNotEmpty()) legacyPermLauncher.launch(need.toTypedArray())
        }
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
                        picked = picked, preset = preset, spatial = spatial, busy = busy,
                        onPick = {
                            if (storageOk) showPicker = true
                            else if (android.os.Build.VERSION.SDK_INT >= 30) {
                                runCatching {
                                    ctx.startActivity(Intent(
                                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        android.net.Uri.parse("package:" + ctx.packageName)
                                    ))
                                }
                                Toast.makeText(ctx, "请打开「所有文件访问权限」，否则看不到文件", Toast.LENGTH_LONG).show()
                            } else {
                                legacyPermLauncher.launch(arrayOf(
                                    Manifest.permission.READ_EXTERNAL_STORAGE,
                                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                                ))
                            }
                        },
                        onRemove = { picked = picked - it },
                        onOpenPreset = { showPreset = true },
                        onOpenSpatial = { showSpatial = true },
                        onStart = {
                            val (list, err) = buildTasks(ctx, picked, preset, spatial)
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
                    1 -> EditorHub(
                        picked = picked,
                        onPickFile = { showPicker = true },
                        onEdit = { item ->
                            if (item.kind() == Item.Kind.IMAGE)
                                Toast.makeText(ctx, "图片编辑器还没做，先支持音频和视频", Toast.LENGTH_SHORT).show()
                            else editing = item
                        }
                    )
                    2 -> TasksScreen(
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
        if (showSpatial) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                SpatialEditor(
                    initial = spatial,
                    previewPath = picked.firstOrNull()?.let {
                        if (it.file != null) it.file!!.absolutePath else null
                    },
                    onApply = { spatial = it; Haptics.medium(view); showSpatial = false },
                    onClose = { showSpatial = false }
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
        editing?.let { it ->
            val input = if (it.file != null) it.file.absolutePath else runCatching { io.github.wwlgter.xingbian.engine.Probe.rawInputFor(ctx, it) }.getOrNull()
            if (input != null) {
                Box(Modifier.fillMaxSize().background(Bg)) {
                    if (it.kind() == Item.Kind.VIDEO) {
                        VideoEditor(
                            path = input, displayName = it.name,
                            onClose = { editing = null },
                            onExported = { editing = null; tab = 2 }
                        )
                    } else {
                        AudioEditor(
                            path = input, displayName = it.name,
                            onClose = { editing = null },
                            onExported = { editing = null; tab = 2 }
                        )
                    }
                }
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
        listOf("转换", "编辑", "任务", "设置").forEachIndexed { i, n ->
            Text(
                n,
                style = if (i == tab) T15.copy(color = Violet) else T13,
                modifier = Modifier.clickable { onTab(i) }.padding(horizontal = 40.dp, vertical = 10.dp)
            )
        }
    }
}
