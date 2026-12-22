package com.thawbooth.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Color
import android.os.Bundle
import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts

/** Hosts the Thaw Booth screens (assets/www) and hands recording over to the native CameraActivity. */
class MainActivity : ComponentActivity() {

    private lateinit var web: WebView

    private val camLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val ok = result.resultCode == Activity.RESULT_OK
            web.evaluateJavascript("window.__nativeDone && window.__nativeDone($ok)", null)
        }

    private var editCfg = "{}"

    /** Vlogger Mood: pick a video from the gallery, it is queued with the text and handle and saved as a new video. */
    private val many = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        if (uris.size !in 4..10) say("Pick 4 to 10 videos.") else highlights(uris)
    }

    private fun highlights(uris: List<Uri>) {
        val cfg = JSONObject(editCfg).put("out", "highlights.mp4")
        val lengths = uris.map { uri ->
            val r = android.media.MediaMetadataRetriever()
            try {
                r.setDataSource(this, uri)
                r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
            } catch (e: Exception) { 0L } finally { r.release() }
        }
        if (lengths.any { it < 500L }) return say("One of those videos can't be read. Pick another.")
        val style = cfg.optString("style", "classic")
        val target = cfg.optInt("secs", 30) * 1000L
        val clips = ArrayList<Clip>()
        if (style == "full") uris.forEachIndexed { i, u -> clips.add(Clip(u, lengths[i], false, 0L, lengths[i])) }
        else {
            val n = uris.size
            val count = when (style) {
                "alternate" -> maxOf(n, (target / 2500L).toInt())
                "buildup" -> maxOf(n * 2, (target / 2500L).toInt())
                "burst" -> maxOf(n, (target / 800L).toInt())
                else -> n
            }
            val rounds = (count + n - 1) / n
            for (k in 0 until count) {
                val i = k % n
                // build up starts with long pieces and gets faster towards the end
                val weight = if (style == "buildup") 1.5 - k.toDouble() / (count - 1) else 1.0
                val cut = minOf((target * weight / count).toLong(), lengths[i])
                val start = (lengths[i] - cut) * (k / n + 1) / (rounds + 1)
                clips.add(Clip(uris[i], lengths[i], false, start, cut))
            }
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        say("Making your highlights. Keep the app open.")
        StoryJoiner(applicationContext, cfg).join(clips) { out ->
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            say(if (out != null) "Done editing. Check your gallery" else "The video could not be made. Try other videos.")
        }
    }

    private fun backupTemp() = File(cacheDir, "backup.json")

    private val backupSaver = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) try {
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(backupTemp().readBytes()) }
            say("Backup saved")
        } catch (e: Exception) { say("Backup failed. Try again.") }
    }

    private val backupOpener = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) try {
            val text = contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
            web.evaluateJavascript("window.__restore && window.__restore(${JSONObject.quote(text)})", null)
        } catch (e: Exception) { say("Could not open that file.") }
    }

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val cfg = editCfg
            say("Processing your video. Keep the app open.")
            Thread {
                try {
                    val raw = File(cacheDir, "edit-src.mp4").apply { delete() }
                    contentResolver.openInputStream(uri)!!.use { i -> raw.outputStream().use { o -> i.copyTo(o) } }
                    Saver.add(this, raw, cfg, false, "edit")
                    runOnUiThread { Saver.kick(this) }
                } catch (e: Exception) { }
            }.start()
        }
    }

    /** Reaction Video: pick a video from the gallery, then record yourself watching it. */
    private var reactCfg = "{}"
    private val reactPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val screen = if (sideways(reactCfg)) ReactionLandscapeActivity::class.java else ReactionActivity::class.java
            startActivity(Intent(this, screen).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra("cfg", reactCfg))
        }
    }

    // keeps the choices if Android closes this screen while the gallery is open
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("reactCfg", reactCfg)
    }

    private fun sideways(cfg: String) = try { JSONObject(cfg).optString("layout", "p") != "p" } catch (e: Exception) { false }

    override fun onResume() {
        super.onResume()
        Saver.listener = { n -> web.evaluateJavascript("window.__saving && window.__saving($n)", null) }
        Saver.kick(this)
        // a camera screen may still be closing, so look again shortly
        web.postDelayed({ Saver.kick(this) }, 1500)
    }

    override fun onDestroy() {
        Saver.listener = null
        super.onDestroy()
    }

    private var downloading = false

    private fun reactScreen(uri: Uri, cfg: String) = startActivity(Intent(this,
        if (sideways(cfg)) ReactionLandscapeActivity::class.java else ReactionActivity::class.java).setData(uri).putExtra("cfg", cfg))

    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    /** YouTube and web pages play on screen; a link to a video file is downloaded and used like a gallery video. */
    private fun openLink(link: String, cfg: String) {
        if (!link.startsWith("https://")) { say("Please paste a link that starts with https://"); return }
        val page = Intent(this, LinkReactionActivity::class.java).putExtra("url", link).putExtra("cfg", cfg)
        if (LinkReactionActivity.youtubeId(link) != null) { startActivity(page); return }
        if (downloading) { say("Still downloading the last video"); return }
        downloading = true
        say("Checking the link...")
        Thread {
            val file = File(cacheDir, "react-link.mp4")
            var isVideo = false
            var ok = false
            try {
                val c = URL(link).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 30000
                val type = c.contentType.orEmpty().lowercase()
                val path = Uri.parse(link).path.orEmpty().lowercase()
                isVideo = c.responseCode == 200 && (type.startsWith("video/") ||
                    (type.startsWith("application/octet-stream") && listOf(".mp4", ".mov", ".webm", ".mkv", ".m4v").any { path.endsWith(it) }))
                if (isVideo) {
                    runOnUiThread { say("Downloading the video...") }
                    c.inputStream.use { i -> file.outputStream().use { o -> i.copyTo(o) } }
                    ok = true
                }
                c.disconnect()
            } catch (e: Exception) { }
            runOnUiThread {
                downloading = false
                val here = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                when {
                    !here -> say("Tap Use this link again when you are ready")
                    ok -> reactScreen(Uri.fromFile(file), cfg)
                    isVideo -> say("The download failed. Check your connection and storage.")
                    else -> startActivity(page)
                }
            }
        }.start()
    }

    inner class Bridge {
        @JavascriptInterface
        fun reactLink(link: String, cfg: String) {
            runOnUiThread { openLink(link.trim(), cfg) }
        }

        @JavascriptInterface
        fun vlog(cfg: String) {
            runOnUiThread { startActivity(Intent(this@MainActivity, if (sideways(cfg)) VlogLandscapeActivity::class.java else VlogActivity::class.java).putExtra("cfg", cfg)) }
        }

        @JavascriptInterface
        fun story(cfg: String) {
            runOnUiThread { startActivity(Intent(this@MainActivity, if (sideways(cfg)) StoryLandscapeActivity::class.java else StoryActivity::class.java).putExtra("cfg", cfg)) }
        }

        @JavascriptInterface
        fun react(cfg: String) {
            runOnUiThread { reactCfg = cfg; reactPicker.launch("video/*") }
        }

        @JavascriptInterface
        fun highlights(cfg: String) {
            runOnUiThread {
                android.app.AlertDialog.Builder(this@MainActivity).setTitle("Video shape")
                    .setItems(arrayOf("Portrait", "Landscape")) { _, which ->
                        editCfg = JSONObject(cfg).put("layout", if (which == 1) "w" else "p").toString()
                        many.launch("video/*")
                    }.show()
            }
        }

        @JavascriptInterface
        fun backup(json: String) {
            runOnUiThread { backupTemp().writeText(json); backupSaver.launch("thawbooth-backup.json") }
        }

        @JavascriptInterface
        fun restore() {
            runOnUiThread { backupOpener.launch(arrayOf("*/*")) }
        }

        @JavascriptInterface
        fun editVideo(cfg: String) {
            runOnUiThread {
                editCfg = try { JSONObject(cfg).apply { put("q", optString("text")) }.toString() } catch (e: Exception) { cfg }
                picker.launch("video/*")
            }
        }

        @JavascriptInterface
        fun openUrl(url: String) {
            if (!url.startsWith("https://chatgpt.com/")) return
            runOnUiThread {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun copyText(text: String) {
            runOnUiThread {
                try {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("prompt", text))
                } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun record(cfg: String) {
            runOnUiThread {
                camLauncher.launch(Intent(this@MainActivity, if (sideways(cfg)) CameraLandscapeActivity::class.java else CameraActivity::class.java).putExtra("cfg", cfg))
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        reactCfg = savedInstanceState?.getString("reactCfg") ?: "{}"
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#E9F2F7"))
        setContentView(web)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "ThawNative")
        web.loadUrl("file:///android_asset/www/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("window.__back ? window.__back() : false") { handled ->
                    if (handled != "true") moveTaskToBack(true)   // first screen: minimise, never close
                }
            }
        })
    }
}
