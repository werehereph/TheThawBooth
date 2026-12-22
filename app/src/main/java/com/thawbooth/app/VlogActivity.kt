package com.thawbooth.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.*
import android.opengl.*
import android.opengl.Matrix
import android.os.*
import android.util.Size
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val VS = "attribute vec2 p; uniform mat4 m; uniform vec2 s; uniform float flip; uniform float rot; varying vec2 v; void main(){ gl_Position=vec4(p,0.,1.); vec2 t=p*.5*s+.5; vec2 c=t-.5; if(rot>.5&&rot<1.5) t=vec2(c.y,-c.x)+.5; else if(rot>1.5) t=vec2(-c.y,c.x)+.5; if(flip>.5) t.y=1.-t.y; v=(m*vec4(t,0.,1.)).xy; }"
private const val FS_CAM = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES x; uniform float k; varying vec2 v; void main(){ gl_FragColor=texture2D(x,v);  gl_FragColor.rgb = clamp((gl_FragColor.rgb - 0.5) * k + 0.5, 0.0, 1.0); }"
private const val FS_TXT = "precision mediump float; uniform sampler2D x; varying vec2 v; void main(){ gl_FragColor=texture2D(x,v); }"

/** Vlogger mode: records until Stop is tapped, saving a new part every 3 minutes. */
open class VlogActivity : ComponentActivity() {
    private val gl = HandlerThread("vlog-gl").apply { start() }
    private val glHandler by lazy { Handler(gl.looper) }
    private val ui = Handler(Looper.getMainLooper())
    private var display = EGL14.EGL_NO_DISPLAY
    private var egl = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var pbuffer = EGL14.EGL_NO_SURFACE
    private var screen = EGL14.EGL_NO_SURFACE
    private var encoder = EGL14.EGL_NO_SURFACE
    private var screenW = 0
    private var screenH = 0
    private var camProg = 0
    private var txtProg = 0
    private var camTex = 0
    private var txtTex = 0
    private var liveTex = 0
    private var texture: SurfaceTexture? = null
    private var crop = floatArrayOf(1f, 1f)
    @Volatile private var recorder: VlogRecorder? = null
    private lateinit var pauseBtn: Button
    private var pausedMs = 0L
    private var pausedAt = 0L
    private var provider: ProcessCameraProvider? = null
    private var front = true
    private var startMs = 0L
    private var saved = 0
    private var stopping = false
    private var mode = "p"                 // "p" upright, "w" sideways 16:9, "b" sideways video in a tall 9:16 frame
    private var landscape = false
    private var boxed = false
    private var outW = 1080                // size of the saved video
    private var outH = 1920
    private var liveW = 1080               // shape of what the screen shows
    private var liveH = 1920
    @Volatile private var disp = 0         // 0 upright, 1 phone turned left, 2 phone turned right
    private val displayListener = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { disp = readDisp() }
    }

    @Suppress("DEPRECATION")
    private fun readDisp(): Int = when (windowManager.defaultDisplay.rotation) {
        Surface.ROTATION_90 -> 1
        Surface.ROTATION_270 -> 2
        else -> 0
    }
    private lateinit var status: TextView
    private lateinit var recordBtn: Button
    private lateinit var cfg: JSONObject
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) startCamera() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Saver.cameraBusy = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        cfg = JSONObject(intent.getStringExtra("cfg") ?: "{}")
        mode = cfg.optString("layout", "p")
        landscape = mode != "p"; boxed = mode == "b"
        liveW = if (landscape) 1920 else 1080; liveH = if (landscape) 1080 else 1920
        outW = if (boxed) 1080 else liveW; outH = if (boxed) 1920 else liveH
        disp = readDisp()
        (getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager).registerDisplayListener(displayListener, ui)
        val view = SurfaceView(this)
        view.onTaps({ togglePause() }) { front = !front; bind() }
        status = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#99000000")); setPadding(24, 12, 24, 12)
        }
        recordBtn = Button(this).apply { text = cfg.optString("record", "Record"); isEnabled = false }
        val flip = Button(this).apply { text = cfg.optString("flip", "Flip") }
        val close = Button(this).apply { text = cfg.optString("close", "Close") }
        pauseBtn = Button(this).apply { text = "Pause"; visibility = View.GONE }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            if (landscape) {
                orientation = LinearLayout.VERTICAL
                for (b in listOf(recordBtn, pauseBtn, flip, close)) addView(b, LinearLayout.LayoutParams(-1, -2))
            } else { addView(close); addView(flip); addView(pauseBtn); addView(recordBtn) }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(status, LinearLayout.LayoutParams(-2, -2)); addView(row)
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(view, FrameLayout.LayoutParams(-1, -1))
            if (landscape) addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = 48 })
            else addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = 160 })
        })
        glHandler.post { setupGl() }
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) {}
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {
                glHandler.post {
                    if (screen == EGL14.EGL_NO_SURFACE) screen = window(h.surface)
                    screenW = w; screenH = ht
                }
            }
            override fun surfaceDestroyed(h: SurfaceHolder) {
                val done = java.util.concurrent.CountDownLatch(1)
                glHandler.post {
                    EGL14.eglMakeCurrent(display, pbuffer, pbuffer, egl)
                    EGL14.eglDestroySurface(display, screen); screen = EGL14.EGL_NO_SURFACE; done.countDown()
                }
                done.await()
            }
        })
        recordBtn.setOnClickListener { if (recorder == null) startRecording() else stopRecording(false) }
        pauseBtn.setOnClickListener { togglePause() }
        flip.setOnClickListener { front = !front; bind() }
        close.setOnClickListener { if (recorder == null) finish() else stopRecording(true) }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (recorder == null) finish() else Toast.makeText(this@VlogActivity, "Tap Stop first", Toast.LENGTH_SHORT).show()
            }
        })
        val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (needed.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) startCamera() else permissions.launch(needed)
        ui.post(ticker)
    }

    private fun window(s: Surface) = EGL14.eglCreateWindowSurface(display, config, s, intArrayOf(EGL14.EGL_NONE), 0)

    private fun program(fs: String): Int {
        val p = GLES20.glCreateProgram()
        for ((type, src) in listOf(GLES20.GL_VERTEX_SHADER to VS, GLES20.GL_FRAGMENT_SHADER to fs)) {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src); GLES20.glCompileShader(s); GLES20.glAttachShader(p, s)
        }
        GLES20.glLinkProgram(p)
        return p
    }

    private fun newTexture(target: Int): Int {
        val id = IntArray(1)
        GLES20.glGenTextures(1, id, 0); GLES20.glBindTexture(target, id[0])
        for (k in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(target, k, GLES20.GL_LINEAR)
        for (k in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(target, k, GLES20.GL_CLAMP_TO_EDGE)
        return id[0]
    }

    private fun setupGl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 1)
        val found = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            0x3142 /* recordable */, 1, EGL14.EGL_NONE), 0, found, 0, 1, IntArray(1), 0)
        config = found[0]
        egl = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        pbuffer = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(display, pbuffer, pbuffer, egl)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        camProg = program(FS_CAM); txtProg = program(FS_TXT)
        camTex = newTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        txtTex = newTexture(GLES20.GL_TEXTURE_2D)
        val art = OverlayArt(cfg, Typeface.createFromAsset(assets, "fonts/Poppins-SemiBold.ttf"))
        val text = cfg.optString("text").trim()
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, art.frame(outW, outH, text, true, mode, 16f / 9f), 0)
        liveTex = newTexture(GLES20.GL_TEXTURE_2D)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, art.frame(liveW, liveH, text, false, if (landscape) "w" else "p"), 0)
    }

    private fun startCamera() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({ provider = f.get(); bind() }, ContextCompat.getMainExecutor(this))
    }

    @Suppress("DEPRECATION")
    private fun bind() {
        val p = provider ?: return
        p.unbindAll()
        val preview = Preview.Builder().setTargetResolution(if (landscape) Size(1920, 1080) else Size(1080, 1920)).build()
        preview.setSurfaceProvider(ContextCompat.getMainExecutor(this)) { request ->
            glHandler.post {
                val size = request.resolution
                val st = SurfaceTexture(camTex)
                st.setDefaultBufferSize(size.width, size.height)
                val upright = size.height.toFloat() / size.width
                val src = if (landscape) 1f / upright else upright       // a sideways phone sees the picture turned a quarter
                val dst = if (boxed) 16f / 9 else outW.toFloat() / outH
                crop = if (src > dst) floatArrayOf(dst / src, 1f) else floatArrayOf(1f, src / dst)
                texture = st
                st.setOnFrameAvailableListener({ draw(it) }, glHandler)
                val surface = Surface(st)
                request.provideSurface(surface, ContextCompat.getMainExecutor(this)) { surface.release(); st.release() }
            }
        }
        try {
            p.bindToLifecycle(this, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, preview)
            recordBtn.isEnabled = true
        } catch (e: Exception) { finish() }
    }

    private fun pass(prog: Int, target: Int, tex: Int, m: FloatArray, sx: Float, sy: Float, flip: Float, turn: Float = 0f) {
        GLES20.glUseProgram(prog)
        GLES20.glBindTexture(target, tex)
        val a = GLES20.glGetAttribLocation(prog, "p")
        GLES20.glEnableVertexAttribArray(a)
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "m"), 1, false, m, 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "s"), sx, sy)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "flip"), flip)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "rot"), turn)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "k"), if (front) 1.25f else 1.06f)   // contrast
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun draw(st: SurfaceTexture) {
        if (st !== texture) return
        val matrix = FloatArray(16)
        val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        EGL14.eglMakeCurrent(display, pbuffer, pbuffer, egl)
        try { st.updateTexImage() } catch (e: Exception) { return }
        st.getTransformMatrix(matrix)
        val turn = if (landscape) when (disp) { 1 -> 1f; 2 -> 2f; else -> 0f } else 0f
        for (target in listOf(screen, encoder)) {
            if (target == EGL14.EGL_NO_SURFACE) continue
            val onScreen = target == screen
            // while paused nothing is sent to the encoder
            val at = if (onScreen) 0L else recorder?.let { if (it.paused) null else it.timeInVideo(System.nanoTime()) } ?: continue
            EGL14.eglMakeCurrent(display, target, target, egl)
            // where the camera picture goes (c*) and where the whole frame with its text goes (f*)
            var cx = 0; var cy = 0; var cw: Int; var ch: Int
            var fx = 0; var fy = 0; val fw: Int; val fh: Int
            if (onScreen) {
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                val scale = minOf(screenW.toFloat() / liveW, screenH.toFloat() / liveH)
                fw = (liveW * scale).toInt(); fh = (liveH * scale).toInt()
                fx = (screenW - fw) / 2; fy = (screenH - fh) / 2
                cx = fx; cy = fy; cw = fw; ch = fh
            } else {
                fw = outW; fh = outH
                cw = outW; ch = outH
                if (boxed) { GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT); ch = outW * 9 / 16; cy = (outH - ch) / 2 }
            }
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glViewport(cx, cy, cw, ch)
            pass(camProg, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex, matrix, crop[0], crop[1], 0f, turn)
            GLES20.glViewport(fx, fy, fw, fh)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            pass(txtProg, GLES20.GL_TEXTURE_2D, if (onScreen) liveTex else txtTex, identity, 1f, 1f, 1f)
            if (target == encoder) EGLExt.eglPresentationTimeANDROID(display, target, at)
            EGL14.eglSwapBuffers(display, target)
        }
    }

    private fun freeBytes() = StatFs(Environment.getExternalStorageDirectory().path).availableBytes - 500_000_000L

    private val ticker = object : Runnable {
        override fun run() {
            val r = recorder
            val secs = recordedMs() / 1000
            var rate = (VlogRecorder.VIDEO_BPS + VlogRecorder.AUDIO_BPS) / 8L
            if (r != null && secs > 30) rate = maxOf(r.bytes / secs, 1L)
            val left = maxOf(freeBytes(), 0L) / rate / 60
            var line = "${cfg.optString("left", "Storage left")}: ${left / 60} h ${left % 60} min"
            if (r != null) line = String.format("%s %d:%02d:%02d  |  %s %d\n%s", if (r.paused) "PAUSED" else "REC", secs / 3600, secs / 60 % 60, secs % 60, cfg.optString("parts", "Saved parts:"), saved, line)
            status.text = line
            if (r != null && freeBytes() <= 0) stopRecording(false)
            ui.postDelayed(this, 1000)
        }
    }

    /** Recording time so far, not counting pauses. */
    private fun recordedMs(): Long {
        val now = SystemClock.elapsedRealtime()
        return now - startMs - pausedMs - (if (recorder?.paused == true) now - pausedAt else 0L)
    }

    private fun togglePause() {
        val r = recorder ?: return
        if (stopping) return
        if (r.paused) { pausedMs += SystemClock.elapsedRealtime() - pausedAt; r.resume() }
        else { pausedAt = SystemClock.elapsedRealtime(); r.pause() }
        pauseBtn.text = if (r.paused) "Resume" else "Pause"
        ui.removeCallbacks(ticker); ui.post(ticker)     // shows PAUSED straight away
    }

    private fun startRecording() {
        if (freeBytes() <= 0) { Toast.makeText(this, cfg.optString("full", "Not enough storage"), Toast.LENGTH_LONG).show(); return }
        val r = try { VlogRecorder(applicationContext, outW, outH) { n -> ui.post { saved = n } } } catch (e: Exception) { return }
        recorder = r; saved = 0; startMs = SystemClock.elapsedRealtime(); pausedMs = 0L
        pauseBtn.text = "Pause"; pauseBtn.visibility = View.VISIBLE
        recordBtn.text = cfg.optString("stop", "Stop")
        glHandler.post { encoder = window(r.input) }
    }

    private fun stopRecording(thenClose: Boolean) {
        val r = recorder ?: return
        if (stopping) return
        stopping = true
        recordBtn.isEnabled = false
        glHandler.post {
            EGL14.eglMakeCurrent(display, pbuffer, pbuffer, egl)
            EGL14.eglDestroySurface(display, encoder); encoder = EGL14.EGL_NO_SURFACE
            // finishing the last part happens off both the screen and drawing threads
            Thread {
                r.stop()
                ui.post {
                    recorder = null; stopping = false; pauseBtn.visibility = View.GONE
                    recordBtn.text = cfg.optString("record", "Record"); recordBtn.isEnabled = true
                    if (thenClose) finish()
                }
            }.start()
        }
    }

    // leaving the app ends the recording, and what was captured is saved
    override fun onStop() { super.onStop(); Saver.cameraBusy = false; stopRecording(false) }
    override fun onStart() { super.onStart(); Saver.cameraBusy = true }

    override fun onDestroy() {
        try { (getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager).unregisterDisplayListener(displayListener) } catch (e: Exception) { }
        ui.removeCallbacks(ticker)
        gl.quitSafely()
        super.onDestroy()
    }
}
