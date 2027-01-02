package com.wanderstest3.pojarush.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.wanderstest3.pojarush.Markdown
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.SkinCatalogActivity
import com.wanderstest3.pojarush.javaedition.JavaModrinth
import com.wanderstest3.pojarush.javaedition.OptiFine
import java.io.File

/** What a project says of itself. */
@Composable
internal fun ProjectText(text: String) {
    val link = "#%06X".format(AccentText.toArgb() and 0xFFFFFF)
    val page = remember(text, link) { Markdown.page(text, link) }
    val shots = remember(page) { Markdown.pictures(page).map { JavaModrinth.Shot(it) } }
    var open by remember(page) { mutableStateOf<String?>(null) }
    open?.let { url -> PictureViewer(shots, shots.indexOfFirst { it.url == url }) { open = null } }
    val shape = RoundedCornerShape(12.dp)
    AndroidView(
        modifier = Modifier.fillMaxSize().liquidGlass(shape).clip(shape),
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val address = request.url.toString()
                        if (address.startsWith(Markdown.PICTURE)) open = Uri.decode(address.removePrefix(Markdown.PICTURE))
                        else if (request.url.scheme == "https" || request.url.scheme == "http") openSite(view.context, address)
                        return true
                    }
                }
            }
        },
        update = {
            if (it.tag != page) {
                it.tag = page
                it.loadDataWithBaseURL("https://modrinth.com/", page, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
    )
}

/** OptiFine's own download page: its author gives the file nowhere else. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun OptiFinePage(file: String, onDismiss: () -> Unit, onFile: (url: String, cookies: String, agent: String) -> Unit) {
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text("OptiFine") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Hint(stringResource(R.string.java_optifine_page))
            AndroidView(
                modifier = Modifier.fillMaxWidth().heightIn(min = 260.dp, max = 460.dp).clip(RoundedCornerShape(10.dp)),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        fun take(url: String): Boolean {
                            if (!OptiFine.isFile(url)) return false
                            onFile(url, CookieManager.getInstance().getCookie(url).orEmpty(), settings.userAgentString)
                            return true
                        }
                        webViewClient = object : WebViewClient() {
                            // What the page's advertisements open stays out of the launcher.
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                take(request.url.toString()) || request.url.host?.removePrefix("www.") != "optifine.net"
                        }
                        setDownloadListener { url, _, _, _, _ -> take(url) }
                        loadUrl(OptiFine.page(file))
                    }
                },
                onRelease = { it.destroy() },
            )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The skins' site, in a window of the launcher's that takes what is downloaded there. */
@Composable
internal fun rememberSkinSite(onFile: (File) -> Unit): () -> Unit {
    val context = LocalContext.current
    val site = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val file = result.data?.getStringExtra(SkinCatalogActivity.FILE)
        if (result.resultCode == Activity.RESULT_OK && file != null) onFile(File(file))
    }
    return { site.launch(Intent(context, SkinCatalogActivity::class.java)) }
}
