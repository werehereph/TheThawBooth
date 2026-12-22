package com.thawbooth.app

import android.widget.Toast
import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.SoundPool
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.io.File
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records one player's answer with the device camera through CameraX (hardware video encoder, up to 1080p).
 * The question is shown on top of the live preview. The video is saved to Movies/ThawBooth.
 */
open class CameraActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var timerView: TextView
    private lateinit var cancelBtn: Button
    private lateinit var flipBtn: Button
    private lateinit var stopBtn: Button

    private var provider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    private var useFront = true
    private var discard = false
    private var restart = false
    private var startMs = 0L
    private var secs = 15
    private var players = 1
    private var bufferSecs = 0
    private var playerWord = "Player"
    private var readyWord = "Get ready"
    private var tag = ""
    private var question = ""
    private var questions: List<String> = listOf("")
    private var cards = 1
    private var finishFirst = true
    private var same = true
    private var beauty = 0f
    private var landscape = false                   // phone held sideways (layout 16:9 or 9:16)
    private var cardWord = "Card"
    private lateinit var qView: TextView
    private lateinit var qBox: FrameLayout
    private lateinit var startBtn: Button            // "Start answering" (introduction mode)
    private lateinit var introView: TextView
    private var intro = false                        // setting: record freely first, timer starts on tap
    private var introWaiting = false                 // true until "Start answering" is tapped
    private var introSecs = 0.0                      // length of the free part, used to time the question text
    private var recStartMs = 0L
    private var pausedAt = 0L   // 0 while not paused
    private val introMaxSecs = 600                   // the free part ends by itself after 10 minutes
    private lateinit var readyView: ReadyCard
    private lateinit var changeBar: FrameLayout      // strip on the bottom edge of the question box
    private lateinit var changeFill: View            // grows until the next question comes up
    private var shownQuestion = 0
    private var sounds: SoundPool? = null
    private var dingId = 0
    private var footer = ""
    private var onColorInt = Color.parseColor("#16223B")
    private var textColor = Color.WHITE
    private var textBg = Color.argb(102, 0, 0, 0)
    private var recordedFront = true
    private var playerView: TextView? = null
    private lateinit var pillDark: GradientDrawable
    private lateinit var pillAccent: GradientDrawable

    private fun loadFont(path: String): Typeface =
        try { Typeface.createFromAsset(assets, path) } catch (e: Exception) { Typeface.DEFAULT_BOLD }
    private val fontSemi by lazy { loadFont("fonts/Poppins-SemiBold.ttf") }
    private val fontBold by lazy { loadFont("fonts/Poppins-Bold.ttf") }
    private val handler = Handler(Looper.getMainLooper())

    /** Where the session is at time e (seconds): which card/player is shown, whether they answer or get ready. */
    private class Phase(val shown: Int, val answering: Boolean, val left: Double)

    private fun phaseAt(e: Double): Phase {
        val slotLen = (secs + bufferSecs).toDouble()
        val total = cards * players
        val idx = Math.min((e / slotLen).toInt(), total - 1)
        val inSlot = e - idx * slotLen
        val answering = inSlot < secs || idx >= total - 1
        val left = if (answering) secs - inSlot else slotLen - inSlot
        return Phase(if (answering) idx else idx + 1, answering, left)
    }

    private fun labelFor(shown: Int, answering: Boolean): String {
        val turn = Turn(shown, cards, players, finishFirst)
        val card = turn.card + 1
        val player = turn.player + 1
        val parts = ArrayList<String>()
        if (cards > 1) parts.add("$cardWord $card/$cards")
        if (players > 1) parts.add("$playerWord $player/$players")
        val base = parts.joinToString(" - ")
        return if (answering) base else "$readyWord - $base"
    }

    private fun totalSecs() = cards * players * secs + (cards * players - 1) * bufferSecs

    /** "Start answering" tapped: the free part is over, the question timer starts now. */
    private fun beginAnswering() {
        if (!introWaiting) return
        introWaiting = false
        val now = SystemClock.elapsedRealtime()
        introSecs = (now - recStartMs) / 1000.0
        startMs = now
        shownQuestion = questionAt(0)
        applyIntroUi()
    }

    private fun applyIntroUi() {
        val w = introWaiting
        introView.visibility = if (w) View.VISIBLE else View.GONE
        startBtn.visibility = if (w) View.VISIBLE else View.GONE
        qBox.visibility = if (w) View.INVISIBLE else View.VISIBLE
        playerView?.visibility = if (w) View.GONE else View.VISIBLE
    }

    private fun questionAt(turn: Int) =
        Turn(turn, cards, players, finishFirst).question(cards, same, questions.size)

    /** How far (0 to 1) the current question is towards being replaced at time e, or null if it is the last one. */
    private fun changeProgress(e: Double, shown: Int): Float? {
        val total = cards * players
        val q = questionAt(shown)
        var first = shown
        while (first > 0 && questionAt(first - 1) == q) first--
        var next = shown + 1
        while (next < total && questionAt(next) == q) next++
        if (next >= total) return null
        // a new question appears as soon as the answer time before it ends (the pause already shows it)
        val slot = (secs + bufferSecs).toDouble()
        val from = if (first == 0) 0.0 else (first - 1) * slot + secs
        val to = (next - 1) * slot + secs
        return ((e - from) / (to - from)).toFloat().coerceIn(0f, 1f)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (introWaiting) {
                val e = ((SystemClock.elapsedRealtime() - recStartMs) / 1000).toInt()
                timerView.text = String.format(Locale.US, "%d:%02d", e / 60, e % 60)   // counts up, no limit
                timerView.background = pillAccent; timerView.setTextColor(onColorInt)
                readyView.visibility = View.GONE
                changeBar.visibility = View.INVISIBLE
                if (e >= introMaxSecs) beginAnswering()
                handler.postDelayed(this, 200)
                return
            }
            val elapsed = (SystemClock.elapsedRealtime() - startMs) / 1000.0
            val ph = phaseAt(elapsed)
            val s = Math.ceil(ph.left).toInt().coerceAtLeast(0)
            timerView.text = String.format(Locale.US, "%d:%02d", s / 60, s % 60)
            if (ph.answering) {
                timerView.background = pillDark; timerView.setTextColor(Color.WHITE)
            } else {
                timerView.background = pillAccent; timerView.setTextColor(onColorInt)
            }
            val turn = Turn(ph.shown, cards, players, finishFirst)
            playerView?.text = labelFor(ph.shown, ph.answering)
            // large notice in the middle of the screen during a pause (not part of the saved video)
            readyView.visibility = if (ph.answering) View.GONE else View.VISIBLE
            if (!ph.answering) {
                val card = "$cardWord ${turn.card + 1}"
                val next = if (players > 1) "$playerWord ${turn.player + 1}" else card
                val info = if (cards <= 1) "" else if (players > 1) "$card of $cards" else "of $cards"
                readyView.show(next, info, s, (ph.left / bufferSecs.coerceAtLeast(1)).toFloat())
            }
            val qi = turn.question(cards, same, questions.size)
            if (qi != shownQuestion) {
                shownQuestion = qi
                if (cards > 1) sounds?.play(dingId, 0.15f, 0.15f, 1, 0, 1f)
            }
            if (qView.text.toString() != questions[qi]) qView.text = questions[qi]
            val progress = if (cards > 1) changeProgress(elapsed, ph.shown) else null
            changeBar.visibility = if (progress == null) View.INVISIBLE else View.VISIBLE
            changeFill.scaleX = progress ?: 0f
            // with an introduction there is no fixed recording length, so stop when the last answer ends
            if (intro && elapsed >= totalSecs() && stopBtn.isEnabled) { setButtons(false); recording?.stop(); return }
            handler.postDelayed(this, 50)   // short step so the bar moves smoothly
        }
    }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
            if (r.values.all { it }) startCamera() else quit(false)
        }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun col(s: String, def: Int) = try { Color.parseColor(s) } catch (e: Exception) { def }
    private fun pill(color: Int, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(40).toFloat(); setStroke(dp(2), stroke)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Saver.cameraBusy = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val cfg = JSONObject(intent.getStringExtra("cfg") ?: "{}")
        secs = cfg.optInt("secs", 15)
        players = cfg.optInt("players", 1).coerceAtLeast(1)
        bufferSecs = cfg.optInt("buffer", 0).coerceAtLeast(0)
        playerWord = cfg.optString("playerWord", "Player")
        readyWord = cfg.optString("ready", "Get ready")
        tag = cfg.optString("tag", "")
        question = cfg.optString("q")
        val arr = cfg.optJSONArray("qs")
        questions = if (arr != null && arr.length() > 0) (0 until arr.length()).map { arr.optString(it) } else listOf(question)
        cards = cfg.optInt("cards", questions.size).coerceAtLeast(1)
        finishFirst = cfg.optString("order") == "finish"
        same = cfg.optBoolean("same", true)
        cardWord = cfg.optString("cardWord", "Card")
        intro = cfg.optBoolean("intro", false)
        beauty = when (cfg.optInt("beauty", 0)) { 1 -> 0.4f; 2 -> 0.7f; 3 -> 1.0f; else -> 0f }
        footer = cfg.optString("footer").trim()
        val layoutCode = cfg.optString("layout", "p")
        landscape = layoutCode != "p"
        val accent = col(cfg.optString("accent"), Color.parseColor("#FFC83D"))
        val onColor = col(cfg.optString("on"), Color.parseColor("#16223B"))
        val dark = Color.parseColor("#16223B")
        onColorInt = onColor
        pillDark = pill(dark); pillAccent = pill(accent)
        textColor = col(cfg.optString("textColor"), Color.WHITE)
        val bgAlpha = cfg.optInt("bgOpacity", 40).coerceIn(0, 100) * 255 / 100
        textBg = ColorUtils.setAlphaComponent(col(cfg.optString("bgColor"), Color.BLACK), bgAlpha)

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        previewView = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        previewView.setOnClickListener { togglePause() }
        root.addView(previewView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // question box on screen (it is also burned into the saved video after recording)
        val sbId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusH = if (sbId > 0) resources.getDimensionPixelSize(sbId) else dp(24)
        qView = TextView(this).apply {
            text = questions[0]
            textSize = if (landscape) 18f else 20f
            typeface = fontSemi
            gravity = Gravity.CENTER
            if (landscape) {
                // sideways: like a subtitle at the bottom; in the tall 9:16 layout it is white on black
                val tall = layoutCode == "b"
                setTextColor(if (tall) Color.WHITE else textColor)
                setPadding(dp(16), dp(8), dp(16), dp(12))
                maxWidth = (resources.displayMetrics.widthPixels * 0.55f).toInt()
                background = GradientDrawable().apply { setColor(if (tall) Color.BLACK else textBg); cornerRadius = dp(10).toFloat() }
            } else {
                setTextColor(textColor)
                setPadding(dp(14), dp(6), dp(14), dp(10))
                maxWidth = (resources.displayMetrics.widthPixels * 0.9f).toInt()
                background = GradientDrawable().apply { setColor(textBg); cornerRadius = dp(10).toFloat() }
            }
        }
        changeFill = View(this).apply { setBackgroundColor(accent); pivotX = 0f; scaleX = 0f }
        changeBar = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(70, 255, 255, 255))
            visibility = View.INVISIBLE
            addView(changeFill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        qBox = FrameLayout(this)
        qBox.addView(qView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        qBox.addView(changeBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6), Gravity.BOTTOM))
        // upright: a strip around the words, pushed down below the app menus
        if (!landscape) qBox.post {
            qBox.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = (resources.displayMetrics.widthPixels * 0.27f).toInt() }
        }
        if (landscape) root.addView(qBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(16) })
        else root.addView(qBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        sounds = SoundPool.Builder().setMaxStreams(1)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            ).build()
        dingId = sounds?.load(this, R.raw.ding, 1) ?: 0

        // bottom bar: player label, countdown, buttons
        val bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        if (players > 1 || cards > 1) {
            playerView = TextView(this).apply {
                text = labelFor(0, true); textSize = 14f; setTextColor(Color.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(16), dp(4), dp(16), dp(4)); background = pill(dark)
            }
            bar.addView(playerView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        timerView = TextView(this).apply {
            textSize = if (landscape) 26f else 34f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(24), dp(2), dp(24), dp(2)); background = pillDark
            text = String.format(Locale.US, "%d:%02d", secs / 60, secs % 60)
        }
        introView = TextView(this).apply {
            text = cfg.optString("introWord", "Introduction"); textSize = 14f; setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(16), dp(4), dp(16), dp(4)); background = pill(dark); visibility = View.GONE
        }
        bar.addView(introView, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        bar.addView(timerView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })

        val row = LinearLayout(this).apply { orientation = if (landscape) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun btn(label: String, bg: Int, fg: Int, stroke: Int) = Button(this).apply {
            text = label; isAllCaps = false; setTextColor(fg); textSize = if (landscape) 14f else 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = pill(bg, stroke); minHeight = 0; minimumHeight = 0
            setPadding(dp(if (landscape) 14 else 18), dp(if (landscape) 6 else 10), dp(if (landscape) 14 else 18), dp(if (landscape) 6 else 10))
        }
        cancelBtn = btn(cfg.optString("cancel", "Cancel"), dark, Color.WHITE, Color.WHITE)
        flipBtn = btn(cfg.optString("flip", "Flip"), dark, Color.WHITE, Color.WHITE)
        stopBtn = btn(cfg.optString("stop", "Stop and save"), accent, onColor, accent)
        startBtn = btn(cfg.optString("startAnswer", "Start answering"), accent, onColor, accent).apply { textSize = 18f; visibility = View.GONE; isEnabled = false }
        bar.addView(startBtn, bar.indexOfChild(timerView), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
        val lp = { LinearLayout.LayoutParams(if (landscape) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (landscape) { topMargin = dp(3); bottomMargin = dp(3) } else { marginStart = dp(4); marginEnd = dp(4) } } }
        row.addView(cancelBtn, lp()); row.addView(flipBtn, lp()); row.addView(stopBtn, lp())
        bar.addView(row)
        if (landscape) root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(48) })
        else root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply { bottomMargin = dp(24) })
        readyView = ReadyCard(this, readyWord, fontBold, fontSemi).apply { visibility = View.GONE }
        root.addView(readyView, FrameLayout.LayoutParams(dp(260), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        if (landscape) { readyView.scaleX = 0.7f; readyView.scaleY = 0.7f }   // the screen is not as tall sideways
        setContentView(root)

        startBtn.setOnClickListener { beginAnswering() }
        stopBtn.setOnClickListener { setButtons(false); recording?.stop() }
        cancelBtn.setOnClickListener { cancelTake() }
        flipBtn.setOnClickListener { setButtons(false); discard = true; restart = true; recording?.stop() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { cancelTake() }
        })

        val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (needed.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) startCamera()
        else permLauncher.launch(needed)
    }

    private fun setButtons(on: Boolean) { cancelBtn.isEnabled = on; flipBtn.isEnabled = on; stopBtn.isEnabled = on; startBtn.isEnabled = on }

    private fun cancelTake() {
        discard = true; restart = false
        val r = recording
        if (r != null) { setButtons(false); r.stop() } else quit(false)
    }

    private fun quit(ok: Boolean) {
        Saver.cameraBusy = false
        handler.removeCallbacks(ticker)
        setResult(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED)
        finish()
    }

    private fun startCamera() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({ provider = f.get(); bind() }, ContextCompat.getMainExecutor(this))
    }

    @SuppressLint("MissingPermission")
    private fun bind() {
        val p = provider ?: return
        p.unbindAll()
        val recorder = Recorder.Builder()
            .setTargetVideoEncodingBitRate(20_000_000)   // high, because this take is encoded again with the text
            .setQualitySelector(
                QualitySelector.fromOrderedList(
                    listOf(Quality.FHD, Quality.HD, Quality.SD),
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                )
            ).build()
        val vc = VideoCapture.withOutput(recorder)
        videoCapture = vc
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        try {
            p.bindToLifecycle(this, selector, preview, vc)
        } catch (e: Exception) {
            if (useFront) { useFront = false; bind() } else quit(false)   // no front camera: try the back one
            return
        }
        startRecording()
    }

    private val rawFile get() = File(cacheDir, "take-raw.mp4")
    private val outFile get() = File(cacheDir, "take-out.mp4")

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        val vc = videoCapture ?: return
        discard = false; restart = false
        recordedFront = useFront
        shownQuestion = questionAt(0)
        introWaiting = intro; introSecs = 0.0
        applyIntroUi()
        changeBar.visibility = View.INVISIBLE
        rawFile.delete(); outFile.delete()
        val options = FileOutputOptions.Builder(rawFile)
            .setDurationLimitMillis((totalSecs() + (if (intro) introMaxSecs else 0)) * 1000L + 2000L)
            .build()
        recording = vc.output.prepareRecording(this, options)
            .withAudioEnabled()
            .start(ContextCompat.getMainExecutor(this)) { ev ->
                if (ev is VideoRecordEvent.Start) {
                    startMs = SystemClock.elapsedRealtime(); recStartMs = startMs; pausedAt = 0L
                    handler.removeCallbacks(ticker); handler.post(ticker)
                    setButtons(true)
                } else if (ev is VideoRecordEvent.Finalize) {
                    handler.removeCallbacks(ticker)
                    onFinalized(ev)
                }
            }
    }

    private fun togglePause() {
        val r = recording ?: return
        if (startMs == 0L) return
        val now = SystemClock.elapsedRealtime()
        if (pausedAt == 0L) { pausedAt = now; r.pause(); handler.removeCallbacks(ticker) }
        else { startMs += now - pausedAt; recStartMs += now - pausedAt; pausedAt = 0L; r.resume(); handler.post(ticker) }
        Toast.makeText(this, if (pausedAt != 0L) "Paused. Tap to continue" else "Recording", Toast.LENGTH_SHORT).show()
    }

    private fun onFinalized(ev: VideoRecordEvent.Finalize) {
        recording = null
        if (discard) {
            rawFile.delete()
            discard = false
            if (restart) { restart = false; useFront = !useFront; bind() } else quit(false)
            return
        }
        val ok = !ev.hasError() || ev.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED
        if (!ok || !rawFile.exists() || rawFile.length() == 0L) { rawFile.delete(); quit(false); return }
        // stopped before "Start answering": the whole take is introduction, so no question text is drawn
        val saveCfg = JSONObject(intent.getStringExtra("cfg") ?: "{}").put("introSecs", if (introWaiting) 1.0e9 else introSecs).toString()
        Saver.add(this, rawFile, saveCfg, recordedFront, tag)
        quit(true)
    }

    override fun onStop() {
        super.onStop()
        Saver.cameraBusy = false
        // leaving the screen mid-take (home button, phone call): drop the take
        if (recording != null) { discard = true; restart = false; recording?.stop() }
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        sounds?.release(); sounds = null
        super.onDestroy()
    }
}
