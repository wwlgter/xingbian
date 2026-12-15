package io.github.wwlgter.xingbian.ui

import android.content.Context
import android.graphics.Color as AndroidColor
import android.opengl.GLSurfaceView
import android.view.Choreographer
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.filament.Engine
import com.google.android.filament.LightManager
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.Manipulator
import com.google.android.filament.utils.ModelViewer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 真 3D 人头：Filament 渲染 Lee Perry-Smith 头扫描（已改成哑光深灰、半透明）。
 * 背景透明，好让 Compose 在前后叠气场/磁场。
 */
private class HeadHolder {
    private var engine: Engine? = null
    private var uiHelper: UiHelper? = null
    private var viewer: ModelViewer? = null
    private var fillLight: Int = 0
    private var textureView: TextureView? = null
    private var frameCallback: Choreographer.FrameCallback? = null
    private var released = false

    fun create(ctx: Context): TextureView {
        val tv = TextureView(ctx)
        tv.isOpaque = false
        tv.setBackgroundColor(AndroidColor.TRANSPARENT)
        textureView = tv
        try {
            val e = Engine.create()
            val ui = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
            // 透明背景：需要非不透明 swapchain，并用 TextureView（不会盖住 Compose 叠层）
            ui.setOpaque(false)
            val manipulator = Manipulator.Builder()
                .targetPosition(0f, 0f, 0f)
                .orbitHomePosition(0f, 0.12f, 2.7f)
                .viewport(1, 1)
                .fovDegrees(40f)
                .build(Manipulator.Mode.ORBIT)
            val v = ModelViewer(tv, e, ui, manipulator)
            v.renderer.clearOptions.clear = true
            v.renderer.clearOptions.clearColor = floatArrayOf(0f, 0f, 0f, 0f)
            // 把默认灯调成从右前上方打过来，再补一盏左前补光
            val lm = e.lightManager
            val keyInstance = lm.getInstance(v.light)
            lm.setDirection(keyInstance, -0.38f, -0.48f, -0.79f)
            lm.setIntensity(keyInstance, 90000f)
            val fill = e.entityManager.create()
            LightManager.Builder(LightManager.Type.DIRECTIONAL)
                .color(0.82f, 0.84f, 0.9f)
                .intensity(26000f)
                .direction(0.55f, -0.15f, -0.82f)
                .castShadows(false)
                .build(e, fill)
            v.scene.addEntity(fill)
            fillLight = fill

            val bytes = ctx.assets.open("models/head.glb").use { it.readBytes() }
            val direct = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            direct.put(bytes)
            direct.rewind()
            v.loadModelGlb(direct)
            v.transformToUnitCube()
            v.view.isPostProcessingEnabled = false

            val choreographer = Choreographer.getInstance()
            val cb = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    if (released) return
                    viewer?.render(frameTimeNanos)
                    choreographer.postFrameCallback(this)
                }
            }
            frameCallback = cb
            choreographer.postFrameCallback(cb)

            engine = e
            uiHelper = ui
            viewer = v
        } catch (t: Throwable) {
            release()
        }
        return tv
    }

    fun release() {
        released = true
        try { frameCallback?.let { Choreographer.getInstance().removeFrameCallback(it) } } catch (_: Throwable) {}
        frameCallback = null
        val v = viewer
        val e = engine
        try { v?.destroyModel() } catch (_: Throwable) {}
        try { uiHelper?.detach() } catch (_: Throwable) {}
        try { if (v != null && e != null) e.destroyRenderer(v.renderer) } catch (_: Throwable) {}
        try { if (v != null && e != null) e.destroyView(v.view) } catch (_: Throwable) {}
        try { if (v != null && e != null) e.destroyScene(v.scene) } catch (_: Throwable) {}
        try { e?.destroy() } catch (_: Throwable) {}
        viewer = null; uiHelper = null; engine = null; textureView = null
    }
}

@Composable
fun FilamentHead(modifier: Modifier = Modifier) {
    val holder = remember { HeadHolder() }
    DisposableEffect(Unit) {
        onDispose { holder.release() }
    }
    AndroidView(
        factory = { ctx -> holder.create(ctx) },
        modifier = modifier
    )
}
