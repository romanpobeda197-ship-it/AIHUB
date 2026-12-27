package me.rerere.rikkahub.ui.components.canvas

import android.util.Base64
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream

@Suppress("DEPRECATION")
@Composable
internal fun IsolatedCanvasView(
    html: String,
    modifier: Modifier = Modifier,
    onConsole: (String) -> Unit,
    onEmptyPreview: () -> Unit,
    onRendererLost: () -> Unit,
) {
    val console = rememberUpdatedState(onConsole)
    val empty = rememberUpdatedState(onEmptyPreview)
    val lost = rememberUpdatedState(onRendererLost)
    val page = remember(html) {
        Base64.encodeToString(canvasSandboxHtml(html).encodeToByteArray(), Base64.NO_WRAP)
    }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.apply {
                    javaScriptEnabled = true
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    allowContentAccess = false
                    allowFileAccess = false
                    allowFileAccessFromFileURLs = false
                    allowUniversalAccessFromFileURLs = false
                    blockNetworkLoads = true
                    domStorageEnabled = false
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setGeolocationEnabled(false)
                }
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse? {
                        if (request.url.scheme in setOf("data", "about", "blob")) return null
                        return WebResourceResponse(
                            "text/plain", "UTF-8", 403, "Blocked", emptyMap(),
                            ByteArrayInputStream(ByteArray(0)),
                        )
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        view.postDelayed({
                            if (view.isAttachedToWindow) {
                                view.evaluateJavascript(canvasContentProbe) { result ->
                                    if (result == "false" && view.isAttachedToWindow) empty.value()
                                }
                            }
                        }, 700L)
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) {
                            console.value("WebView: ${error.errorCode}")
                            empty.value()
                        }
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        lost.value()
                        return true
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onPermissionRequest(request: PermissionRequest) {
                        request.deny()
                    }

                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        val level = message.messageLevel().name
                        console.value("$level ${message.lineNumber()} · ${message.message().take(500)}")
                        return true
                    }
                }
                setDownloadListener { _, _, _, _, _ -> }
                loadData(page, "text/html; charset=UTF-8", "base64")
            }
        },
        onRelease = { it.destroy() },
    )
}

private const val canvasContentProbe =
    "Boolean(document.body && (document.body.innerText.trim() || " +
        "document.body.querySelector('button,input,textarea,select,canvas,svg,img,video,progress'))) "
