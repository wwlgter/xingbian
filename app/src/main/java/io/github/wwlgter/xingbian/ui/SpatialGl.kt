package io.github.wwlgter.xingbian.ui

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import io.github.wwlgter.xingbian.engine.SpatialSpec
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * 3D 声场的实时渲染：系统自带 OpenGL ES（不引 Filament、不预渲染图片）。
 *
 * 整个场景（半透明人头、球壳、场线、粒子、旋转弧、声源标记）都在同一个 GL 场景里，
 * 有真实的深度、光照和半透明混合，所以前后遮挡关系是对的。
 * 触摸：按在声源上拖 = 改方位/仰角；空白处拖 = 转视角；双指 = 缩放。
 */
internal object SpatialMath {
    const val CENTER_Y = 0.24f
    const val RADIUS = 0.63f
    private const val EAR_X = 0.317f
    private const val EAR_Y = 0.243f
    private const val EAR_Z = -0.02f

    /** 方位/仰角 → 世界坐标（0° 正面，90° 右）。 */
    fun sourcePoint(az: Double, el: Double, out: FloatArray) {
        val ce = cos(Math.toRadians(el)).toFloat()
        out[0] = (sin(Math.toRadians(az)) * ce).toFloat() * RADIUS
        out[1] = CENTER_Y + sin(Math.toRadians(el)).toFloat() * RADIUS
        out[2] = (cos(Math.toRadians(az)) * ce).toFloat() * RADIUS
    }

    fun earPoint(left: Boolean, out: FloatArray) {
        out[0] = if (left) -EAR_X else EAR_X
        out[1] = EAR_Y
        out[2] = EAR_Z
    }

    /** mvp = projection * view * orbit * world。 */
    fun buildMvp(mvp: FloatArray, w: Int, h: Int, yaw: Float, pitch: Float, zoom: Float) {
        val aspect = w.toFloat() / max(1, h)
        val proj = FloatArray(16)
        val view = FloatArray(16)
        val scene = FloatArray(16)
        val tmp = FloatArray(16)
        Matrix.perspectiveM(proj, 0, 38f, aspect, 0.05f, 20f)
        val eyeZ = 2.20f / zoom
        Matrix.setLookAtM(view, 0, 0f, 0.02f, eyeZ, 0f, 0.05f, 0f, 0f, 1f, 0f)
        Matrix.setIdentityM(scene, 0)
        Matrix.translateM(scene, 0, 0f, CENTER_Y, 0f)
        Matrix.rotateM(scene, 0, pitch, 1f, 0f, 0f)
        Matrix.rotateM(scene, 0, yaw, 0f, 1f, 0f)
        Matrix.translateM(scene, 0, 0f, -CENTER_Y, 0f)
        Matrix.multiplyMM(tmp, 0, view, 0, scene, 0)
        Matrix.multiplyMM(mvp, 0, proj, 0, tmp, 0)
    }

    /** 世界点 → 屏幕像素，返回 null 表示在相机后面。 */
    fun projectToScreen(mvp: FloatArray, x: Float, y: Float, z: Float, w: Int, h: Int): FloatArray? {
        val v = floatArrayOf(x, y, z, 1f)
        val r = FloatArray(4)
        Matrix.multiplyMV(r, 0, mvp, 0, v, 0)
        if (r[3] <= 0.0001f) return null
        val nx = r[0] / r[3]
        val ny = r[1] / r[3]
        return floatArrayOf((nx * 0.5f + 0.5f) * w, (1f - (ny * 0.5f + 0.5f)) * h, r[3])
    }
}

internal class GlTap(
    val az: Double, val el: Double, val specIndex: Int,
    val motion: Int = 0, val motionSpeed: Float = 60f,
    val motionRange: Float = 90f, val motionPeriod: Float = 4f, val motionPhase: Float = 0f
)

/** 单个声源在时间 t（秒）的附加方位角（度）；与 C++/导出同一公式。 */
internal fun glMotionDeg(tap: GlTap, tSec: Double): Double =
    when (tap.motion) {
        1 -> tap.motionSpeed.toDouble() * tSec
        2 -> -tap.motionSpeed.toDouble() * tSec
        3 -> {
            val p = if (tap.motionPeriod > 0f) tap.motionPeriod.toDouble() else 4.0
            tap.motionRange.toDouble() * sin(2.0 * Math.PI * tSec / p + tap.motionPhase.toDouble() * Math.PI / 180.0)
        }
        4 -> {
            val p = if (tap.motionPeriod > 0f) tap.motionPeriod.toDouble() else 4.0
            tap.motionRange.toDouble() * 0.5 * (1.0 - cos(2.0 * Math.PI * tSec / p + tap.motionPhase.toDouble() * Math.PI / 180.0))
        }
        else -> 0.0
    }

internal class GlScene(
    val taps: List<GlTap> = emptyList(),
    val selected: Int = 0,
    val playing: Boolean = false,
    val rotationDegPerSec: Double = 0.0
)

internal class SpatialGlView(context: Context) : GLSurfaceView(context), ScaleGestureDetector.OnScaleGestureListener {
    private val density = resources.displayMetrics.density
    private val renderer = SpatialGlRenderer(context, density)

    @Volatile var scene: GlScene = GlScene()
    @Volatile var bgColor: Int = 0xFFF5F2EB.toInt()
    @Volatile var accentColor: Int = 0xFF1C1C1A.toInt()
    @Volatile var greyColor: Int = 0xFF5E5B53.toInt()
    @Volatile var yaw: Float = 0f
    @Volatile var pitch: Float = 0f
    @Volatile var zoom: Float = 1f
    var lastFocusToken: Int = 0

    var onSelect: ((Int) -> Unit)? = null
    var onMove: ((Int, Float, Float) -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(context, this)
    private var activeTap = -1
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        preserveEGLContextOnPause = true
        renderer.attach(this)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        setOnTouchListener { _, ev -> handleTouch(ev); true }
    }

    fun pushScene(spec: SpatialSpec, selected: Int, playing: Boolean) {
        val taps = ArrayList<GlTap>()
        var sel = 0
        for (i in spec.taps.indices) {
            val t = spec.taps[i]
            if (!t.enabled) continue
            if (i == selected) sel = taps.size
            taps.add(GlTap(t.azimuth, t.elevation, i, t.motion.ordinal,
                t.motionSpeed.toFloat(), t.motionRange.toFloat(),
                t.motionPeriod.toFloat(), t.motionPhase.toFloat()))
        }
        scene = GlScene(taps, if (taps.isEmpty()) 0 else sel, playing, spec.rotationDegPerSec)
    }

    /** 把视角转向某个方位（添加/复制的声源有时在背面，不转过去看不到）。 */
    fun focusOn(az: Double) {
        yaw = ((-az / 2.0) % 360.0).toFloat()
        pitch = 0f
        renderer.needsFrame = true
    }

    private fun mvpNow(): FloatArray {
        val m = FloatArray(16)
        SpatialMath.buildMvp(m, width.coerceAtLeast(1), height.coerceAtLeast(1), yaw, pitch, zoom)
        return m
    }

    private fun hitTest(x: Float, y: Float): Int {
        val sc = scene
        if (sc.taps.isEmpty() || width == 0 || height == 0) return -1
        val mvp = mvpNow()
        val pt = FloatArray(3)
        var best = -1
        val hitR = 40f * density
        val hitR2 = hitR * hitR
        var bestD = hitR2
        var selectedHit = -1
        val nowSec = renderer.animTimeSec()
        sc.taps.forEachIndexed { i, t ->
            SpatialMath.sourcePoint(t.az + glMotionDeg(t, nowSec), t.el, pt)
            val p = SpatialMath.projectToScreen(mvp, pt[0], pt[1], pt[2], width, height) ?: return@forEachIndexed
            val dx = p[0] - x
            val dy = p[1] - y
            val d = dx * dx + dy * dy
            if (d < bestD) { bestD = d; best = i }
            // 声源挤在一起时优先拖当前选中的那个，避免点到旁边
            if (i == sc.selected && d < hitR2) selectedHit = i
        }
        return if (selectedHit >= 0) selectedHit else best
    }

    private fun handleTouch(ev: MotionEvent) {
        scaleDetector.onTouchEvent(ev)
        val sc = scene
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeTap = hitTest(ev.x, ev.y)
                if (activeTap >= 0 && activeTap < sc.taps.size) {
                    onSelect?.invoke(sc.taps[activeTap].specIndex)
                }
                lastX = ev.x; lastY = ev.y
                downX = ev.x; downY = ev.y
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                activeTap = -1
            }
            MotionEvent.ACTION_MOVE -> {
                if (ev.pointerCount > 1) { lastX = ev.x; lastY = ev.y; return }
                if (activeTap >= 0 && activeTap < sc.taps.size) {
                    val dx = ev.x - lastX
                    val dy = ev.y - lastY
                    val k = min(width, height).coerceAtLeast(1) * 0.38f
                    val dAz = (dx / k * 57.2958f)
                    val dEl = -(dy / k * 57.2958f)
                    if (activeTap < sc.taps.size) {
                        onMove?.invoke(sc.taps[activeTap].specIndex, dAz, dEl)
                    }
                    // 本地也先动一下，避免下一帧回来前闪烁
                    if (abs(dx) > 0.1f || abs(dy) > 0.1f) {
                        val moved = sc.taps.toMutableList()
                        val t = moved.getOrNull(activeTap)
                        if (t != null) {
                            moved[activeTap] = GlTap(
                                ((t.az + dAz) % 360.0 + 360.0) % 360.0,
                                (t.el + dEl).coerceIn(-90.0, 90.0),
                                t.specIndex
                            )
                            scene = GlScene(moved, sc.selected, sc.playing, sc.rotationDegPerSec)
                        }
                    }
                } else if (ev.pointerCount == 1) {
                    val dx = ev.x - lastX
                    val dy = ev.y - lastY
                    yaw = (yaw + dx * 0.35f) % 360f
                    pitch = (pitch + dy * 0.3f).coerceIn(-55f, 55f)
                    renderer.needsFrame = true
                }
                lastX = ev.x; lastY = ev.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // 轻点空白 = 回正视角
                if (activeTap < 0 && ev.actionMasked == MotionEvent.ACTION_UP) {
                    val mvx = ev.x - downX
                    val mvy = ev.y - downY
                    if (mvx * mvx + mvy * mvy < (8f * density) * (8f * density)) {
                        yaw = 0f; pitch = 0f
                    }
                }
                activeTap = -1
            }
        }
    }

    override fun onScale(detector: ScaleGestureDetector): Boolean {
        zoom = (zoom * detector.scaleFactor).coerceIn(1f, 2.4f)
        return true
    }

    override fun onScaleBegin(detector: ScaleGestureDetector): Boolean = true
    override fun onScaleEnd(detector: ScaleGestureDetector) {}
}

internal class SpatialGlRenderer(
    private val context: Context,
    private val density: Float
) : GLSurfaceView.Renderer {

    @Volatile var needsFrame = true

    private var view: SpatialGlView? = null
    private var w = 1
    private var h = 1

    // programs
    private var colorProg = 0
    private var meshProg = 0
    private var markerProg = 0
    private var sphereVbo = 0
    private var sphereCount = 0
    private var fieldBuffer: FloatBuffer = FloatBuffer.allocate(1)
    private var particleBuffer: FloatBuffer = FloatBuffer.allocate(1)
    private var markerPos: FloatBuffer = FloatBuffer.allocate(1)
    private var markerLocal: FloatBuffer = FloatBuffer.allocate(1)
    private var markerFlags: FloatBuffer = FloatBuffer.allocate(1)
    private var arcBuffer: FloatBuffer = FloatBuffer.allocate(1)
    private var arcCount = 0

    // head
    private var headVboPos = 0
    private var headVboNrm = 0
    private var headIbo: ShortBuffer? = null
    private var headIndexCount = 0
    private var headLoaded = false

    // cached locations
    private var cPosColor = 0; private var cMvpColor = 0; private var cColor = 0
    private var cPtColor = 0; private var cRoundColor = 0
    private var hPos = 0; private var hNrm = 0; private var hMvp = 0; private var hModel = 0
    private var hEye = 0; private var hAlpha = 0; private var hBase = 0
    private var mPos = 0; private var mLocal = 0; private var mFlags = 0; private var mColor = 0
    private var mSel = 0

    private var startNs = System.nanoTime()
    fun animTimeSec(): Double = (System.nanoTime() - startNs) / 1_000_000_000.0

    fun attach(v: SpatialGlView) { view = v }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.96f, 0.95f, 0.92f, 1f)
        colorProg = buildProgram(
            "attribute vec3 aPos;uniform mat4 uMvp;uniform float uPointSize;void main(){gl_Position=uMvp*vec4(aPos,1.0);gl_PointSize=uPointSize;}",
            "precision mediump float;uniform vec4 uColor;uniform float uRound;void main(){if(uRound>0.5){vec2 p=gl_PointCoord-0.5;if(dot(p,p)>0.25)discard;}gl_FragColor=uColor;}"
        )
        meshProg = buildProgram(
            "attribute vec3 aPos;attribute vec3 aNrm;uniform mat4 uMvp;uniform mat4 uModel;uniform vec3 uEye;varying vec3 vN;varying vec3 vV;void main(){vec4 wp=uModel*vec4(aPos,1.0);gl_Position=uMvp*vec4(aPos,1.0);vN=(uModel*vec4(aNrm,0.0)).xyz;vV=uEye-wp.xyz;}",
            "precision mediump float;varying vec3 vN;varying vec3 vV;uniform float uAlpha;uniform vec3 uBase;void main(){vec3 n=normalize(vN);vec3 v=normalize(vV);float d1=max(dot(n,normalize(vec3(-0.45,0.55,0.7))),0.0);float d2=max(dot(n,normalize(vec3(0.6,0.1,0.4))),0.0);float rim=pow(1.0-abs(dot(n,v)),3.0);vec3 c=uBase*(0.28+0.72*d1+0.22*d2)+vec3(0.35)*rim;gl_FragColor=vec4(c,uAlpha);}"
        )
        markerProg = buildProgram(
            "attribute vec2 aPos;attribute vec2 aLocal;attribute vec2 aFlags;varying vec2 vLocal;varying vec2 vFlags;void main(){gl_Position=vec4(aPos,0.0,1.0);vLocal=aLocal;vFlags=aFlags;}",
            "precision mediump float;varying vec2 vLocal;varying vec2 vFlags;uniform vec4 uColor;uniform vec4 uSel;void main(){float r=length(vLocal);float disc=1.0-smoothstep(0.78,0.92,r);float ring=(1.0-smoothstep(0.0,0.07,abs(r-0.95)))*vFlags.x;float a=max(disc*0.92,ring);vec4 c=mix(uColor,uSel,vFlags.x);if(a<0.01)discard;gl_FragColor=vec4(c.rgb,c.a*a*vFlags.y);}"
        )
        cPosColor = GLES20.glGetAttribLocation(colorProg, "aPos")
        cMvpColor = GLES20.glGetUniformLocation(colorProg, "uMvp")
        cColor = GLES20.glGetUniformLocation(colorProg, "uColor")
        cPtColor = GLES20.glGetUniformLocation(colorProg, "uPointSize")
        cRoundColor = GLES20.glGetUniformLocation(colorProg, "uRound")
        hPos = GLES20.glGetAttribLocation(meshProg, "aPos")
        hNrm = GLES20.glGetAttribLocation(meshProg, "aNrm")
        hMvp = GLES20.glGetUniformLocation(meshProg, "uMvp")
        hModel = GLES20.glGetUniformLocation(meshProg, "uModel")
        hEye = GLES20.glGetUniformLocation(meshProg, "uEye")
        hAlpha = GLES20.glGetUniformLocation(meshProg, "uAlpha")
        hBase = GLES20.glGetUniformLocation(meshProg, "uBase")
        mPos = GLES20.glGetAttribLocation(markerProg, "aPos")
        mLocal = GLES20.glGetAttribLocation(markerProg, "aLocal")
        mFlags = GLES20.glGetAttribLocation(markerProg, "aFlags")
        mColor = GLES20.glGetUniformLocation(markerProg, "uColor")
        mSel = GLES20.glGetUniformLocation(markerProg, "uSel")

        buildSphere()
        loadHead()
        fieldBuffer = newFloatBuffer(24 * 2 * 21 * 6 * 3)
        particleBuffer = newFloatBuffer(24 * 2 * 6 * 3)
        markerPos = newFloatBuffer(24 * 6 * 2)
        markerLocal = newFloatBuffer(24 * 6 * 2)
        markerFlags = newFloatBuffer(24 * 6 * 2)
        arcBuffer = newFloatBuffer(3 * 24 * 2 * 3)
    }

    private fun newFloatBuffer(n: Int): FloatBuffer {
        val b = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        return b
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        w = max(1, width); h = max(1, height)
        GLES20.glViewport(0, 0, w, h)
    }

    private fun buildSphere() {
        val data = ArrayList<Float>()
        val r = SpatialMath.RADIUS
        val cy = SpatialMath.CENTER_Y
        // 三条纬线
        for (el in listOf(-38.0, 0.0, 38.0)) {
            val y = cy + (r * sin(Math.toRadians(el))).toFloat()
            val rr = (r * cos(Math.toRadians(el))).toFloat()
            var i = 0
            while (i < 64) {
                val a0 = i / 64f * 6.2831855f
                val a1 = (i + 1) / 64f * 6.2831855f
                data.add(rr * cos(a0)); data.add(y); data.add(rr * sin(a0))
                data.add(rr * cos(a1)); data.add(y); data.add(rr * sin(a1))
                i++
            }
        }
        // 六条经线
        var k = 0
        while (k < 6) {
            val a = k * 3.1415927f / 6f
            var j = 0
            while (j < 40) {
                val e0 = -1.2f + j / 40f * 2.4f
                val e1 = -1.2f + (j + 1) / 40f * 2.4f
                data.add(sin(a) * cos(e0) * r); data.add(cy + sin(e0) * r); data.add(cos(a) * cos(e0) * r)
                data.add(sin(a) * cos(e1) * r); data.add(cy + sin(e1) * r); data.add(cos(a) * cos(e1) * r)
                j++
            }
            k++
        }
        sphereCount = data.size / 3
        val buf = newFloatBuffer(data.size).also { it.put(data.toFloatArray()); it.position(0) }
        val b = IntArray(1)
        GLES20.glGenBuffers(1, b, 0)
        sphereVbo = b[0]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, sphereVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, data.size * 4, buf, GLES20.GL_STATIC_DRAW)
    }

    private fun loadHead() {
        try {
            val bytes = context.assets.open("models/head.bin").use { it.readBytes() }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4); bb.get(magic)
            if (String(magic) != "XBHD") return
            val ver = bb.getInt()
            val vc = bb.getInt()
            val ic = bb.getInt()
            if (ver != 1) return
            val posBytes = vc * 3 * 4
            val pos = ByteBuffer.allocateDirect(posBytes).order(ByteOrder.LITTLE_ENDIAN)
            pos.put(bytes, bb.position(), posBytes)
            bb.position(bb.position() + posBytes)
            val nrmBytes = vc * 3 * 4
            val nrm = ByteBuffer.allocateDirect(nrmBytes).order(ByteOrder.LITTLE_ENDIAN)
            nrm.put(bytes, bb.position(), nrmBytes)
            bb.position(bb.position() + nrmBytes)
            val idx = ByteBuffer.allocateDirect(ic * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            for (i in 0 until ic) idx.put(bb.getShort())
            idx.position(0)
            pos.position(0); nrm.position(0)
            val b = IntArray(2)
            GLES20.glGenBuffers(2, b, 0)
            headVboPos = b[0]; headVboNrm = b[1]
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, headVboPos)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, posBytes, pos, GLES20.GL_STATIC_DRAW)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, headVboNrm)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, nrmBytes, nrm, GLES20.GL_STATIC_DRAW)
            headIbo = idx
            headIndexCount = ic
            headLoaded = true
        } catch (t: Throwable) {
            headLoaded = false
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val v = view
        val now = System.nanoTime()
        val t = (now - startNs).toFloat() / 1_000_000_000f
        val bg = v?.bgColor ?: 0xFFF5F2EB.toInt()
        GLES20.glClearColor(
            ((bg shr 16) and 0xFF) / 255f,
            ((bg shr 8) and 0xFF) / 255f,
            (bg and 0xFF) / 255f,
            1f
        )
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (v == null) return
        val sc = v.scene
        val accent = v.accentColor
        val grey = v.greyColor
        val accentF = floatArrayOf(((accent shr 16) and 0xFF) / 255f, ((accent shr 8) and 0xFF) / 255f, (accent and 0xFF) / 255f, 1f)
        val greyF = floatArrayOf(((grey shr 16) and 0xFF) / 255f, ((grey shr 8) and 0xFF) / 255f, (grey and 0xFF) / 255f, 1f)

        val mvp = FloatArray(16)
        SpatialMath.buildMvp(mvp, w, h, v.yaw, v.pitch, v.zoom)

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        val pulse = if (sc.playing) 0.86f + 0.14f * sin(t * 4.2f) else 1f

        // 1) 球壳线
        GLES20.glUseProgram(colorProg)
        GLES20.glUniformMatrix4fv(cMvpColor, 1, false, mvp, 0)
        GLES20.glUniform1f(cPtColor, 1f)
        GLES20.glUniform1f(cRoundColor, 0f)
        GLES20.glLineWidth(1f)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, sphereVbo)
        GLES20.glEnableVertexAttribArray(cPosColor)
        GLES20.glVertexAttribPointer(cPosColor, 3, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glUniform4f(cColor, greyF[0], greyF[1], greyF[2], 0.20f * pulse)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, sphereCount)

        // 2) 场线（ribbon）+ 粒子
        val fieldCount = buildField(sc, mvp, accentF, greyF, t, pulse, w, h)
        if (fieldCount > 0) {
            fieldBuffer.position(0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glVertexAttribPointer(cPosColor, 3, GLES20.GL_FLOAT, false, 0, fieldBuffer)
            GLES20.glUniform4f(cColor, 1f, 1f, 1f, 1f)
            // 颜色直接烘进顶点 alpha（每个顶点 3 分量 + 颜色用 uniform 太麻烦），这里用统一颜色：
            // 选中高亮在标记上体现，场线统一低透明度
            GLES20.glUniform1f(cRoundColor, 0f)
            GLES20.glUniform4f(cColor, greyF[0], greyF[1], greyF[2], 0.20f * pulse)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, fieldCount)
            // 选中声源的场线再画一层强调色
            val selCount = buildFieldSelected(sc, mvp, accentF, t, pulse)
            if (selCount > 0) {
                fieldBuffer.position(0)
                GLES20.glVertexAttribPointer(cPosColor, 3, GLES20.GL_FLOAT, false, 0, fieldBuffer)
                GLES20.glUniform4f(cColor, accentF[0], accentF[1], accentF[2], 0.55f * pulse)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, selCount)
            }
        }
        if (sc.playing) {
            val pc = buildParticles(sc, mvp, accentF, greyF, t)
            if (pc > 0) {
                particleBuffer.position(0)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
                GLES20.glVertexAttribPointer(cPosColor, 3, GLES20.GL_FLOAT, false, 0, particleBuffer)
                GLES20.glUniform1f(cRoundColor, 1f)
                GLES20.glUniform1f(cPtColor, 8f * density)
                GLES20.glUniform4f(cColor, accentF[0], accentF[1], accentF[2], 0.8f)
                GLES20.glDrawArrays(GLES20.GL_POINTS, 0, pc)
            }
        }

        // 3) 旋转弧
        if (sc.rotationDegPerSec != 0.0) {
            val ac = buildArcs(sc, mvp, t, accentF)
            if (ac > 0) {
                arcBuffer.position(0)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
                GLES20.glVertexAttribPointer(cPosColor, 3, GLES20.GL_FLOAT, false, 0, arcBuffer)
                GLES20.glUniform1f(cRoundColor, 0f)
                GLES20.glUniform4f(cColor, accentF[0], accentF[1], accentF[2], 0.30f * pulse)
                GLES20.glDrawArrays(GLES20.GL_LINES, 0, ac)
            }
        }

        // 4) 头
        if (headLoaded) {
            GLES20.glUseProgram(meshProg)
            GLES20.glEnable(GLES20.GL_CULL_FACE)
            GLES20.glCullFace(GLES20.GL_BACK)
            GLES20.glUniformMatrix4fv(hMvp, 1, false, mvp, 0)
            val model = FloatArray(16)
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, 0f, SpatialMath.CENTER_Y, 0f)
            Matrix.rotateM(model, 0, v.pitch, 1f, 0f, 0f)
            Matrix.rotateM(model, 0, v.yaw, 0f, 1f, 0f)
            Matrix.translateM(model, 0, 0f, -SpatialMath.CENTER_Y, 0f)
            GLES20.glUniformMatrix4fv(hModel, 1, false, model, 0)
            val eye = floatArrayOf(0f, 0.02f, 2.20f / v.zoom)
            GLES20.glUniform3f(hEye, eye[0], eye[1], eye[2])
            GLES20.glUniform1f(hAlpha, 0.50f)
            GLES20.glUniform3f(hBase, greyF[0], greyF[1], greyF[2])
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, headVboPos)
            GLES20.glEnableVertexAttribArray(hPos)
            GLES20.glVertexAttribPointer(hPos, 3, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, headVboNrm)
            GLES20.glEnableVertexAttribArray(hNrm)
            GLES20.glVertexAttribPointer(hNrm, 3, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
            headIbo?.position(0)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, headIndexCount, GLES20.GL_UNSIGNED_SHORT, headIbo)
            GLES20.glDisableVertexAttribArray(hPos)
            GLES20.glDisableVertexAttribArray(hNrm)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
        }

        // 5) 声源标记（2D 叠加，永远可见）
        val mc = buildMarkers(sc, mvp, accentF, greyF, w, h, t)
        if (mc > 0) {
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glUseProgram(markerProg)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            markerPos.position(0)
            markerLocal.position(0)
            markerFlags.position(0)
            GLES20.glEnableVertexAttribArray(mPos)
            GLES20.glEnableVertexAttribArray(mLocal)
            GLES20.glEnableVertexAttribArray(mFlags)
            GLES20.glVertexAttribPointer(mPos, 2, GLES20.GL_FLOAT, false, 0, markerPos)
            GLES20.glVertexAttribPointer(mLocal, 2, GLES20.GL_FLOAT, false, 0, markerLocal)
            GLES20.glVertexAttribPointer(mFlags, 2, GLES20.GL_FLOAT, false, 0, markerFlags)
            GLES20.glUniform4f(mColor, greyF[0], greyF[1], greyF[2], 0.85f)
            GLES20.glUniform4f(mSel, accentF[0], accentF[1], accentF[2], 1f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mc)
            GLES20.glDisableVertexAttribArray(mPos)
            GLES20.glDisableVertexAttribArray(mLocal)
            GLES20.glDisableVertexAttribArray(mFlags)
        }
        GLES20.glUseProgram(0)
    }

    // 场线：每条声轨画「声源 → 左右耳」两条弯曲线，用三角形带（这里用三角面）画成有宽度的 ribbon
    private fun fieldVertices(sc: GlScene, selectedOnly: Boolean, buf: FloatBuffer, t: Float): Int {
        val center = floatArrayOf(0f, SpatialMath.CENTER_Y, 0f)
        val src = FloatArray(3)
        val ear = FloatArray(3)
        var count = 0
        val segs = 18
        val width = 0.009f
        val tmp = FloatArray(3)
        val tan = FloatArray(3)
        val side = FloatArray(3)
        val pts = FloatArray((segs + 1) * 3)
        buf.clear()
        sc.taps.forEachIndexed { ti, tap ->
            if (selectedOnly && ti != sc.selected) return@forEachIndexed
            SpatialMath.sourcePoint(tap.az + glMotionDeg(tap, t.toDouble()), tap.el, src)
            for (li in 0..1) {
                SpatialMath.earPoint(li == 0, ear)
                // 二次贝塞尔控制点：向头部外侧鼓一点，像绕着头的磁场线
                val mx = (src[0] + ear[0]) / 2f
                val my = (src[1] + ear[1]) / 2f
                val mz = (src[2] + ear[2]) / 2f
                var vx = mx - center[0]; var vy = my - center[1]; var vz = mz - center[2]
                val vl = kotlin.math.sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(0.0001f)
                vx /= vl; vy /= vl; vz /= vl
                val cx = mx + vx * 0.22f
                val cy = my + vy * 0.22f
                val cz = mz + vz * 0.22f
                for (i in 0..segs) {
                    val u = i / segs.toFloat()
                    val iu = 1f - u
                    val x = iu * iu * src[0] + 2f * iu * u * cx + u * u * ear[0]
                    val y = iu * iu * src[1] + 2f * iu * u * cy + u * u * ear[1]
                    val z = iu * iu * src[2] + 2f * iu * u * cz + u * u * ear[2]
                    pts[i * 3] = x; pts[i * 3 + 1] = y; pts[i * 3 + 2] = z
                }
                for (i in 0 until segs) {
                    val x0 = pts[i * 3]; val y0 = pts[i * 3 + 1]; val z0 = pts[i * 3 + 2]
                    val x1 = pts[(i + 1) * 3]; val y1 = pts[(i + 1) * 3 + 1]; val z1 = pts[(i + 1) * 3 + 2]
                    tan[0] = x1 - x0; tan[1] = y1 - y0; tan[2] = z1 - z0
                    // 侧向 = tangent × radial
                    val rxx = (x0 + x1) / 2f - center[0]
                    val ryy = (y0 + y1) / 2f - center[1]
                    val rzz = (z0 + z1) / 2f - center[2]
                    side[0] = tan[1] * rzz - tan[2] * ryy
                    side[1] = tan[2] * rxx - tan[0] * rzz
                    side[2] = tan[0] * ryy - tan[1] * rxx
                    val sl = kotlin.math.sqrt(side[0] * side[0] + side[1] * side[1] + side[2] * side[2]).coerceAtLeast(0.0001f)
                    side[0] = side[0] / sl * width; side[1] = side[1] / sl * width; side[2] = side[2] / sl * width
                    val w0 = sc.taps.size.coerceAtLeast(1)
                    val wid = if (ti == sc.selected) width * 1.8f else width
                    val sx0 = side[0] / width * wid; val sy0 = side[1] / width * wid; val sz0 = side[2] / width * wid
                    // 两个三角形
                    buf.put(x0 - sx0); buf.put(y0 - sy0); buf.put(z0 - sz0)
                    buf.put(x0 + sx0); buf.put(y0 + sy0); buf.put(z0 + sz0)
                    buf.put(x1 - sx0); buf.put(y1 - sy0); buf.put(z1 - sz0)
                    buf.put(x0 + sx0); buf.put(y0 + sy0); buf.put(z0 + sz0)
                    buf.put(x1 + sx0); buf.put(y1 + sy0); buf.put(z1 + sz0)
                    buf.put(x1 - sx0); buf.put(y1 - sy0); buf.put(z1 - sz0)
                    count += 6
                }
            }
        }
        return count
    }

    private fun buildField(sc: GlScene, mvp: FloatArray, accentF: FloatArray, greyF: FloatArray, t: Float, pulse: Float, w: Int, h: Int): Int {
        // 先画全部（选中也画在低透明度层），再单独画选中
        val n = fieldVertices(sc, selectedOnly = false, buf = fieldBuffer, t = t)
        GLES20.glUseProgram(colorProg)
        GLES20.glUniformMatrix4fv(cMvpColor, 1, false, mvp, 0)
        GLES20.glUniform1f(cPtColor, 1f)
        GLES20.glUniform1f(cRoundColor, 0f)
        return n
    }

    private fun buildFieldSelected(sc: GlScene, mvp: FloatArray, accentF: FloatArray, t: Float, pulse: Float): Int {
        val n = fieldVertices(sc, selectedOnly = true, buf = fieldBuffer, t = t)
        GLES20.glUniform4f(cColor, accentF[0], accentF[1], accentF[2], 0.55f * pulse)
        return n
    }

    private fun buildParticles(sc: GlScene, mvp: FloatArray, accentF: FloatArray, greyF: FloatArray, t: Float): Int {
        val center = floatArrayOf(0f, SpatialMath.CENTER_Y, 0f)
        val src = FloatArray(3)
        val ear = FloatArray(3)
        particleBuffer.clear()
        var count = 0
        sc.taps.forEachIndexed { ti, tap ->
            SpatialMath.sourcePoint(tap.az + glMotionDeg(tap, t.toDouble()), tap.el, src)
            for (li in 0..1) {
                SpatialMath.earPoint(li == 0, ear)
                val mx = (src[0] + ear[0]) / 2f
                val my = (src[1] + ear[1]) / 2f
                val mz = (src[2] + ear[2]) / 2f
                var vx = mx - center[0]; var vy = my - center[1]; var vz = mz - center[2]
                val vl = kotlin.math.sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(0.0001f)
                vx /= vl; vy /= vl; vz /= vl
                val cx = mx + vx * 0.22f
                val cy = my + vy * 0.22f
                val cz = mz + vz * 0.22f
                for (j in 0 until 3) {
                    val speed = 0.16f + 0.05f * ((ti + li) % 3)
                    val u = (((t * speed + j / 3f + ti * 0.13f + li * 0.31f) % 1f) + 1f) % 1f
                    val iu = 1f - u
                    val x = iu * iu * src[0] + 2f * iu * u * cx + u * u * ear[0]
                    val y = iu * iu * src[1] + 2f * iu * u * cy + u * u * ear[1]
                    val z = iu * iu * src[2] + 2f * iu * u * cz + u * u * ear[2]
                    particleBuffer.put(x); particleBuffer.put(y); particleBuffer.put(z)
                    count++
                }
            }
        }
        GLES20.glUseProgram(colorProg)
        GLES20.glUniformMatrix4fv(cMvpColor, 1, false, mvp, 0)
        return count
    }

    private fun buildArcs(sc: GlScene, mvp: FloatArray, t: Float, accentF: FloatArray): Int {
        val dir = if (sc.rotationDegPerSec > 0) 1f else -1f
        val speed = (abs(sc.rotationDegPerSec) / 360.0).toFloat()
        val base = t * speed * 360f * dir
        arcBuffer.clear()
        var count = 0
        val r = SpatialMath.RADIUS + 0.12f
        val y = SpatialMath.CENTER_Y
        for (i in 0 until 3) {
            val start = base + i * 120f
            val segs = 16
            for (j in 0 until segs) {
                val a0 = Math.toRadians((start + j * 46f / segs).toDouble())
                val a1 = Math.toRadians((start + (j + 1) * 46f / segs).toDouble())
                arcBuffer.put((r * sin(a0)).toFloat()); arcBuffer.put(y); arcBuffer.put((r * cos(a0)).toFloat())
                arcBuffer.put((r * sin(a1)).toFloat()); arcBuffer.put(y); arcBuffer.put((r * cos(a1)).toFloat())
                count += 2
            }
        }
        GLES20.glUseProgram(colorProg)
        GLES20.glUniformMatrix4fv(cMvpColor, 1, false, mvp, 0)
        GLES20.glUniform1f(cPtColor, 1f)
        GLES20.glUniform1f(cRoundColor, 0f)
        return count
    }

    private fun buildMarkers(sc: GlScene, mvp: FloatArray, accentF: FloatArray, greyF: FloatArray, w: Int, h: Int, t: Float): Int {
        val src = FloatArray(3)
        markerPos.clear(); markerLocal.clear(); markerFlags.clear()
        var count = 0
        val corners = floatArrayOf(-1f, -1f, 0f, 1f, -1f, 0f, -1f, 1f, 0f, 1f, -1f, 0f, 1f, 1f, 0f, -1f, 1f, 0f)
        sc.taps.forEachIndexed { i, tap ->
            SpatialMath.sourcePoint(tap.az + glMotionDeg(tap, t.toDouble()), tap.el, src)
            val p = SpatialMath.projectToScreen(mvp, src[0], src[1], src[2], w, h) ?: return@forEachIndexed
            val selected = i == sc.selected
            val px = (if (selected) 13f else 10f) * density
            val sx = 2f * px / w
            val sy = 2f * px / h
            val nx = p[0] / w * 2f - 1f
            val ny = 1f - p[1] / h * 2f
            for (k in 0 until 6) {
                val lx = corners[k * 3]; val ly = corners[k * 3 + 1]
                markerPos.put(nx + lx * sx); markerPos.put(ny + ly * sy)
                markerLocal.put(lx); markerLocal.put(ly)
                markerFlags.put(if (selected) 1f else 0f); markerFlags.put(1f)
            }
            count += 6
        }
        GLES20.glUseProgram(markerProg)
        return count
    }

    private fun buildProgram(vs: String, fs: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            GLES20.glDeleteProgram(p)
            return 0
        }
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        return s
    }
}


/** Compose 里用的 3D 声场视图：整个场景由 OpenGL ES 实时渲染。 */
@Composable
fun SpatialScene(
    spec: SpatialSpec,
    selected: Int,
    playing: Boolean,
    onSelect: (Int) -> Unit,
    onMove: (Int, Float, Float) -> Unit,
    modifier: Modifier = Modifier,
    focusAz: Double? = null,
    focusToken: Int = 0
) {
    val colors = LocalXingColors.current
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnMove by rememberUpdatedState(onMove)
    AndroidView(
        factory = { ctx -> SpatialGlView(ctx) },
        modifier = modifier,
        update = { v ->
            v.onSelect = { latestOnSelect(it) }
            v.onMove = { i, dAz, dEl -> latestOnMove(i, dAz, dEl) }
            v.bgColor = colors.bg.toArgb()
            v.accentColor = colors.accent.toArgb()
            v.greyColor = colors.textMid.toArgb()
            v.pushScene(spec, selected, playing)
            if (v.lastFocusToken != focusToken) {
                v.lastFocusToken = focusToken
                if (focusAz != null) v.focusOn(focusAz)
            }
        }
    )
}
