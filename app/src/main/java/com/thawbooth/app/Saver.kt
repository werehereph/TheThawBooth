package com.thawbooth.app

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.text.*
import android.widget.Toast
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.effect.*
import androidx.media3.transformer.*
import com.google.common.collect.ImmutableList
import org.json.JSONObject
import java.io.File

/** Who is on, and which of their cards, for turn number i (all counted from 0). */
class Turn(i: Int, cards: Int, players: Int, finishFirst: Boolean) {
    val card = if (finishFirst) i % cards else i / players
    val player = if (finishFirst) i / cards else i % players
    fun question(cards: Int, same: Boolean, size: Int) = (if (same) card else player * cards + card).coerceIn(0, size - 1)
}

object Saver {
    @Volatile var cameraBusy = false
    var listener: ((Int) -> Unit)? = null
    fun dir(c: Context) = File(c.filesDir, "jobs").apply { mkdirs() }
    fun pending(c: Context) = dir(c).listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()
    fun add(c: Context, raw: File, cfg: String, mirror: Boolean, tag: String) {
        val id = System.currentTimeMillis().toString()
        raw.renameTo(File(dir(c), "$id.mp4"))
        File(dir(c), "$id.json").writeText(JSONObject(cfg).put("mirror", mirror).put("tag", tag).toString())
    }
    fun addStory(c: Context, clips: List<Clip>, cfg: String) {
        val list = org.json.JSONArray()
        for (k in clips) list.put(JSONObject().put("uri", k.uri.toString()).put("ms", k.recordedMs)
            .put("front", k.front).put("start", k.startMs).put("cut", k.cutMs))
        File(dir(c), "${System.currentTimeMillis()}.json").writeText(JSONObject(cfg).put("story", list).toString())
    }
    fun kick(c: Context) {
        if (pending(c).isNotEmpty()) try { c.startForegroundService(Intent(c, SaveService::class.java)) } catch (e: Exception) { }
    }
    fun newVideo(c: Context, name: String): Uri? = c.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/ThawBooth")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    })
    fun publish(c: Context, u: Uri) {
        c.contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }
}

/**
 * The text drawn on videos. Three layouts:
 *  "p" portrait: full-width box at the very top, handle line at the bottom.
 *  "w" landscape 16:9: question like a subtitle (box only as wide as the text) at the bottom centre, handle line right under it.
 *  "b" landscape video inside a tall 9:16 frame: white text on black above the video, handle line on black just below it.
 */
class OverlayArt(private val cfg: JSONObject, private val font: Typeface) {
    private fun color(key: String, def: Int) = try { Color.parseColor(cfg.optString(key)) } catch (e: Exception) { def }
    private fun layout(t: String, size: Float, c: Int, width: Int, shadow: Boolean): StaticLayout {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = c; textSize = size; typeface = font }
        if (shadow) p.setShadowLayer(size * 0.25f, 0f, 2f, Color.BLACK)
        return StaticLayout.Builder.obtain(t, 0, t.length, p, width).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
    }
    /** Handle text size: 100% is the default (smaller than before), Settings can make it 50% to 200%. */
    private fun footerPx(unit: Int): Float = unit * 0.026f * cfg.optInt("footerSize", 100).coerceIn(40, 250) / 100f

    fun frame(w: Int, h: Int, text: String, showFooter: Boolean = true, mode: String = "p", srcAspect: Float = 16f / 9f): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val unit = minOf(w, h)
        val footer = cfg.optString("footer").trim()
        val hasFooter = showFooter && footer.isNotEmpty()
        val bg = color("bgColor", Color.BLACK)
        val a = cfg.optInt("bgOpacity", 40).coerceIn(0, 100) * 255 / 100
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(a, Color.red(bg), Color.green(bg), Color.blue(bg)) }
        when (mode) {
            "w" -> {
                var bottom = h * 0.94f
                if (hasFooter) {
                    val f = layout(footer, footerPx(unit), Color.WHITE, (w * 0.9f).toInt(), true)
                    val top = bottom - f.height
                    c.save(); c.translate(w * 0.05f, top); f.draw(c); c.restore()
                    bottom = top - unit * 0.012f
                }
                if (text.isNotEmpty()) {
                    val inner = (w * 0.7f).toInt()
                    val pad = unit * 0.022f
                    val l = layout(text, unit * 0.05f, color("textColor", Color.WHITE), inner, a == 0)
                    var tw = 0f
                    for (i in 0 until l.lineCount) tw = maxOf(tw, l.getLineWidth(i))
                    val boxW = tw + pad * 2
                    val boxH = l.height + pad
                    val left = (w - boxW) / 2f
                    val top = bottom - boxH
                    c.drawRoundRect(RectF(left, top, left + boxW, top + boxH), pad * 0.6f, pad * 0.6f, boxPaint)
                    c.save(); c.translate((w - inner) / 2f, top + pad / 2f); l.draw(c); c.restore()
                }
            }
            "b" -> {
                val inner = (w * 0.9f).toInt()
                val vh = w / srcAspect
                val vTop = (h - vh) / 2f
                val gap = unit * 0.03f
                if (text.isNotEmpty()) {
                    val l = layout(text, w * 0.052f, Color.WHITE, inner, false)
                    c.save(); c.translate((w - inner) / 2f, maxOf(vTop - gap - l.height, 0f)); l.draw(c); c.restore()
                }
                if (hasFooter) {
                    val f = layout(footer, footerPx(unit), Color.WHITE, inner, false)
                    c.save(); c.translate((w - inner) / 2f, vTop + vh + gap); f.draw(c); c.restore()
                }
            }
            else -> {
                val inner = (w * 0.9f).toInt()
                if (text.isNotEmpty()) {
                    val l = layout(text, w * 0.052f, color("textColor", Color.WHITE), inner, a == 0)
                    // one and a half blank lines above the text, so app menus do not cover it
                    val skip = if (h > w) 1.5f * l.height / l.lineCount else 0f
                    // full width strip, always at least two lines tall; one line sits in the middle
                    val lineH = l.height.toFloat() / l.lineCount
                    val boxH = maxOf(l.height.toFloat(), lineH * 2f) + w * 0.03f
                    c.drawRect(0f, skip, w.toFloat(), skip + boxH, boxPaint)
                    c.save(); c.translate(w * 0.05f, skip + (boxH - l.height) / 2f); l.draw(c); c.restore()
                }
                if (hasFooter) {
                    val l = layout(footer, footerPx(w), Color.WHITE, inner, true)
                    c.translate(w * 0.05f, h * 0.96f - l.height); l.draw(c)
                }
            }
        }
        return bmp
    }
}

/** Adds text, mirror and beauty to finished takes one at a time, without blocking the screen. */
class SaveService : Service() {
    private var busy = false
    private var transformer: Transformer? = null
    private var joiner: StoryJoiner? = null
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("save", "Saving videos", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "save").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Saving your video").build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (!busy) next()
        return START_NOT_STICKY
    }

    private fun next() {
        val jobs = Saver.pending(this)
        Saver.listener?.invoke(jobs.size)
        val job = jobs.firstOrNull()
        if (job == null || Saver.cameraBusy) { busy = false; stopSelf(); return }
        busy = true
        export(job, true)
    }

    private fun story(job: File) {
        val cfg = JSONObject(job.readText())
        val a = cfg.getJSONArray("story")
        val clips = (0 until a.length()).map { a.getJSONObject(it) }.map {
            Clip(Uri.parse(it.getString("uri")), it.getLong("ms"), it.getBoolean("front"), it.getLong("start"), it.getLong("cut"))
        }
        // counted before starting, so a story that crashes the app is not retried for ever
        val tries = cfg.optInt("tries") + 1
        job.writeText(cfg.put("tries", tries).toString())
        val j = StoryJoiner(applicationContext, cfg)
        joiner = j
        j.join(clips) { uri ->
            if (uri != null || tries >= 3) {
                job.delete()
                if (uri == null) {
                    Toast.makeText(applicationContext, "Your story could not be made. The clips are in your gallery.", Toast.LENGTH_LONG).show()
                    Saver.listener?.invoke(-1)
                }
                next()
            } else { busy = false; stopSelf() }          // stays queued for the next try
        }
    }

    private fun export(job: File, withBeauty: Boolean) {
        if (withBeauty && JSONObject(job.readText()).has("story")) { story(job); return }
        val raw = File(job.path.removeSuffix(".json") + ".mp4")
        val out = File(cacheDir, "out.mp4").apply { delete() }
        if (!raw.exists()) { job.delete(); next(); return }
        var beauty = 0f
        try {
            val cfg = JSONObject(job.readText())
            beauty = if (withBeauty) when (cfg.optInt("beauty")) { 1 -> 0.4f; 2 -> 0.7f; 3 -> 1f; else -> 0f } else 0f
            val arr = cfg.optJSONArray("qs")
            val qs = if (arr != null && arr.length() > 0) (0 until arr.length()).map { arr.optString(it) } else listOf(cfg.optString("q"))
            val secs = cfg.optInt("secs", 15)
            val players = cfg.optInt("players", 1).coerceAtLeast(1)
            val buffer = cfg.optInt("buffer").coerceAtLeast(0)
            val cards = cfg.optInt("cards", qs.size).coerceAtLeast(1)
            val finishFirst = cfg.optString("order") == "finish"
            val same = cfg.optBoolean("same", true)
            val r = MediaMetadataRetriever()
            r.setDataSource(raw.path)
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0
            r.release()
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            val art = OverlayArt(cfg, Typeface.createFromAsset(assets, "fonts/Poppins-SemiBold.ttf"))
            // "auto" is a video picked from the gallery: upright videos get the portrait layout, sideways ones the landscape choice
            val asked = cfg.optString("layout", "p")
            val mode = when {
                asked == "auto" -> if (w > h) cfg.optString("landLayout", "w") else "p"
                asked != "p" && w <= h -> "p"
                else -> asked
            }
            val aspect = w.toFloat() / h
            val frameW = if (mode == "b") 1080 else w
            val frameH = if (mode == "b") 1920 else h
            val frames = qs.map { art.frame(frameW, frameH, it, true, mode, aspect) }
            // introduction: free recording before "Start answering" shows no question, only the follow line
            val introSecs = cfg.optDouble("introSecs", 0.0)
            val introFrame = if (introSecs > 0.0) art.frame(frameW, frameH, "", true, mode, aspect) else null
            val overlay = object : BitmapOverlay() {
                override fun getBitmap(presentationTimeUs: Long): Bitmap {
                    val t = presentationTimeUs / 1_000_000.0
                    if (introFrame != null && t < introSecs) return introFrame
                    val e = t - introSecs
                    val slot = (secs + buffer).toDouble()
                    val total = cards * players
                    val idx = minOf((e / slot).toInt(), total - 1)
                    val shown = if (e - idx * slot < secs || idx >= total - 1) idx else idx + 1
                    return frames[Turn(shown, cards, players, finishFirst).question(cards, same, frames.size)]
                }
            }
            val effects = ArrayList<Effect>()
            if (beauty > 0f) effects.add(BeautyEffect(beauty))
            if (cfg.optBoolean("mirror")) effects.add(ScaleAndRotateTransformation.Builder().setScale(-1f, 1f).build())
            // sideways video in a tall frame: scale it to fit the width, the rest of the frame stays black
            if (mode == "b") effects.add(androidx.media3.effect.Presentation.createForWidthAndHeight(1080, 1920, androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT))
            effects.add(androidx.media3.effect.Contrast(if (cfg.optBoolean("mirror")) 0.12f else 0.06f))   // less faded, more for the front camera; text is added after, so it is unchanged
            effects.add(OverlayEffect(ImmutableList.of<TextureOverlay>(overlay)))
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(raw)))
                .setEffects(Effects(emptyList(), effects)).build()
            // without this the encoder picks a much lower bitrate and the picture turns soft
            val encoders = DefaultEncoderFactory.Builder(this)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(16_000_000).build())
                .build()
            val t = Transformer.Builder(this).setEncoderFactory(encoders).addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) { store(job, raw, out) }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    if (beauty > 0f) export(job, false) else store(job, raw, raw)
                }
            }).build()
            transformer = t
            t.start(item, out.path)
        } catch (e: Exception) {
            if (beauty > 0f) export(job, false) else store(job, raw, raw)
        }
    }

    private fun store(job: File, raw: File, file: File) {
        Thread {
            var ok = false
            var uri: Uri? = null
            try {
                val tag = JSONObject(job.readText()).optString("tag")
                val u = Saver.newVideo(this, "ThawBooth-${job.nameWithoutExtension}-$tag")!!
                uri = u
                contentResolver.openOutputStream(u)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
                Saver.publish(this, u)
                ok = true
            } catch (e: Exception) {
                uri?.let { contentResolver.delete(it, null, null) }
            }
            Handler(Looper.getMainLooper()).post {
                // a failed save (for example, storage full) stays queued and is retried later
                if (ok) {
                    if (JSONObject(job.readText()).optString("tag") == "edit")
                        Toast.makeText(applicationContext, "Done editing. Check your gallery", Toast.LENGTH_LONG).show()
                    job.delete(); raw.delete(); next()
                } else { busy = false; stopSelf() }
            }
        }.start()
    }

    override fun onDestroy() {
        try { if (busy) { transformer?.cancel(); joiner?.cancel() } } catch (e: Exception) { }
        super.onDestroy()
    }
}
