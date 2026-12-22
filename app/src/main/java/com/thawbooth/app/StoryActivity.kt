package com.thawbooth.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import org.json.JSONObject

private enum class Stage { READY, COUNTDOWN, RECORDING, SAVED }

/** Story Mood: a "vlog director" that walks through the planned shots and joins them into one video. */
open class StoryActivity : ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var cfg: JSONObject
    private lateinit var shots: List<PlannedShot>
    private lateinit var clips: Array<Clip?>
    private var index = 0                        // shots.size is the "all done" page
    private var stage = Stage.READY
    private var countdown = 0
    private var front = false
    private var landscape = false

    private var provider: ProcessCameraProvider? = null
    private var capture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var discard = false
    private var recordedMs = 0L
    private var paused = false
    private var highlights = false
    private var quick = false                    // this take is a 3 second quick cut
    private var markMs = -1L                     // when "Keep this moment" was tapped
    private var limitMs = 0L
    private lateinit var quickBtn: Button
    private lateinit var markBtn: Button
    private lateinit var cutBtn: Button

    private lateinit var previewView: PreviewView
    private lateinit var guide: MoveGuide
    private lateinit var big: TextView
    private lateinit var counter: TextView
    private lateinit var progress: ProgressBar
    private lateinit var line: TextView
    private lateinit var hint: TextView
    private lateinit var mainBtn: Button
    private lateinit var backBtn: Button
    private lateinit var redoBtn: Button
    private lateinit var skipBtn: Button
    private lateinit var flipBtn: Button
    private lateinit var exitBtn: Button

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) startCamera() else finish()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun pill(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(40).toFloat(); setStroke(dp(2), Color.WHITE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Saver.cameraBusy = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        cfg = JSONObject(intent.getStringExtra("cfg") ?: "{}")
        landscape = cfg.optString("layout", "p") != "p"
        shots = StoryPlan.plan(cfg.optString("format"), cfg.optInt("duration", 30), cfg.optString("category"), cfg.optString("customName"), cfg.optInt("cut"))
        clips = arrayOfNulls(shots.size)
        front = cfg.optString("category") == "self"
        highlights = cfg.optString("format") == "highlights"

        fun label(size: Float, color: Int = Color.WHITE) = TextView(this).apply { textSize = size; setTextColor(color); gravity = Gravity.CENTER }
        fun button(text: String, color: Int = Color.parseColor("#16223B")) = Button(this).apply {
            this.text = text; isAllCaps = false; setTextColor(if (color == Color.parseColor("#FFC83D")) Color.parseColor("#16223B") else Color.WHITE)
            background = pill(color); minWidth = 0; minimumWidth = 0; setPadding(dp(14), 0, dp(14), 0)
        }
        counter = label(14f).apply { setTypeface(typeface, Typeface.BOLD) }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        line = label(if (landscape) 17f else 20f).apply { setTypeface(typeface, Typeface.BOLD) }
        hint = label(14f, Color.parseColor("#FFC83D"))
        big = label(110f).apply { setShadowLayer(16f, 0f, 4f, Color.BLACK) }
        mainBtn = button("Record", Color.parseColor("#FFC83D")).apply { textSize = 18f }
        backBtn = button("Back"); redoBtn = button("Redo last"); skipBtn = button("Skip")
        flipBtn = button("Flip"); exitBtn = button("Exit")
        quickBtn = button("Quick cut 3 s"); markBtn = button("\u2605 Keep this moment"); cutBtn = button("Pick cut")
        val cuts = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            for (b in listOf(quickBtn, markBtn, cutBtn)) addView(b, LinearLayout.LayoutParams(-2, dp(40)).apply { marginStart = dp(3); marginEnd = dp(3) })
        }

        previewView = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        previewView.onTaps({
            val r = recording ?: return@onTaps
            if (stage != Stage.RECORDING) return@onTaps
            paused = !paused
            if (paused) r.pause() else r.resume()
            Toast.makeText(this, if (paused) "Paused. Tap to continue" else "Recording", Toast.LENGTH_SHORT).show()
        }) { if (flipBtn.isShown && flipBtn.isEnabled) flipBtn.performClick() }
        guide = MoveGuide(this)
        val camera = FrameLayout(this).apply {
            addView(previewView, FrameLayout.LayoutParams(-1, -1))
            addView(guide, FrameLayout.LayoutParams(-1, -1))
            addView(big, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(exitBtn, LinearLayout.LayoutParams(-2, dp(38)))
            addView(counter, LinearLayout.LayoutParams(0, -2, 1f))
            addView(flipBtn, LinearLayout.LayoutParams(-2, dp(38)))
        }
        val small = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            for (b in listOf(backBtn, redoBtn, skipBtn)) addView(b, LinearLayout.LayoutParams(-2, dp(40)).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
        fun LinearLayout.instructions() {
            addView(line, LinearLayout.LayoutParams(-1, -2))
            addView(hint, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })
            addView(mainBtn, LinearLayout.LayoutParams(-2, dp(48)))
            addView(cuts, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(small, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        // the instructions sit beside or below the picture, never on top of it
        val root = LinearLayout(this).apply { setBackgroundColor(Color.BLACK) }
        if (landscape) {
            val side = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(8), dp(8), dp(24), dp(8))
                addView(top, LinearLayout.LayoutParams(-1, -2)); addView(progress, LinearLayout.LayoutParams(-1, -2))
                instructions()
            }
            root.addView(camera, LinearLayout.LayoutParams(0, -1, 1f))
            root.addView(ScrollView(this).apply { isFillViewport = true; addView(side) }, LinearLayout.LayoutParams(dp(290), -1))
        } else {
            root.orientation = LinearLayout.VERTICAL
            top.setPadding(dp(12), dp(36), dp(12), dp(4))
            val bottom = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(12), dp(6), dp(12), dp(24))
                instructions()
            }
            root.addView(top, LinearLayout.LayoutParams(-1, -2))
            root.addView(progress, LinearLayout.LayoutParams(-1, -2))
            root.addView(camera, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        }
        setContentView(root)

        mainBtn.setOnClickListener { onMain() }
        backBtn.setOnClickListener { index--; show() }
        redoBtn.setOnClickListener { index--; quick = false; startCountdown() }
        quickBtn.setOnClickListener { quick = true; startCountdown() }
        markBtn.setOnClickListener { markMs = recordedMs; show() }
        cutBtn.setOnClickListener { pickCut(if (index < shots.size && clips[index] != null) index else index - 1) }
        skipBtn.setOnClickListener {
            index = if (index < shots.size) index + 1 else clips.indexOfFirst { it == null }
            show()
        }
        flipBtn.setOnClickListener { front = !front; bind() }
        exitBtn.setOnClickListener { askExit() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { askExit() }
        })

        val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (needed.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) startCamera() else permissions.launch(needed)
        show()
    }

    private fun startCamera() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({ provider = f.get(); bind() }, ContextCompat.getMainExecutor(this))
    }

    private fun bind() {
        val p = provider ?: return
        p.unbindAll()
        val recorder = Recorder.Builder()
            .setTargetVideoEncodingBitRate(20_000_000)
            .setQualitySelector(QualitySelector.fromOrderedList(listOf(Quality.FHD, Quality.HD, Quality.SD),
                FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
            .build()
        val vc = VideoCapture.withOutput(recorder)
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        try {
            p.bindToLifecycle(this, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, preview, vc)
            capture = vc
        } catch (e: Exception) {
            capture = null
            Toast.makeText(this, "This camera is not available", Toast.LENGTH_SHORT).show()
        }
        show()
    }

    private fun onMain() {
        when (stage) {
            Stage.READY -> if (index < shots.size) { quick = false; startCountdown() } else makeVideo()
            Stage.COUNTDOWN -> { ui.removeCallbacks(tick); stage = Stage.READY; show() }
            Stage.RECORDING -> { discard = true; recording?.stop(); mainBtn.isEnabled = false }
            Stage.SAVED -> finish()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            countdown--
            if (countdown > 0) { show(); ui.postDelayed(this, 1000) } else record()
        }
    }

    private fun startCountdown() {
        if (capture == null) return
        stage = Stage.COUNTDOWN; countdown = 3
        show()
        ui.postDelayed(tick, 1000)
    }

    /** Films one shot. It stops by itself after the planned length plus one second to trim. */
    @SuppressLint("MissingPermission")
    private fun record() {
        val vc = capture ?: return
        val shot = shots[index]
        limitMs = if (quick) 4000L else (shot.seconds * 1000).toLong() + 1000L
        markMs = -1L
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "ThawClip-${System.currentTimeMillis()}-shot${index + 1}")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/ThawBooth")
        }
        val options = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values)
            .setDurationLimitMillis(limitMs)
            .build()
        previewView.display?.let { vc.targetRotation = it.rotation }
        val usedFront = front
        discard = false; recordedMs = 0L; paused = false
        stage = Stage.RECORDING
        show()
        recording = vc.output.prepareRecording(this, options).withAudioEnabled()
            .start(ContextCompat.getMainExecutor(this)) { ev ->
                if (ev is VideoRecordEvent.Status) {
                    recordedMs = ev.recordingStats.recordedDurationNanos / 1_000_000
                    show()
                } else if (ev is VideoRecordEvent.Finalize) {
                    recording = null
                    val uri = ev.outputResults.outputUri
                    val length = ev.recordingStats.recordedDurationNanos / 1_000_000
                    val ok = !ev.hasError() || ev.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED
                    stage = Stage.READY
                    if (!discard && ok && length > 500) {
                        clips[index]?.let { delete(it) }          // the retake replaces the old one
                        val wanted = if (quick || markMs >= 0) 3000L else (shot.seconds * 1000).toLong()
                        val cut = minOf(wanted, length)
                        // a marked moment keeps 2 s before the tap and 1 s after it
                        val from = if (markMs >= 0) markMs - 2000 else 500L
                        clips[index] = Clip(uri, length, usedFront, from.coerceIn(0L, length - cut), cut)
                        index++
                        if ((index until shots.size).all { clips[it] != null }) index = shots.size
                    } else {
                        try { contentResolver.delete(uri, null, null) } catch (e: Exception) { }
                        if (!discard) Toast.makeText(this, "That shot was not saved. Please try again.", Toast.LENGTH_LONG).show()
                    }
                    show()
                }
            }
    }

    private fun delete(c: Clip) { try { contentResolver.delete(c.uri, null, null) } catch (e: Exception) { } }

    private fun filmed() = clips.count { it != null }

    private fun finalSeconds() = clips.sumOf { it?.cutMs ?: 0L } / 1000.0

    /** Choose which 2 or 3 seconds of a filmed shot go into the video; the choice plays in a loop. */
    private fun pickCut(i: Int) {
        val clip = clips.getOrNull(i) ?: return
        var start = clip.startMs
        var length = clip.cutMs
        var player: MediaPlayer? = null
        val video = VideoView(this)
        val text = TextView(this).apply { gravity = Gravity.CENTER }
        val bar = SeekBar(this)
        fun seek() { player?.seekTo(start, MediaPlayer.SEEK_CLOSEST) }
        fun update() {
            bar.max = (clip.recordedMs - length).toInt()
            start = start.coerceIn(0L, clip.recordedMs - length)
            bar.progress = start.toInt()
            text.text = String.format("Keeps %.1f s to %.1f s", start / 1000.0, (start + length) / 1000.0)
            seek()
        }
        val lengths = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL; gravity = Gravity.CENTER }
        val full = minOf((shots[i].seconds * 1000).toLong(), clip.recordedMs)
        for ((name, ms) in listOf("2 s" to 2000L, "3 s" to 3000L, "Full shot" to full)) {
            lengths.addView(RadioButton(this).apply {
                this.text = name
                setOnClickListener { length = minOf(ms, clip.recordedMs); update() }
            })
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { if (user) { start = p.toLong(); update() } }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        val loop = object : Runnable {
            override fun run() {
                if (video.currentPosition >= start + length) seek()
                ui.postDelayed(this, 50)
            }
        }
        video.setOnPreparedListener { player = it; it.isLooping = true; update(); video.start(); ui.post(loop) }
        video.setVideoURI(clip.uri)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(video, LinearLayout.LayoutParams(-2, dp(if (landscape) 140 else 320)))
            addView(lengths); addView(bar, LinearLayout.LayoutParams(-1, -2)); addView(text)
        }
        AlertDialog.Builder(this).setTitle("Pick the cut").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Use this") { _, _ -> clip.startMs = start; clip.cutMs = length; show() }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { ui.removeCallbacks(loop); video.stopPlayback() }
            .show()
    }

    /** Queues the story for the background saver, so the rest of the app stays usable. */
    private fun makeVideo() {
        val list = clips.filterNotNull()
        if (list.isEmpty()) return
        stage = Stage.SAVED
        provider?.unbindAll(); capture = null
        Saver.addStory(applicationContext, list, cfg.toString())
        Saver.cameraBusy = false
        Saver.kick(applicationContext)
        show()
    }

    private fun askExit() {
        if (stage == Stage.SAVED || (filmed() == 0 && stage != Stage.RECORDING)) { finish(); return }
        if (stage == Stage.COUNTDOWN) { ui.removeCallbacks(tick); stage = Stage.READY; show() }
        if (stage == Stage.RECORDING) { discard = true; recording?.stop() }
        if (filmed() == 0) { finish(); return }
        AlertDialog.Builder(this)
            .setTitle("Exit Story Mood?")
            .setMessage("Your ${filmed()} clips stay in the gallery.")
            .setPositiveButton("Make video now") { _, _ -> if (stage == Stage.READY) makeVideo() }
            .setNegativeButton("Exit") { _, _ -> finish() }
            .setNeutralButton("Keep filming", null)
            .show()
    }

    /** Puts the whole screen in step with where the story is. */
    private fun show() {
        val done = index >= shots.size
        val shot = shots.getOrNull(index)
        val ready = stage == Stage.READY
        val has = !done && clips[index] != null
        val total = cfg.optInt("duration", 30)
        counter.text = if (done) "${filmed()} of ${shots.size} shots filmed" else "Shot ${index + 1} of ${shots.size}" + if (cfg.optInt("cut") < 0) (if (shot!!.seconds <= 2.0) " \u00b7 Short" else " \u00b7 Long") else ""
        val part = if (stage == Stage.RECORDING && shot != null) (recordedMs.toDouble() / limitMs).coerceIn(0.0, 1.0) else 0.0
        progress.progress = if (stage == Stage.SAVED) 1000 else ((minOf(index, shots.size) + part) * 1000 / shots.size).toInt()

        line.text = when {
            stage == Stage.SAVED -> "Making your video"
            done -> "That's your story!"
            else -> shot!!.text
        }
        hint.text = when {
            stage == Stage.SAVED -> "It saves in the background. You can close this and keep using the app."
            done -> String.format("Your video will be about %.0f s - you chose %d s", finalSeconds(), total)
            stage == Stage.RECORDING -> String.format("%s. Recording %.0f of %.0f s", shot!!.move.label, recordedMs / 1000.0, limitMs / 1000.0) + if (markMs >= 0) ". Moment marked" else ""
            else -> String.format("%s. About %.0f s%s", shot!!.move.label, Math.ceil(shot.seconds + 1), if (has) ". Filmed" else "")
        }
        guide.move = if (done || stage == Stage.SAVED) null else shot!!.move
        big.text = if (stage == Stage.COUNTDOWN) countdown.toString() else ""

        mainBtn.text = when {
            stage == Stage.COUNTDOWN -> "Cancel"
            stage == Stage.RECORDING -> "Cancel shot"
            stage == Stage.SAVED -> "Done"
            done -> "Make my video"
            has -> "Retake"
            filmed() == 0 -> "Record"
            else -> "Continue"
        }
        mainBtn.isEnabled = when {
            stage == Stage.READY && done -> filmed() > 0
            stage == Stage.READY -> capture != null
            else -> !(stage == Stage.RECORDING && discard)
        }
        fun visible(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
        visible(backBtn, ready && index > 0)
        visible(redoBtn, ready && index > 0 && clips[index - 1] != null)
        visible(skipBtn, ready && (!done || clips.any { it == null }))
        skipBtn.text = if (done) "Film skipped" else if (has) "Keep, next" else "Skip"
        visible(flipBtn, ready && !done)
        visible(exitBtn, stage != Stage.SAVED)
        visible(quickBtn, highlights && cfg.optInt("cut") == 0 && ready && !done)
        visible(markBtn, highlights && cfg.optInt("cut") == 0 && stage == Stage.RECORDING && !quick)
        visible(cutBtn, highlights && ready && (has || (index > 0 && clips[index - 1] != null)))
    }

    // leaving the app drops the shot being filmed; finished shots are kept
    override fun onStop() {
        super.onStop()
        Saver.cameraBusy = false
        if (stage == Stage.COUNTDOWN) { ui.removeCallbacks(tick); stage = Stage.READY; show() }
        if (recording != null) { discard = true; recording?.stop() }
    }
    override fun onStart() { super.onStart(); Saver.cameraBusy = stage != Stage.SAVED }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
