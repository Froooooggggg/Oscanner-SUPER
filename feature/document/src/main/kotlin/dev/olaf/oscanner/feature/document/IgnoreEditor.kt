package dev.olaf.oscanner.feature.document

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.draw.clipToBounds
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.olaf.oscanner.core.data.IgnoreInk
import dev.olaf.oscanner.core.design.rememberPageImage
import dev.olaf.oscanner.core.model.Page

@Composable
internal fun IgnoreEditor(pages: List<Page>, initial: Int, initialInk: List<IgnoreInk>, dir: java.io.File, close: () -> Unit, otherPages: List<IgnoreInk>, submit: (List<IgnoreInk>, Boolean) -> Unit) {
    if (pages.isEmpty()) return
    val strokes = remember { mutableStateListOf<IgnoreInk>().apply { addAll(initialInk) } }
    var index by remember { mutableIntStateOf(initial) }
    var brush by remember { mutableFloatStateOf(.045f) }
    var erase by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun save(start: Boolean) {
        val snapshot = otherPages + strokes.toList()
        busy = true
        scope.launch {
            failed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { dev.olaf.oscanner.core.data.InkDraft.write(dir,snapshot) }.isFailure
            }
            busy = false
            if (!failed) submit(snapshot,start)
        }
    }
    val page = pages[index.coerceIn(pages.indices)]
    val path = page.renderPath
    val current = strokes.filter { it.page == page.id }
    Dialog({ if (!busy) close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(close,enabled=!busy) { Text(stringResource(R.string.album_back)) }
                    Text(stringResource(R.string.ignore_title), Modifier.weight(1f))
                    TextButton({ save(false) },enabled=!busy) { Text(stringResource(R.string.document_ok)) }
                    TextButton({ save(true) }, enabled = !busy) {
                        Text(stringResource(R.string.rebuild_count,pages.size))
                    }
                }
                if (failed) Text(stringResource(R.string.document_failed))
                Text(stringResource(R.string.word_tip), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.ignore_tip), style = MaterialTheme.typography.bodySmall)
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                    key(path,page.id) {
                        var zoom by remember { mutableFloatStateOf(1f) }
                        var pan by remember { mutableStateOf(Offset.Zero) }
                        val image by rememberPageImage(path,2000)
                        val bitmap = image
                        if (bitmap == null || path == null) CircularProgressIndicator()
                        else Image(bitmap,null,Modifier.aspectRatio(bitmap.width.toFloat()/bitmap.height)
                            .pointerInput(path,brush,erase,busy) {
                                if (busy) return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    down.consume()
                                    val points = mutableListOf<Float>()
                                    val center = Offset(size.width/2f,size.height/2f)
                                    val base = strokes.size
                                    fun record(pos: Offset) {
                                        val p = (pos-center-pan)/zoom+center
                                        points.add((p.x/size.width).coerceIn(0f,1f))
                                        points.add((p.y/size.height).coerceIn(0f,1f))
                                        val stroke = IgnoreInk(page.id,path,(if (erase) -brush else brush)/zoom,points.toFloatArray())
                                        if (strokes.size == base) strokes.add(stroke) else strokes[base] = stroke
                                    }
                                    record(down.position)
                                    var multi = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val pressed = event.changes.filter { it.pressed }
                                        if (pressed.isEmpty()) break
                                        if (pressed.size >= 2) {
                                            if (!multi && strokes.size > base) strokes.removeAt(base)
                                            multi = true
                                            val scale = (zoom*event.calculateZoom()).coerceIn(1f,8f)
                                            val focus = event.calculateCentroid(useCurrent=false)-center
                                            val move = focus-(focus-pan)*(scale/zoom)+event.calculatePan()
                                            val limit = center*(scale-1f)
                                            pan = Offset(move.x.coerceIn(-limit.x,limit.x),move.y.coerceIn(-limit.y,limit.y))
                                            zoom = scale
                                        } else if (!multi) record(pressed.first().position)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }.graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                translationX = pan.x
                                translationY = pan.y
                            }.drawWithContent {
                                drawContent()
                                val layer = drawContext.canvas
                                layer.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero,size), androidx.compose.ui.graphics.Paint())
                                for (mark in current) {
                                    val width = kotlin.math.abs(mark.diameter)*size.width
                                    val blend = if (mark.diameter < 0) BlendMode.Clear else BlendMode.SrcOver
                                    val p = mark.points
                                    val color = Color(0xFF8EDBD1)
                                    var last = Offset(p[0]*size.width,p[1]*size.height)
                                    drawCircle(color,width/2,last,blendMode=blend)
                                    for (i in 2 until p.size step 2) {
                                        val next = Offset(p[i]*size.width,p[i+1]*size.height)
                                        drawLine(color,last,next,width,StrokeCap.Round,blendMode=blend)
                                        last = next
                                    }
                                }
                                layer.restore()
                            })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({erase=!erase}) { Text(stringResource(if (erase) R.string.eraser_active else R.string.brush_active)) }
                    Slider(brush,{brush=it},Modifier.weight(1f),valueRange=.012f.. .16f)
                    TextButton({ strokes.remove(current.last()) },enabled=current.isNotEmpty()) { Text(stringResource(R.string.undo_mask)) }
                    TextButton({ strokes.removeAll(current.toSet()) },enabled=current.isNotEmpty()) { Text(stringResource(R.string.clear_mask)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ index-- },enabled=index>0) { Text("◀") }
                    Text("${index+1} / ${pages.size}")
                    TextButton({ index++ },enabled=index<pages.lastIndex) { Text("▶") }
                }
            }
        }
    }
}
