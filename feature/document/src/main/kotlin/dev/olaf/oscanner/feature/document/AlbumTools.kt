package dev.olaf.oscanner.feature.document

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import dev.olaf.oscanner.core.data.LongTarget
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.olaf.oscanner.core.data.PageCut
import dev.olaf.oscanner.core.design.rememberPageImage
import dev.olaf.oscanner.core.model.Page
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AlbumTools(vm: DocumentViewModel, pages: List<Page>, initial: Int, enabled: Boolean, startProcessing: Boolean, startLong: Boolean, handled: () -> Unit, onRebuild: (Set<Long>) -> Unit) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(startProcessing) }
    TextButton(onClick = { open = true }, enabled = enabled && pages.isNotEmpty()) {
        Text(stringResource(R.string.album_tools))
    }
    if ((!open && !startLong) || pages.isEmpty()) return
    val folder = stringResource(R.string.album_folder)
    val selected = remember { mutableStateListOf<Long>() }
    val cuts = remember { mutableStateListOf<PageCut>() }
    val proposals = remember { mutableStateMapOf<String, MutableList<PageCut>>() }
    var index by remember { mutableIntStateOf(initial) }
    var cropping by remember { mutableStateOf(false) }
    val scope = pages.filter { selected.isEmpty() || it.id in selected }
    val ids = scope.map { it.id }.toSet()
    val page = scope.getOrNull(index) ?: scope.firstOrNull() ?: return
    var detecting by remember { mutableStateOf(false) }
    var grouping by remember { mutableStateOf(false) }
    LaunchedEffect(startLong) {
        if (startLong) { open=true; grouping=true; handled() }
    }
    val groups = remember { mutableStateListOf<List<Long>>() }
    var active by remember { mutableIntStateOf(0) }
    val batch = groups.toList().ifEmpty { listOf(scope.map { it.id }) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (grouping) vm.longGroups(batch,LongTarget.Gallery) else vm.saveImages(ids)
            open = false
        }
    }
    fun gallery() {
        if (android.os.Build.VERSION.SDK_INT < 29) request.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else {
            if (grouping) vm.longGroups(batch,LongTarget.Gallery) else vm.saveImages(ids)
            open = false
        }
    }
    fun back() {
        when {
            grouping -> grouping = false
            cropping -> { detecting=false; cropping = false }
            else -> open = false
        }
    }
    Dialog(onDismissRequest = { back() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 36.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { back() }) {
                        Text(stringResource(R.string.album_back))
                    }
                    Text(stringResource(if (cropping) R.string.album_crop else if (grouping) R.string.album_join else R.string.album_tools),
                        Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (!cropping && !grouping) TextButton(onClick = {
                        if (selected.size == pages.size) selected.clear()
                        else { selected.clear(); selected.addAll(pages.map { it.id }) }
                    }) { Text(stringResource(if (selected.size == pages.size) R.string.album_none else R.string.album_all)) }
                }
                if (grouping) {
                    Text(stringResource(R.string.album_flow),style=MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        groups.forEachIndexed { i,_ ->
                            FilterChip(active==i,{active=i},{Text(stringResource(R.string.album_group,i+1))})
                        }
                    }
                    AlbumGrid(scope, groups = groups, tap = { id ->
                        val i = groups.indexOfFirst { id in it }
                        if (i >= 0) {
                            groups[i] = groups[i]-id
                            if (groups[i].isEmpty()) {
                                groups.removeAt(i)
                                active = (if (active>i) active-1 else active).coerceIn(0,groups.lastIndex.coerceAtLeast(0))
                            }
                        } else if (groups.isEmpty()) groups.add(listOf(id))
                        else groups[active] = groups[active]+id
                    }, hold = { id ->
                        if (groups.none { id in it }) {
                            groups.add(listOf(id))
                            active = groups.lastIndex
                        }
                    })
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        Button({vm.longGroups(batch,LongTarget.Album);open=false},Modifier.weight(1f),contentPadding=PaddingValues(4.dp)){Text(stringResource(R.string.album_target))}
                        Button({gallery()},Modifier.weight(1f),contentPadding=PaddingValues(4.dp)){Text(stringResource(R.string.album_gallery))}
                        Button({vm.longGroups(batch,LongTarget.Pdf);open=false},Modifier.weight(1f),contentPadding=PaddingValues(4.dp)){Text("PDF")}
                    }
                } else if (!cropping) {
                    val word = scope.all { it.rebuilt }
                    Text(if(selected.isEmpty()) stringResource(R.string.album_scope) else stringResource(R.string.album_count, selected.size, pages.size))
                    Text(stringResource(R.string.album_drag),style=MaterialTheme.typography.bodySmall)
                    AlbumGrid(pages,selected.toSet(),tap={ id ->
                        if(!selected.remove(id)) selected.add(id)
                    }, move={from,to -> if(enabled) vm.reorder(from,to)})
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        TextButton({ open=false; vm.repair(ids,false) },enabled=enabled) {
                            Text(stringResource(R.string.smart_flatten))
                        }
                        TextButton({ open=false; vm.repair(ids,true) },enabled=enabled) {
                            Text(stringResource(R.string.force_flatten))
                        }
                    }
                    if (!word) Text(stringResource(R.string.album_word_hint),style=MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        Tool(stringResource(R.string.album_ai),enabled) { open=false;onRebuild(ids) }
                        Tool(stringResource(R.string.album_crop).substringBefore(" ·"),enabled) {
                            cuts.clear();proposals.clear()
                            index = scope.indexOf(pages.getOrNull(initial)).coerceAtLeast(0)
                            cropping=true
                        }
                        Tool(stringResource(R.string.album_join),enabled) { groups.clear();active=0;grouping=true }
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        Tool(stringResource(R.string.album_images),enabled) { gallery() }
                        Tool("PDF",enabled) { vm.selectedPdf(ids); open=false }
                        Tool("Word",enabled && word) { vm.selectedWord(ids); open=false }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        TextButton({ index-- }, enabled = !detecting && index > 0) { Text(stringResource(R.string.album_prev)) }
                        Text("${index + 1} / ${scope.size}")
                        TextButton({ index++ }, enabled = !detecting && index < scope.lastIndex) { Text(stringResource(R.string.album_next)) }
                    }
                    key(page.id, page.renderPath) { CutEditor(vm, page, cuts, proposals,scope.map { it.id }) { detecting = it } }
                    Button({ vm.saveCuts(cuts.toList(), folder); open = false }, Modifier.fillMaxWidth(), enabled = !detecting && cuts.isNotEmpty()) {
                        Text(stringResource(R.string.album_save, cuts.count { c -> !c.continuation || cuts.none(c::linked) }))
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CutEditor(
    vm: DocumentViewModel, page: Page, cuts: MutableList<PageCut>, proposals: MutableMap<String,MutableList<PageCut>>, ids: List<Long>, onDetect: (Boolean) -> Unit,
) {
    val path = page.renderPath
    val suggestions = proposals.getOrPut(path.orEmpty()) { mutableStateListOf() }
    fun all() = proposals.values.flatten()
    val image by rememberPageImage(path, 2200)
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var empty by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<PageCut?>(null) }
    var draft by remember { mutableStateOf<PageCut?>(null) }
    Text(stringResource(if (empty) R.string.album_missing else R.string.album_hint), style = MaterialTheme.typography.bodySmall)
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap == null || path == null) CircularProgressIndicator()
        else Image(bitmap, null, Modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height)
            .pointerInput(path) {
                detectTapGestures { p ->
                    val x = p.x / size.width
                    val y = p.y / size.height
                    fun hits(c: PageCut) = c.render == path && x in c.left..c.right && y in c.top..c.bottom
                    val hit = cuts.lastOrNull(::hits)
                    if (hit != null) {
                        cuts.remove(hit)
                        cuts.removeAll(hit::linked)
                    } else suggestions.firstOrNull(::hits)?.let { box ->
                        cuts.add(box)
                        all().firstOrNull(box::linked)?.let { if (it !in cuts) cuts.add(it) }
                    }
                }
            }
            .pointerInput(path) {
                var start = Offset.Zero
                var corner = 0
                detectDragGestures(
                    onDragStart = { pos ->
                        start = pos
                        val radius = 22.dp.toPx()
                        val handles = cuts.filter { it.render == path }.flatMap { cut ->
                            listOf(
                                Triple(cut, 1, Offset(cut.left * size.width, cut.top * size.height)),
                                Triple(cut, 2, Offset(cut.right * size.width, cut.bottom * size.height)),
                            )
                        }
                        val handle = handles.minByOrNull { (it.third - pos).getDistance() }
                            ?.takeIf { (it.third - pos).getDistance() <= radius }
                        corner = handle?.second ?: 0
                        editing = handle?.first ?: cuts.lastOrNull {
                            it.render == path && pos.x / size.width in it.left..it.right &&
                                pos.y / size.height in it.top..it.bottom
                        }
                    },
                    onDragCancel = { draft = null; editing = null },
                    onDragEnd = {
                        val old = editing
                        draft?.let { next ->
                            if (old != null) {
                                val i = cuts.indexOf(old)
                                if (i >= 0) cuts[i] = next
                                val j = suggestions.indexOf(old)
                                if (j >= 0) suggestions[j] = next
                            } else if (next !in cuts) cuts.add(next)
                        }
                        draft = null
                        editing = null
                    },
                ) { change, _ ->
                    change.consume()
                    val delta = change.position - start
                    val dx = delta.x / size.width
                    val dy = delta.y / size.height
                    val original = editing
                    if (original != null) {
                        draft = adjustCut(original, corner, dx, dy)
                    } else {
                        val end = change.position
                        val x = (minOf(start.x, end.x) / size.width).coerceIn(0f, 1f)
                        val y = (minOf(start.y, end.y) / size.height).coerceIn(0f, 1f)
                        val r = (maxOf(start.x, end.x) / size.width).coerceIn(0f, 1f)
                        val b = (maxOf(start.y, end.y) / size.height).coerceIn(0f, 1f)
                        draft = if (r - x > 0.02f && b - y > 0.01f)
                            PageCut(page.id, path, x, y, r, b, suggestions.firstOrNull()?.turn ?: 0) else null
                    }
                }
            }
            .drawWithContent {
                drawContent()
                fun frame(c: PageCut, active: Boolean) {
                    val a = Offset(c.left * size.width, c.top * size.height)
                    val extent = Size((c.right - c.left) * size.width, (c.bottom - c.top) * size.height)
                    val tint = if (active) Color(0xff007765) else Color(0xff315cde)
                    if (active) drawRect(tint.copy(alpha = 0.18f), a, extent)
                    drawRect(tint, a, extent, style = Stroke(2.dp.toPx()))
                    if (active) {
                        for (center in listOf(a, a + Offset(extent.width, extent.height))) {
                            drawCircle(Color.White, 7.dp.toPx(), center)
                            drawCircle(tint, 5.dp.toPx(), center)
                        }
                    }
                    c.number?.let { number ->
                        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                        paint.textSize = 10.dp.toPx()
                        paint.isFakeBoldText = true
                        val label = number.toString() + if (c.continuation) "+" else ""
                        val width = paint.measureText(label) + 4.dp.toPx()
                        val height = 13.dp.toPx()
                        if (extent.width > width && extent.height > height) {
                            val center = Offset(a.x + width / 2, a.y + extent.height / 2)
                            drawRect(tint, Offset(a.x, center.y - height / 2), Size(width, height))
                            paint.color = android.graphics.Color.WHITE
                            drawContext.canvas.nativeCanvas.drawText(label, a.x + 2.dp.toPx(), center.y + 4.dp.toPx(), paint)
                        }
                    }
                }
                suggestions.filterNot { it in cuts }.forEach { frame(it, false) }
                cuts.filter { it.render == path && (it != editing || draft == null) }.forEach { frame(it, true) }
                draft?.let { frame(it, true) }
            })
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        if (loading) CircularProgressIndicator(Modifier.size(24.dp))
        else TextButton({
            loading = true
            onDetect(true)
            scope.launch {
                try {
                    val detected = vm.suggestAlbum(ids)
                    proposals.values.forEach { it.clear() }
                    detected.forEach { box ->
                        val existing = cuts.firstOrNull { it.render == box.render && it.number == box.number &&
                            it.continuation == box.continuation && box.number != null }
                        proposals.getOrPut(box.render) { mutableStateListOf() }.add(existing ?: box)
                    }
                    empty = suggestions.isEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    empty = true
                } finally { loading = false; onDetect(false) }
            }
        }, enabled = path != null) { Text(stringResource(R.string.album_batch)) }
        TextButton({ cuts.addAll(all().filterNot { it in cuts }) }, enabled = all().isNotEmpty()) {
            Text(stringResource(R.string.album_all))
        }
        TextButton({ val removed = cuts.filter { it.pageId == page.id }; cuts.removeAll { c -> c in removed || removed.any(c::linked) } }) { Text(stringResource(R.string.album_reset)) }
    }
}

@Composable
private fun RowScope.Tool(label: String, enabled: Boolean, action: () -> Unit) {
    FilledTonalButton(action,Modifier.weight(1f),enabled=enabled,contentPadding=PaddingValues(4.dp)) {
        Text(label,maxLines=1,style=MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun ColumnScope.AlbumGrid(
    pages: List<Page>, selection: Set<Long> = emptySet(), groups: List<List<Long>> = emptyList(),
    tap: (Long)->Unit, hold: ((Long)->Unit)? = null, move: ((Int,Int)->Unit)? = null
) {
    val grid = rememberLazyGridState()
    var from by remember { mutableIntStateOf(-1) }
    var to by remember { mutableIntStateOf(-1) }
    val onMove by rememberUpdatedState(move)
    val drag = if(move==null) Modifier else Modifier.pointerInput(pages.map { it.id }) {
        var pos = Offset.Zero
        fun hit() = grid.layoutInfo.visibleItemsInfo.firstOrNull {
            pos.x >= it.offset.x && pos.x < it.offset.x+it.size.width &&
                pos.y >= it.offset.y && pos.y < it.offset.y+it.size.height
        }?.index ?: -1
        detectDragGesturesAfterLongPress(
            onDragStart={pos=it;from=hit();to=from},
            onDragCancel={from=-1;to=-1},
            onDragEnd={
                if(from>=0 && to>=0 && to!=from) onMove?.invoke(from,to)
                from=-1;to=-1
            }
        ) { change,delta -> change.consume();pos+=delta;to=hit() }
    }
    LazyVerticalGrid(GridCells.Adaptive(98.dp),Modifier.weight(1f).then(drag),state=grid) {
        itemsIndexed(pages,key={_,p->p.id}) { i,p ->
            val image by rememberPageImage(p.thumbPath ?: p.renderPath,350)
            val group = groups.indexOfFirst { p.id in it }
            val chosen = p.id in selection || group>=0 || i==to
            val action = if(hold==null) Modifier.clickable { tap(p.id) }
                else Modifier.pointerInput(p.id) { detectTapGestures(onLongPress={hold(p.id)},onTap={tap(p.id)}) }
            Box(Modifier.padding(4.dp).aspectRatio(.72f).background(
                if(chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                MaterialTheme.shapes.medium).then(action)) {
                image?.let { Image(it,null,Modifier.fillMaxSize().padding(9.dp)) }
                Surface(color=if(chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,shape=MaterialTheme.shapes.small) {
                    val label = when {
                        group>=0 -> "${group+1} · ${groups[group].indexOf(p.id)+1}"
                        i==to && from>=0 -> "${from+1} → ${to+1}"
                        else -> (if(chosen) "✓ " else "")+(i+1)
                    }
                    Text(label,Modifier.padding(5.dp))
                }
            }
        }
    }
}
