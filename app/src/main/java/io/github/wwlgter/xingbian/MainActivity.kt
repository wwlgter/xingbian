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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import io.github.wwlgter.xingbian.core.Fs
import io.github.wwlgter.xingbian.core.Hrtf
import io.github.wwlgter.xingbian.core.Prefs
import io.github.wwlgter.xingbian.core.Queue
import io.github.wwlgter.xingbian.core.Task
import io.github.wwlgter.xingbian.engine.Presets
import io.github.wwlgter.xingbian.engine.SpatialSpec
import io.github.wwlgter.xingbian.model.Item
import io.github.wwlgter.xingbian.ui.*
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val ctx = LocalContext.current
            val prefs = remember { Prefs(ctx) }
            var themeMode by remember { mutableIntStateOf(prefs.i(Prefs.K_THEME_MODE, 0)) }
            val dark = when (themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            XingTheme(darkTheme = dark) {
                val colors = LocalXingColors.current
                SideEffect {
                    window.statusBarColor = colors.bg.toArgb()
                    window.navigationBarColor = colors.bg.toArgb()
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = !dark
                    controller.isAppearanceLightNavigationBars = !dark
                }
                Root(
                    themeMode = themeMode,
                    onThemeMode = { prefs.put(Prefs.K_THEME_MODE, it); themeMode = it }
                )
            }
        }
    }
}

@Composable
private fun Root(
    themeMode: Int,
    onThemeMode: (Int) -> Unit
) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val prefs = remember { Prefs(ctx) }

    var tab by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<List<Item>>(emptyList()) }
    var preset by remember { mutableStateOf(Presets.byId("audio-best") ?: Presets.all().first()) }
    var spatial by remember { mutableStateOf<SpatialSpec?>(null) }
    var homeLayout by remember { mutableStateOf(HomeLayout.load(prefs)) }

    var showPicker by remember { mutableStateOf(false) }
    var pickerTarget by remember { mutableIntStateOf(0) } // 0 转换 1 编辑 2 3D
    var showPreset by remember { mutableStateOf(false) }
    var showDirPicker by remember { mutableStateOf(false) }
    var showSpatial by remember { mutableStateOf(false) }
    var showConvert by remember { mutableStateOf(false) }
    var showLayout by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Item?>(null) }
    var tasks by remember { mutableStateOf<List<io.github.wwlgter.xingbian.ui.TaskUi>>(emptyList()) }

    LaunchedEffect(Unit) { Hrtf.preload(ctx) }

    // ---------------- 存储权限 ----------------
    var storageOk by remember { mutableStateOf(Fs.directAccessOk()) }

    val legacyPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { storageOk = Fs.directAccessOk() }

    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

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

    // 任务轮询：改成不可变快照，字段变化才会触发重组（以前同一个 Task 对象列表相等，界面不刷新）
    LaunchedEffect(Unit) {
        while (true) {
            val snap = runCatching {
                Queue.get(ctx).all().map { it.toUi() }
            }.getOrDefault(emptyList())
            if (snap != tasks) tasks = snap
            delay(150)
        }
    }

    val busy = tasks.any { it.state == Task.State.RUNNING || it.state == Task.State.WAITING }

    fun ensureStorage(): Boolean {
        if (storageOk) return true
        if (android.os.Build.VERSION.SDK_INT >= 30) {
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
        return false
    }

    fun openPicker(target: Int) {
        if (!ensureStorage()) return
        pickerTarget = target
        showPicker = true
    }

    fun openSpatial() {
        val audio = picked.firstOrNull { it.kind() == Item.Kind.AUDIO && it.file != null }
        if (audio == null) {
            openPicker(2)
        } else {
            showSpatial = true
        }
    }

    fun updateLayout(next: HomeLayout) {
        homeLayout = next
        HomeLayout.save(prefs, next)
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> HomeDashboard(
                        picked = picked,
                        tasks = tasks,
                        layout = homeLayout,
                        onPickFile = { openPicker(0) },
                        onOpenConvert = { showConvert = true },
                        onOpenAudio = { tab = 1 },
                        onOpenVideo = { tab = 1 },
                        onOpenSpatial = { openSpatial() },
                        onOpenPreset = { p -> preset = p; showConvert = true },
                        onOpenTasks = { tab = 2 },
                        onOpenLayout = { showLayout = true }
                    )
                    1 -> EditorHub(
                        picked = picked,
                        onPickFile = { openPicker(1) },
                        onEdit = { item ->
                            if (item.kind() == Item.Kind.IMAGE) {
                                Toast.makeText(ctx, "图片编辑器还没做，先支持音频和视频", Toast.LENGTH_SHORT).show()
                            } else if (item.file == null) {
                                Toast.makeText(ctx, "编辑器目前只支持本地文件", Toast.LENGTH_SHORT).show()
                            } else {
                                editing = item
                            }
                        }
                    )
                    2 -> TasksScreen(
                        tasks = tasks,
                        onCancel = { u -> runCatching { Queue.get(ctx).cancel(u.ref) } },
                        onOpen = { u -> runCatching { Fs.openWith(ctx, u.ref.outFile) } }
                    )
                    else -> SettingsScreen(
                        themeMode = themeMode,
                        onThemeMode = onThemeMode,
                        onPickDir = { showDirPicker = true },
                        onOpenLayout = { showLayout = true }
                    )
                }
            }
            BottomBar(tab) { if (it != tab) { Haptics.light(view); tab = it } }
        }

        if (showConvert) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                ConvertScreen(
                    picked = picked,
                    preset = preset,
                    spatial = spatial,
                    busy = busy,
                    onBack = { showConvert = false },
                    onPick = { openPicker(0) },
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
                            showConvert = false
                            tab = 2
                        }
                    }
                )
            }
        }

        if (showSpatial) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                SpatialEditor(
                    initial = spatial,
                    previewPath = picked.firstOrNull { it.kind() == Item.Kind.AUDIO && it.file != null }
                        ?.file?.absolutePath,
                    denoise = prefs.denoise(),
                    denoiseStrength = prefs.denoiseNr(),
                    loudnorm = prefs.loudnorm(),
                    targetLufs = prefs.lufs(),
                    truePeak = prefs.peak(),
                    onApply = {
                        spatial = it
                        Haptics.medium(view)
                        showSpatial = false
                        if (picked.any { p -> p.kind() == Item.Kind.AUDIO }) showConvert = true
                    },
                    onClose = { showSpatial = false }
                )
            }
        }

        if (showPicker) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                FilePicker(
                    onDone = { list ->
                        val next = (picked + list).distinctBy { p -> p.path() }
                        picked = next
                        showPicker = false
                        when (pickerTarget) {
                            0 -> showConvert = true
                            2 -> {
                                if (next.any { it.kind() == Item.Kind.AUDIO && it.file != null }) showSpatial = true
                                else Toast.makeText(ctx, "先选一个音频文件", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onCancel = { showPicker = false }
                )
            }
        }

        if (showPreset) {
            Box(Modifier.fillMaxSize().background(Scrim).clickable { showPreset = false })
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                PresetSheet(preset, onPick = { preset = it; showPreset = false }, onClose = { showPreset = false })
            }
        }

        if (showDirPicker) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                DirPicker(
                    start = java.io.File(prefs.outDir()),
                    onDone = { d -> prefs.put(Prefs.K_OUT_DIR, d.absolutePath); showDirPicker = false },
                    onCancel = { showDirPicker = false }
                )
            }
        }

        if (showLayout) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                HomeLayoutSettings(
                    layout = homeLayout,
                    onLayoutChange = { updateLayout(it) },
                    onBack = { showLayout = false }
                )
            }
        }

        editing?.let { item ->
            val file = item.file
            if (file != null) {
                Box(Modifier.fillMaxSize().background(Bg)) {
                    if (item.kind() == Item.Kind.VIDEO) {
                        VideoEditor(
                            path = file.absolutePath, displayName = item.name,
                            onClose = { editing = null },
                            onExported = { editing = null; tab = 2 }
                        )
                    } else {
                        AudioEditor(
                            path = file.absolutePath, displayName = item.name,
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
    val items = listOf(
        Triple("首页", R.drawable.ic_house, 0),
        Triple("编辑", R.drawable.ic_square_pen, 1),
        Triple("任务", R.drawable.ic_list_checks, 2),
        Triple("设置", R.drawable.ic_settings, 3)
    )
    Row(
        Modifier.fillMaxWidth().background(Surface).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (label, icon, index) ->
            val selected = index == tab
            Column(
                Modifier.weight(1f)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                    .clickable { onTab(index) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AppIcon(
                    res = icon,
                    contentDescription = label,
                    tint = if (selected) Accent else TextLow,
                    size = 22.dp
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    label,
                    style = T11.copy(
                        color = if (selected) Accent else TextLow,
                        fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal
                    )
                )
            }
        }
    }
}
