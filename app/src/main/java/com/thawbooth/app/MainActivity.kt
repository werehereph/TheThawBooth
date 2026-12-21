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

    private fun sideways(cfg: String) = try { JSONObject(cfg).optString("layout", "p") != "p" } catch (e: Exception) { false }

    override fun onResume() {
        super.onResume()
        Saver.listener = { n -> web.evaluateJavascript("window.__saving && window.__saving($n)", null) }
        Saver.kick(this)
    }

    override fun onDestroy() {
        Saver.listener = null
        super.onDestroy()
    }

    inner class Bridge {
        @JavascriptInterface
        fun vlog(cfg: String) {
            runOnUiThread { startActivity(Intent(this@MainActivity, if (sideways(cfg)) VlogLandscapeActivity::class.java else VlogActivity::class.java).putExtra("cfg", cfg)) }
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
