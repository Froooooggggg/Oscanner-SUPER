package dev.olaf.oscanner.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.TextUtils
import android.webkit.*
import dev.olaf.oscanner.core.pdf.Formula
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

// Render only escaped OCR spans and bundled KaTeX assets. Positions belong to the new page.
@Suppress("DEPRECATION", "SetJavaScriptEnabled")
internal suspend fun localLayout(context: Context, text: String, output: ByteArrayOutputStream, visuals: List<Illustration>, split: Float? = null): JSONObject {
    val paragraphs = Formula.paragraphs(text).filter(String::isNotBlank)
    require(paragraphs.isNotEmpty() || visuals.isNotEmpty())
    val figures = JSONArray()
    val hints = paragraphs.indices.filter { i -> listOf("如图","下图","图示","见图").any { it in paragraphs[i] } }.toMutableList()
    var previous = 0
    val slots = visuals.groupBy { visual ->
        val estimate = (visual.fraction * paragraphs.size).toInt()
        val hint = if (visual.table) null else hints.minByOrNull { kotlin.math.abs(it-estimate) }
        when {
            hint != null && kotlin.math.abs(hint-estimate) <= paragraphs.size/3+1 -> {
                hints.remove(hint)
                hint+1
            }
            visual.table && visual.fraction >= .93f -> paragraphs.size
            else -> estimate
        }.coerceAtLeast(previous).also { previous = it }
    }
    val question = Regex("""^\s*\d{1,3}[.、．)](?!\d)""")
    val starts = paragraphs.indices.filter { question.containsMatchIn(paragraphs[it]) }
    val boundary = split?.let { fraction ->
        val target = fraction * paragraphs.size
        val heading = Regex("""^\s*[#*]*\s*题型\s*[二2２]""")
        val candidates = paragraphs.indices.filter { heading.containsMatchIn(paragraphs[it]) }
        (candidates.ifEmpty { starts.drop(1) }).minByOrNull { kotlin.math.abs(it-target) }
            ?.takeIf { it in paragraphs.size/5..paragraphs.size*4/5 && it > 0 && kotlin.math.abs(it-target)<paragraphs.size*.23 }
    }
    // Attach small illustrations to the question, even when OCR inserted them mid-sentence.
    val placed = mutableMapOf<Int, MutableList<Illustration>>()
    for ((at, group) in slots) for (visual in group) {
        val start = starts.lastOrNull { it < at } ?: at
        // A table can supply all the options for the following multiple-choice question.
        val next = starts.firstOrNull { it >= at && it-at <= 9 }
        val end = next?.let { n -> starts.firstOrNull { it > n } ?: paragraphs.size }
        val option = Regex("""^\s*[A-D][.、．]""")
        val follows = visual.table && next != null && end != null &&
            paragraphs.subList(start, next).count { option.containsMatchIn(it) } >= 2 &&
            paragraphs.subList(next, end).none { option.containsMatchIn(it) } &&
            paragraphs[next].contains(Regex("表中|下表|解释|陈述|对应关系"))
        val anchor = when {
            follows -> checkNotNull(if (visual.beside) next else end)
            !visual.beside -> at
            (start..at).any { slots[it]?.any { v -> !v.beside } == true } -> at
            else -> start
        }
        val position = if (boundary == null) anchor else {
            val lo = if (visual.rightSide) boundary else 0
            val hi = if (visual.rightSide) paragraphs.size else boundary
            val local = starts.filter { it in lo until hi }
            val q = if (follows && next in local) checkNotNull(next) else local.lastOrNull { it < at } ?: local.firstOrNull() ?: lo
            val stop = local.firstOrNull { it > q } ?: hi
            (q until stop).firstOrNull { paragraphs[it].trimStart().matches(Regex("[AＡ][.、．].*")) }
                ?: at.coerceIn(q+1,stop)
        }
        placed.getOrPut(position) { mutableListOf() }.add(visual)
    }
    fun pictures(at: Int, right: Boolean = true): String {
        val group = placed[at]?.filter { at != boundary || it.rightSide == right } ?: return ""
        if (group.isEmpty()) return ""
        if (boundary != null) {
            val scale = minOf(1.0, 332.0 / group.sumOf { it.displayWidth }.coerceAtLeast(1))
            return group.joinToString("", "<section style='display:flex;align-items:center;justify-content:center;margin:5px 0'>", "</section>") {
                "<img data-beside='false' data-table='${it.table}' style='width:${(it.displayWidth*scale).toInt()}px;height:auto' src='data:image/jpeg;base64,${it.jpeg}'>"
            }
        }
        // Scale related diagrams together, keeping their relative sizes.
        val diagrams = group.filter { it.beside && !it.table }
        val combined = diagrams.sumOf { (it.displayWidth / it.aspect).toDouble() }
        val scale = minOf(1.0, 134.0 / (diagrams.maxOfOrNull { it.displayWidth } ?: 1),
            185.0 / combined.coerceAtLeast(1.0))
        return group.joinToString("") { visual ->
            val width = when {
                !visual.beside -> minOf(visual.displayWidth, (900 * visual.aspect).toInt())
                visual.table -> visual.displayWidth
                else -> (visual.displayWidth * scale).toInt()
            }.coerceAtLeast(1)
            val style = "width:${width}px;height:auto;" + if (visual.beside)
                "float:right;clear:right;margin:4px 0 6px 12px"
            else "clear:both;margin:10px auto"
            "<img data-beside='${visual.beside}' data-table='${visual.table}' style='display:block;object-fit:contain;$style' src='data:image/jpeg;base64,${visual.jpeg}'>"
        }
    }
    val body = buildString {
        if (boundary != null) append("<article>")
        paragraphs.forEachIndexed { i,line ->
            if (i == boundary) {
                append(pictures(i, false))
                append("</article><article>")
            }
            val content = Formula.spans(line).joinToString("") {
                if (it.latex == null) TextUtils.htmlEncode(it.source)
                else "<span class='eq' data-d='${it.display}'>" + TextUtils.htmlEncode(it.latex) + "</span>"
            }
            if (i in starts) append("<section style='clear:both;height:${if(i==0 || i==boundary) 0 else if(boundary!=null) 14 else 42}px'></section>")
            append(pictures(i))
            append("<div>$content</div>")
        }
        append(pictures(paragraphs.size))
        if (boundary != null) append("</article>") else append("<section style='clear:both'></section>")
    }
    val html = """<!doctype html><meta name="viewport" content="width=800">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'self' 'unsafe-inline'; font-src 'self'; script-src 'self'">
        <link rel="stylesheet" href="katex.min.css"><style>
        body{margin:0;background:white;color:#111;font:18px/1.6 serif}
        main{width:704px;padding:48px;overflow-wrap:anywhere;white-space:pre-wrap}
        ${if (boundary != null) "main{display:grid;grid-template-columns:342px 342px;gap:20px;font:15px/1.45 serif}article>div{padding-bottom:2px}" else ""}
        main>div{padding-bottom:6px}main>div{display:flow-root}
        .katex-display{margin:4px 0}.katex{font-size:1.05em}
        </style><body><main>$body</main><script src="katex.min.js"></script><script src="render.js"></script></body>"""
    val (bitmap, rows) = withContext(Dispatchers.Main) {
        val loaded = CompletableDeferred<Unit>()
        val web = WebView(context)
        try {
            web.settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
                javaScriptEnabled = true
                textZoom = 100
            }
            web.setInitialScale(200)
            web.layout(0, 0, 1600, 2200)
            web.webViewClient = object : WebViewClient() {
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

                override fun onPageFinished(view: WebView, url: String) { loaded.complete(Unit) }
            }
            web.loadUrl("https://math.invalid/index.html")
            withTimeoutOrNull(15000L) { loaded.await() } ?: error("Local layout load failed")
            suspend fun evaluate(js: String): String {
                val reply = CompletableDeferred<String>()
                web.evaluateJavascript(js) { reply.complete(it) }
                return withTimeoutOrNull(5000L) { reply.await() } ?: error("Layout timeout")
            }
            val metrics = withTimeoutOrNull(10000L) {
                var value = "null"
                while (value == "null") {
                    delay(100)
                    value = evaluate("""(function(){
                        const m=document.querySelector('main');
                        if(!m || typeof katex==='undefined' || document.fonts.status!=='loaded')return null;
                        const imgs=Array.from(m.querySelectorAll('img'));
                        if(imgs.some(i=>!i.complete || !i.naturalWidth))return null;
                        return [m.scrollWidth,m.offsetHeight,imgs.map(i=>[i.offsetLeft,i.offsetTop,i.width,i.height,i.dataset.table==='true',i.dataset.beside==='true']),
                                ...Array.from(m.querySelectorAll(':scope > div,article > div'),d=>[d.offsetTop,d.offsetHeight,d.offsetLeft,d.offsetWidth])];
                    })()""")
                }
                JSONArray(value)
            } ?: error("Missing formula assets")
            val width = metrics.getInt(0).coerceAtLeast(800)
            val height = metrics.getInt(1).coerceAtLeast(1132)
            require(width <= 4000 && height <= 16000 && metrics.length()==paragraphs.size+3)
            web.layout(0,0,width*2,height*2)
            delay(200)
            val picture = web.capturePicture()
            check(picture.width > 0 && picture.height > 0)
            val scale = minOf(1600f/width, 6400f/height)
            val page = Bitmap.createBitmap((width*scale).toInt(), (height*scale).toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(page)
            canvas.drawColor(android.graphics.Color.WHITE)
            canvas.scale(scale/2,scale/2)
            picture.draw(canvas)
            val boxes = JSONArray()
            paragraphs.forEachIndexed { index, line ->
                val box = metrics.getJSONArray(index+3)
                val top = box.getDouble(0)
                boxes.put(JSONArray().put(line).put(box.getDouble(2)/width).put(top/height)
                    .put((box.getDouble(2)+box.getDouble(3))/width).put(((top+box.getDouble(1))/height).coerceAtMost(1.0)).put(1.0))
            }
            val positions = metrics.getJSONArray(2)
            check(positions.length()==visuals.size)
            for (i in visuals.indices) {
                val p = positions.getJSONArray(i)
                val x = p.getDouble(0)
                val y = p.getDouble(1)
                val box = JSONArray().put(x/width).put(y/height)
                    .put((x+p.getDouble(2))/width).put((y+p.getDouble(3))/height)
                figures.put(JSONObject().put("box",box).put("table",p.getBoolean(4)).put("beside",p.getBoolean(5)))
            }
            page to boxes
        } finally { web.destroy() }
    }
    try {
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output))
    } finally { bitmap.recycle() }
    return JSONObject().put("version",1).put("turn",0).put("text",text)
        .put("twoColumns",boundary != null).put("rows",rows).put("figures",figures).put("engine","local-vl-layout")
}
