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
            runOnUiThread { startActivity(Intent(this@MainActivity, VlogActivity::class.java).putExtra("cfg", cfg)) }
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
                camLauncher.launch(Intent(this@MainActivity, CameraActivity::class.java).putExtra("cfg", cfg))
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
