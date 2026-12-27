package dev.olaf.oscanner.feature.text

import android.text.TextUtils
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.olaf.oscanner.core.pdf.Formula

/** Only fixed bundled scripts run. OCR text is escaped HTML text, never script or markup. */
@Suppress("SetJavaScriptEnabled")
@Composable
internal fun ReadableText(value: String) {
    val math = remember(value) { Formula.hasMath(value) }
    var raw by remember(value) { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.onSurface
    if (math) {
        Text(stringResource(R.string.formula_check), style = MaterialTheme.typography.bodySmall)
        TextButton({ raw = !raw }) {
            Text(stringResource(if (raw) R.string.formula_show else R.string.formula_raw))
        }
    }
    if (!math || raw) {
        SelectionContainer { Text(value, style = MaterialTheme.typography.bodyLarge, color = color) }
        return
    }
    key(value, color) {
        var height by remember { mutableIntStateOf(180) }
        val ink = "#%06x".format(color.toArgb() and 0xffffff)
        val html = remember {
            val body = Formula.spans(value).joinToString("") {
                if (it.latex == null) TextUtils.htmlEncode(it.source)
                else "<span class='eq' data-d='" + it.display + "'>" + TextUtils.htmlEncode(it.latex) + "</span>"
            }
            """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'self' 'unsafe-inline'; font-src 'self'; script-src 'self'">
            <link rel="stylesheet" href="katex.min.css"><style>
            body{margin:0;color:$ink;font:16px/1.7 sans-serif;white-space:pre-wrap;overflow-wrap:anywhere}
            .katex{white-space:nowrap}.katex-display{overflow-x:auto;padding:5px 0;margin:4px 0}
            </style><body><main>$body</main><script src="katex.min.js"></script><script src="render.js"></script></body>"""
        }
        AndroidView(modifier = Modifier.fillMaxWidth().height(height.dp), factory = { context ->
            WebView(context).apply {
                setBackgroundColor(0)
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        val url = request.url
                        val path = url.path.orEmpty().removePrefix("/")
                        if (request.isForMainFrame && url.toString() == "https://math.invalid/index.html")
                            return WebResourceResponse("text/html", "UTF-8", html.byteInputStream())
                        val type = when (path) {
                            "katex.min.js", "render.js" -> "application/javascript"
                            "katex.min.css" -> "text/css"
                            else -> if (path.startsWith("fonts/KaTeX_") && path.endsWith(".woff2") && ".." !in path) "font/woff2" else null
                        }
                        if (url.host == "math.invalid" && type != null) {
                            val input = runCatching { context.assets.open("math/$path") }.getOrNull()
                            if (input != null) return WebResourceResponse(type, null, input)
                        }
                        return WebResourceResponse("text/plain", null, null)
                    }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                        if (request.isForMainFrame || request.url.path?.endsWith(".js") == true) raw = true
                    }
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript("typeof katex === 'object' && !!document.querySelector('main')") {
                            if (it != "true") raw = true
                        }
                        fun measure() = view.evaluateJavascript("Math.ceil(document.querySelector('main').getBoundingClientRect().height)") {
                            it.toIntOrNull()?.let { h -> height = (h + 12).coerceIn(48, 12000) }
                        }
                        measure()
                        view.postDelayed({ measure() }, 450)
                    }
                }
                loadUrl("https://math.invalid/index.html")
            }
        }, onRelease = { it.destroy() })
    }
}
