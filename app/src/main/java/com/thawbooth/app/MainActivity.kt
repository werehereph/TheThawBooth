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
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val cfg = editCfg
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
