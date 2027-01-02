package com.wanderstest3.pojarush

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import java.io.File

/** NameMC's own site, for the player to look at: the skin whose Download button is pressed there comes to the launcher.
 * Nothing is read from the site by itself, which its terms don't allow. */
class SkinCatalogActivity : ComponentActivity() {
    companion object {
        const val FILE = "file"
        private const val SITE = "https://namemc.com/minecraft-skins"
        private const val LIMIT = 512 * 1024
        private val SKIN = Regex("""/texture/[0-9a-f]+\.png""")
    }

    @Volatile
    private var asked = false

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(Locales.wrap(newBase))
    }

    private fun ours(uri: Uri): Boolean = uri.scheme == "https" && (uri.host == "namemc.com" || uri.host.orEmpty().endsWith(".namemc.com"))

    /** The page fetches the picture its Download button is for, as it would have. */
    private fun take(web: WebView, url: String): Boolean {
        val uri = Uri.parse(url)
        if (!ours(uri) || !SKIN.matches(uri.path.orEmpty())) return false
        asked = true
        web.evaluateJavascript(
            "fetch(${org.json.JSONObject.quote(url)}).then(r=>{if(!r.ok)throw r.status;return r.blob()}).then(b=>{const f=new FileReader();f.onload=()=>PojarushSkin.take(f.result);f.readAsDataURL(b)}).catch(e=>PojarushSkin.take(''))",
            null,
        )
        return true
    }

    private inner class Hands {
        @JavascriptInterface
        fun take(data: String) {
            if (!asked || data.length > LIMIT) return
            asked = false
            val skin = runCatching { Skins.skinOf(this@SkinCatalogActivity, Base64.decode(data.substringAfter("base64,"), Base64.DEFAULT)) }
            runOnUiThread {
                skin.onSuccess {
                    val file = File(cacheDir, "catalog-skin.png").apply { writeBytes(it) }
                    setResult(Activity.RESULT_OK, Intent().putExtra(FILE, file.path))
                    finish()
                }.onFailure { Toast.makeText(this@SkinCatalogActivity, it.message, Toast.LENGTH_LONG).show() }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fullscreen.apply(this)
        val root = FrameLayout(this)
        val progress = ProgressBar(this).apply { isIndeterminate = true }
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Hands(), "PojarushSkin")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (take(view, request.url.toString())) return true
                if (!request.isForMainFrame || ours(request.url)) return false
                if (request.hasGesture() && request.url.scheme == "https") runCatching { startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                progress.visibility = ProgressBar.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String) {
                progress.visibility = ProgressBar.GONE
            }
        }
        web.setDownloadListener { url, _, _, _, _ -> take(web, url) }
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(progress, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER))
        setContentView(root)
        onBackPressedDispatcher.addCallback(this) { if (web.canGoBack()) web.goBack() else finish() }
        Toast.makeText(this, R.string.skin_catalog_hint, Toast.LENGTH_LONG).show()
        web.loadUrl(SITE)
    }
}
