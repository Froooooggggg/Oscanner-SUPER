package dev.olaf.oscanner.feature.document

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cancel
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.ViewDay
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Portrait
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.Rectangle
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.olaf.oscanner.core.data.PageStore
import dev.olaf.oscanner.core.design.Dock
import dev.olaf.oscanner.core.design.DockAction
import dev.olaf.oscanner.core.design.SheetAction
import dev.olaf.oscanner.core.design.StatusChip
import dev.olaf.oscanner.core.design.WorkChip
import dev.olaf.oscanner.core.data.PageWork
import dev.olaf.oscanner.core.design.printPdf
import dev.olaf.oscanner.core.design.rememberPageImage
import dev.olaf.oscanner.core.design.share
import dev.olaf.oscanner.core.model.Folder
import dev.olaf.oscanner.core.model.Page
import dev.olaf.oscanner.core.model.ProcessingState

private enum class Sheet { Edit, Share, Document }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentRoute(
    viewModel: DocumentViewModel,
    onBack: () -> Unit,
    onEdit: (documentId: Long, page: Int, look: Boolean) -> Unit,
    onText: (documentId: Long, page: Int) -> Unit,
    onScanMore: (documentId: Long) -> Unit,
    onArrange: (documentId: Long) -> Unit,
    onMarkup: (documentId: Long, page: Int) -> Unit,
    onCleanup: (documentId: Long, page: Int) -> Unit,
    onRedact: (documentId: Long, page: Int) -> Unit,
    onTrashed: (documentId: Long) -> Unit,
    onOpenDocument: (documentId: Long) -> Unit = {},
    startProcessing: Boolean = false,
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    val idlePrefs = remember { context.getSharedPreferences("vl",0) }
    var minutes by remember { mutableStateOf(idlePrefs.getInt("minutes",5)) }
    var local by rememberSaveable { mutableStateOf(true) }
    var profile by remember { mutableStateOf("") }
    var localReady by remember { mutableStateOf(false) }
    var computer by remember { mutableStateOf<Pair<String, String>?>(null) }
    var directRegions by rememberSaveable { mutableStateOf(false) }
    var originalInput by rememberSaveable { mutableStateOf(true) }
    var confirmRebuild by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var moving by rememberSaveable { mutableStateOf(false) }
    var protecting by rememberSaveable { mutableStateOf(false) }
    // The page whose deletion is being confirmed.
    var deletingPage by rememberSaveable { mutableStateOf<Int?>(null) }
    // The page an ID photo is being made from, while its options are asked.
    var idPhotoPage by rememberSaveable { mutableStateOf<Int?>(null) }
    var details by rememberSaveable { mutableStateOf(false) }
    // The PDF being offered to a computer, with the document's title, while that dialog is open.
    var sending by remember { mutableStateOf<Pair<java.io.File, String>?>(null) }

    val savedText = stringResource(R.string.document_saved)
    val failedText = stringResource(R.string.document_failed)
    val printUnavailable = stringResource(R.string.document_print_unavailable)
    val noAppText = stringResource(R.string.document_no_share_app)
    val noFaceText = stringResource(R.string.document_id_photo_no_face)
    val noQuestionsText = stringResource(R.string.document_split_questions_none)
    val currentOnTrashed by rememberUpdatedState(onTrashed)
    LaunchedEffect(viewModel) {
        viewModel.eventFlow.collect { event ->
            when (event) {
                is DocumentEvent.SharePdf -> if (!context.share(listOf(event.file), "application/pdf")) snackbar.showSnackbar(noAppText)
                is DocumentEvent.ShareImages -> if (!context.share(event.files, "image/jpeg")) snackbar.showSnackbar(noAppText)
                is DocumentEvent.ShareFile -> if (!context.share(listOf(event.file), event.mime)) snackbar.showSnackbar(noAppText)
                is DocumentEvent.Print -> if (!context.printPdf(event.file, event.title)) {
                    snackbar.showSnackbar(printUnavailable)
                }
                is DocumentEvent.SendToComputer -> sending = event.file to event.title
                DocumentEvent.Saved -> snackbar.showSnackbar(savedText)
                DocumentEvent.Failed -> snackbar.showSnackbar(failedText)
                DocumentEvent.NoFace -> snackbar.showSnackbar(noFaceText)
                DocumentEvent.NoQuestions -> snackbar.showSnackbar(noQuestionsText)
                is DocumentEvent.Open -> onOpenDocument(event.documentId)
                is DocumentEvent.Trashed -> currentOnTrashed(event.documentId)
            }
        }
    }

    val wordLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
    ) { uri ->
        uri?.let { viewModel.saveWordTo(it) { target -> context.contentResolver.openOutputStream(target, "wt") } }
    }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { viewModel.savePdfTo(it) { target -> context.contentResolver.openOutputStream(target, "wt") } }
    }
    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        viewModel.importPages(uris)
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.importPages(uris)
    }

    val document = state.document
    if (document == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        // Deleted forever from elsewhere, or a stale link.
        if (!state.loading) LaunchedEffect(Unit) { onBack() }
        return
    }
    val questionsTitle = stringResource(R.string.document_questions_title, document.title)
    val wrongTitle = stringResource(R.string.document_wrong_title, document.title)

    val pagerState = rememberPagerState { state.pages.size }
    var startLong by remember { mutableStateOf(false) }
    val stage by remember(document.id) {
        dev.olaf.oscanner.core.data.BackgroundJobs.observe(context, document.id)
    }.collectAsStateWithLifecycle(initialValue = "")
    var editing by remember(document.id) { mutableStateOf<Map<Long, String?>?>(null) }
    var discardInvalid by remember { mutableStateOf(false) }
    var loadFailed by remember(document.id) { mutableStateOf(false) }
    val draftDir = remember(document.id) { java.io.File(context.filesDir,"docs/"+document.id+"/ignore") }
    var draft by remember(document.id) { mutableStateOf<List<dev.olaf.oscanner.core.data.IgnoreInk>?>(null) }
    LaunchedEffect(document.id) {
        draft = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { dev.olaf.oscanner.core.data.InkDraft.read(draftDir) }.getOrNull()
        }
        loadFailed = draft == null
    }
    var scopeIds by rememberSaveable { mutableStateOf<LongArray?>(null) }
    val scoped = state.pages.filter { scopeIds?.contains(it.id) != false }
    val ids = scoped.map { it.id }.toSet()
    val selectedInk = draft.orEmpty().filter { it.page in ids }
    val paths = scoped.associate { it.id to it.renderPath }
    val validInk = selectedInk.filter { paths[it.page] == it.render }
    val otherInk = draft.orEmpty().filterNot { it.page in ids }
    val staleInk = selectedInk.size != validInk.size
    val canEdit = draft != null && scoped.isNotEmpty() && paths.values.none { it == null } &&
        stage.isEmpty() && state.busy == null
    val canStart = canEdit && !staleInk && (if (local) localReady else computer != null)
    val readyForWord = state.pages.isNotEmpty() && state.pages.all { it.rebuilt }
    LaunchedEffect(paths) {
        if (editing != null && editing != paths) {
            editing = null
            confirmRebuild = true
        }
    }
    if (discardInvalid) AlertDialog(
        onDismissRequest = { discardInvalid = false },
        title = { Text(stringResource(R.string.ink_redraw)) },
        text = { Text(stringResource(R.string.ink_discard_detail)) },
        dismissButton = { TextButton({ discardInvalid = false }) { Text(stringResource(R.string.album_back)) } },
        confirmButton = { TextButton({
            discardInvalid = false
            confirmRebuild = false
            editing = paths
        }, enabled = canEdit) { Text(stringResource(R.string.ink_redraw)) } }
    )
    if (editing == paths && canEdit) IgnoreEditor(scoped,scoped.indexOf(state.pages.getOrNull(pagerState.currentPage)).coerceAtLeast(0),validInk,draftDir,{ editing = null },otherInk) { ink, start ->
        draft = ink
        editing = null
        // The user must see the destination and review the new draft before transmission.
        if (start) confirmRebuild = true
    }
    LaunchedEffect(confirmRebuild) {
        computer = null
        if (confirmRebuild) {
            computer = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                viewModel.pairedComputer()
            }
            profile = viewModel.profile()
            localReady = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { viewModel.localReady() }
        }
    }
    if (confirmRebuild) AlertDialog(
        onDismissRequest = { confirmRebuild = false },
        title = { Text(stringResource(R.string.rebuild_all)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row {
                    androidx.compose.material3.FilterChip(local, { local = true },
                        { Text(stringResource(R.string.local_q8)) }, enabled = localReady)
                    androidx.compose.material3.FilterChip(!local, { local = false },
                        { Text(stringResource(R.string.lan_pc)) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(originalInput, { originalInput = it })
                    Text(stringResource(R.string.rebuild_original),style=MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(if (local) R.string.local_detail else R.string.pc_detail))
                if (local && localReady) Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(directRegions, { directRegions = it })
                    Text(stringResource(R.string.direct_regions), style = MaterialTheme.typography.bodySmall)
                }
                if (!local) Text(computer?.first ?: stringResource(R.string.pair_pc))
                if (local) TextButton({
                    val choices = viewModel.profiles()
                    if (choices.isNotEmpty()) {
                        profile = choices[(choices.indexOf(profile)+1)%choices.size]
                        viewModel.selectProfile(profile)
                    }
                }) { Text(stringResource(R.string.vl_profile,profile)) }
                if (local) TextButton({
                    minutes = when (minutes) { 1 -> 5; 5 -> 10; 10 -> 30; else -> 1 }
                    idlePrefs.edit().putInt("minutes",minutes).apply()
                }) { Text(stringResource(R.string.idle_time,minutes)) }
                if (!localReady) Text(stringResource(R.string.q8_missing))
                if (validInk.isNotEmpty()) Text(stringResource(R.string.ink_active))
                if (loadFailed) Text(stringResource(R.string.ink_load_failed))
                else if (staleInk) Text(stringResource(R.string.ink_changed))
                if (stage.isNotEmpty()) Text(stage)
                TextButton({
                    if (staleInk) discardInvalid = true else {
                        confirmRebuild = false
                        editing = paths
                    }
                }, enabled = canEdit) {
                    Text(stringResource(if (staleInk) R.string.ink_redraw else R.string.ignore_title))
                }
            }
        },
        confirmButton = { TextButton({ confirmRebuild = false; viewModel.rebuild(local, computer, validInk, scoped.associate { it.id to it.revision }, originalInput, local && directRegions); directRegions = false }, enabled = canStart) { Text(stringResource(R.string.rebuild_count,scoped.size)) } },
        dismissButton = { TextButton({ confirmRebuild = false; onText(document.id, pagerState.currentPage) }) { Text(stringResource(R.string.pair_pc)) } },
    )
    val colors = MaterialTheme.colorScheme

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.document_back))
                }
                Column(Modifier.weight(1f)) {
                    // The name itself is the rename button; the pencil says so.
                    Row(
                        Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClickLabel = stringResource(R.string.document_rename)) { renaming = true }
                            .padding(end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            document.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Rounded.Edit, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                    val size = Formatter.formatShortFileSize(context, document.sizeBytes)
                    val pages = pluralStringResource(dev.olaf.oscanner.core.design.R.plurals.design_pages, document.pageCount, document.pageCount)
                    Text("$pages · $size", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                AlbumTools(viewModel, state.pages, pagerState.currentPage, state.busy == null && stage.isEmpty(), startProcessing, startLong, { startLong = false }) { scopeIds = it.toLongArray(); confirmRebuild = true }
                if (document.state != ProcessingState.Idle) {
                    StatusChip(document.state, Modifier.padding(end = 8.dp))
                }
            }

            HorizontalPager(
                state = pagerState,
                key = { state.pages[it].id },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
                pageSpacing = 16.dp,
            ) { index ->
                PageView(
                    state.pages[index],
                    work = state.working[state.pages[index].id],
                    onDelete = if (state.pages.size > 1) ({ deletingPage = index }) else null,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (readyForWord) {
                TextButton(
                    onClick = { wordLauncher.launch(document.title + ".docx") },
                    enabled = state.busy == null,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Icon(Icons.Rounded.SaveAlt, null)
                    Text(stringResource(R.string.download_docx))
                }
            }
            // Under the page, not on it: a question's number is at its top.
            val wrong = state.pages.getOrNull(pagerState.currentPage)?.wrong == true
            if (state.pages.size > 1 || wrong) {
                Row(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.pages.size > 1) {
                        Text(
                            stringResource(R.string.document_page_of, pagerState.currentPage + 1, state.pages.size),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (wrong) WrongBadge()
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (stage.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    BusyLine(Busy.Rebuilding, stage)
                    if (stage != "保存中") TextButton({ dev.olaf.oscanner.core.data.BackgroundJobs.cancel(context,document.id) }) { Text("停止重建") }
                }
                else state.busy?.let { BusyLine(it, "") }
                Dock(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                    // One button per kind of thing you do with a document: change it, send it out,
                    // read its words, or look after the document itself.
                    DockAction(Icons.Rounded.Edit, stringResource(R.string.document_edit), { sheet = Sheet.Edit })
                    DockAction(Icons.Rounded.AutoAwesome, stringResource(R.string.album_ai), { scopeIds = null; confirmRebuild = true })
                    DockAction(Icons.Rounded.Info, stringResource(R.string.document_info), { sheet = Sheet.Document })
                    DockAction(Icons.Rounded.Share, stringResource(R.string.document_share), { sheet = Sheet.Share })
                }
            }
        }
        SnackbarHost(
            snackbar,
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 104.dp),
        )
    }

    sheet?.let { open ->
        ModalBottomSheet(
            onDismissRequest = { sheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceContainer,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                fun act(block: () -> Unit) = {
                    sheet = null
                    block()
                }
                when (open) {
                    Sheet.Edit -> {
                        SheetAction(Icons.Rounded.TextSnippet,stringResource(R.string.document_text),stringResource(R.string.album_text),act {
                            if (state.pages.getOrNull(pagerState.currentPage)?.rebuilt == true)
                                onText(document.id,pagerState.currentPage)
                            else { scopeIds = null; confirmRebuild = true }
                        })
                        SheetSection(stringResource(R.string.document_section_this_page))
                        SheetAction(Icons.Rounded.Crop, stringResource(R.string.document_crop), stringResource(R.string.document_crop_description), act { onEdit(document.id, pagerState.currentPage, false) })
                        SheetAction(Icons.Rounded.AutoAwesome, stringResource(R.string.document_look), stringResource(R.string.document_look_description), act { onEdit(document.id, pagerState.currentPage, true) })
                        SheetAction(Icons.Rounded.CleaningServices, stringResource(R.string.document_cleanup), stringResource(R.string.document_cleanup_description), act { onCleanup(document.id, pagerState.currentPage) })
                        SheetAction(Icons.Rounded.Draw, stringResource(R.string.document_markup), stringResource(R.string.document_markup_description), act { onMarkup(document.id, pagerState.currentPage) })
                        SheetAction(Icons.Rounded.Rectangle, stringResource(R.string.document_redact), stringResource(R.string.document_redact_description), act { onRedact(document.id, pagerState.currentPage) })
                        state.pages.getOrNull(pagerState.currentPage)?.let { page ->
                            if (page.wrong) {
                                SheetAction(Icons.Rounded.CheckCircle, stringResource(R.string.document_mark_right), stringResource(R.string.document_mark_right_description), act { viewModel.markWrong(page.id, false) })
                            } else {
                                SheetAction(Icons.Rounded.Cancel, stringResource(R.string.document_mark_wrong), stringResource(R.string.document_mark_wrong_description), act { viewModel.markWrong(page.id, true) })
                            }
                        }
                        SheetSection(stringResource(R.string.document_section_pages))
                        SheetAction(Icons.Rounded.AutoAwesome, stringResource(R.string.rebuild_all), stringResource(R.string.rebuild_detail), act { scopeIds = null; confirmRebuild = true })
                        SheetAction(Icons.Rounded.GridView, stringResource(R.string.document_arrange), stringResource(R.string.document_arrange_description), act { onArrange(document.id) })
                        SheetAction(Icons.Rounded.Quiz, stringResource(R.string.document_split_questions), stringResource(R.string.document_split_questions_description), act { viewModel.splitQuestions(questionsTitle) })
                        val wrong = state.pages.count { it.wrong }
                        if (wrong > 0) {
                            SheetAction(
                                Icons.Rounded.Replay,
                                stringResource(R.string.document_practise_wrong),
                                pluralStringResource(R.plurals.document_practise_wrong_description, wrong, wrong),
                                act { viewModel.practiseWrong(wrongTitle) },
                            )
                        }
                        SheetAction(Icons.Rounded.DocumentScanner, stringResource(R.string.document_scan_more), stringResource(R.string.document_scan_more_description), act { onScanMore(document.id) })
                        SheetAction(
                            Icons.Rounded.AddPhotoAlternate,
                            stringResource(R.string.document_import_more),
                            stringResource(R.string.document_import_more_description),
                            act { pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        )
                        SheetAction(
                            Icons.Rounded.FileOpen,
                            stringResource(R.string.document_import_files),
                            stringResource(R.string.document_import_files_description),
                            act { fileLauncher.launch(PageStore.IMPORTABLE) },
                        )
                    }
                    Sheet.Share -> {
                        SheetSection(stringResource(R.string.document_section_send))
                        SheetAction(Icons.Rounded.PictureAsPdf, stringResource(R.string.document_share_pdf), stringResource(R.string.document_share_pdf_description), act { viewModel.sharePdf() })
                        SheetAction(Icons.Rounded.Compress, stringResource(R.string.document_share_small_pdf), stringResource(R.string.document_share_small_pdf_description), act(viewModel::shareSmallPdf))
                        SheetAction(Icons.Rounded.Lock, stringResource(R.string.document_share_protected), stringResource(R.string.document_share_protected_description), act { protecting = true })
                        SheetAction(Icons.Rounded.Image, stringResource(R.string.document_share_images), stringResource(R.string.document_share_images_description), act(viewModel::shareImages))
                        if (document.pageCount > 1) {
                            SheetAction(Icons.Rounded.ViewDay, stringResource(R.string.document_share_long), stringResource(R.string.document_share_long_description), act { startLong = true })
                        }
                        SheetAction(Icons.Rounded.Slideshow, stringResource(R.string.document_share_slides), stringResource(R.string.document_share_slides_description), act(viewModel::shareSlides))
                        SheetAction(Icons.Rounded.Computer, stringResource(R.string.document_send), stringResource(R.string.document_send_description), act(viewModel::sendToComputer))
                        SheetAction(Icons.Rounded.Portrait, stringResource(R.string.document_id_photo), stringResource(R.string.document_id_photo_description), act { idPhotoPage = pagerState.currentPage }, enabled = state.pages.getOrNull(pagerState.currentPage)?.edits?.redactions?.isEmpty() == true)
                        SheetSection(stringResource(R.string.document_section_export))
                        SheetAction(Icons.Rounded.SaveAlt, stringResource(R.string.download_docx), stringResource(R.string.download_desc), act { wordLauncher.launch(document.title + ".docx") }, enabled=readyForWord)
                        SheetAction(Icons.Rounded.SaveAlt, stringResource(R.string.document_save_pdf), stringResource(R.string.document_save_pdf_description), act { saveLauncher.launch("${document.title}.pdf") })
                        SheetAction(Icons.Rounded.Print, stringResource(R.string.document_print), stringResource(R.string.document_print_description), act(viewModel::print))
                    }
                    Sheet.Document -> {
                        SheetSection(stringResource(R.string.document_section_about))
                        DocumentFacts(document, state.folders.firstOrNull { it.id == document.folderId }?.name)
                        SheetSection(stringResource(R.string.document_section_organize))
                        SheetAction(Icons.Rounded.DriveFileRenameOutline, stringResource(R.string.document_rename), stringResource(R.string.document_rename_description), act { renaming = true })
                        SheetAction(
                            Icons.Rounded.Sell,
                            stringResource(R.string.document_details),
                            detailsSummary(document.tags, document.note) ?: stringResource(R.string.document_details_description),
                            act { details = true },
                        )
                        SheetAction(
                            Icons.Rounded.DriveFileMove,
                            stringResource(R.string.document_move),
                            state.folders.firstOrNull { it.id == document.folderId }?.name ?: stringResource(R.string.document_no_folder),
                            act { moving = true },
                        )
                        SheetAction(Icons.Rounded.DeleteOutline, stringResource(R.string.document_trash), stringResource(R.string.document_trash_description), act(viewModel::moveToTrash))
                    }
                }
            }
        }
    }

    if (renaming) {
        RenameDialog(
            initial = document.title,
            onSave = {
                renaming = false
                viewModel.rename(it)
            },
            onDismiss = { renaming = false },
        )
    }
    if (details) {
        DetailsSheet(
            tags = document.tags,
            note = document.note.orEmpty(),
            allTags = state.allTags,
            onAddTag = viewModel::addTag,
            onRemoveTag = viewModel::removeTag,
            onDismiss = { note ->
                details = false
                if (note.trim() != document.note.orEmpty()) viewModel.setNote(note)
            },
        )
    }
    deletingPage?.let { index ->
        val colors = MaterialTheme.colorScheme
        AlertDialog(
            onDismissRequest = { deletingPage = null },
            containerColor = colors.surfaceContainer,
            title = { Text(stringResource(R.string.document_delete_page_title, index + 1)) },
            text = { Text(stringResource(R.string.document_delete_page_body), color = colors.onSurfaceVariant) },
            confirmButton = {
                TextButton(onClick = {
                    deletingPage = null
                    state.pages.getOrNull(index)?.let { viewModel.deletePage(it.id) }
                }) { Text(stringResource(R.string.document_text_delete), color = colors.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingPage = null }) { Text(stringResource(R.string.document_cancel), color = colors.onSurfaceVariant) }
            },
        )
    }
    idPhotoPage?.let { page ->
        IdPhotoDialog(
            onMake = { size, background ->
                idPhotoPage = null
                viewModel.shareIdPhoto(page, size, background)
            },
            onDismiss = { idPhotoPage = null },
        )
    }
    sending?.let { (file, title) ->
        SendToComputerDialog(file, title, onDismiss = { sending = null })
    }
    if (protecting) {
        PasswordDialog(
            onShare = {
                protecting = false
                viewModel.sharePdf(it)
            },
            onDismiss = { protecting = false },
        )
    }
    if (moving) {
        MoveDialog(
            folders = state.folders,
            currentId = document.folderId,
            onMove = {
                moving = false
                viewModel.moveTo(it)
            },
            onDismiss = { moving = false },
        )
    }
}

@Composable
private fun PageView(page: Page, work: PageWork?, onDelete: (() -> Unit)?, modifier: Modifier = Modifier) {
    // The full render once it exists; until then the small thumbnail or the original photo.
    val before = androidx.compose.runtime.remember(page.originalPath) {
        java.io.File(java.io.File(page.originalPath).parentFile,"before.jpg").takeIf { it.isFile }
    }
    var compare by androidx.compose.runtime.remember(page.id) { mutableStateOf(false) }
    val path = if (compare && before != null && page.edits.redactions.isEmpty()) before.path else page.renderPath ?: page.thumbPath
    val image by rememberPageImage(path, maxSide = 2000)
    Box(modifier, contentAlignment = Alignment.Center) {
        val shown = image
        if (shown == null) {
            CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            // Sized to the page, so the delete button sits on its corner.
            Box {
                Image(shown, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.clip(MaterialTheme.shapes.small))
                if (onDelete != null) {
                    Surface(
                        onClick = onDelete,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.7f),
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        // Half off the page's corner, so even a narrow page keeps its content clear.
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 14.dp, y = (-14).dp)
                            .size(32.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.document_delete_page), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        // Over the foot of the page while it's being redone, so it doesn't look stuck: the page
        // shown is the old one until then.
        val chip = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
        if (before != null && page.edits.redactions.isEmpty()) {
            val report = androidx.compose.runtime.remember(page.id) {
                java.io.File(before.parentFile,"repair.txt").takeIf { it.isFile }?.readText()
            }
            if (report != null) androidx.compose.material3.Surface(
                modifier = Modifier.align(Alignment.TopCenter), shape = MaterialTheme.shapes.small
            ) { Text(report,Modifier.padding(6.dp),style=MaterialTheme.typography.labelMedium) }
            androidx.compose.material3.FilledTonalButton({ compare = !compare },Modifier.align(Alignment.BottomStart)) {
                Text(stringResource(if (compare) R.string.after_repair else R.string.before_repair))
            }
        }
        when {
            work != null -> WorkChip(stringResource(workLabel(work, page)), chip)
            page.renderPath == null -> StatusChip(ProcessingState.Enhancing, chip)
        }
    }
}

/** What's being done to [page], in words. */
internal fun workLabel(work: PageWork, page: Page) = when {
    work == PageWork.CleaningUp || page.edits.removePenInk -> R.string.document_working_handwriting
    else -> R.string.document_working_render
}

/** A small heading that splits a sheet into groups of related actions. */
@Composable
private fun SheetSection(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp).semantics { heading() },
    )
}

/** Plain facts about the document, read-only: pages, size, folder, when it was made and changed. */
@Composable
private fun DocumentFacts(document: dev.olaf.oscanner.core.model.Document, folder: String?) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val dateFormat = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
    val rows = listOf(
        stringResource(R.string.document_fact_pages) to
            pluralStringResource(dev.olaf.oscanner.core.design.R.plurals.design_pages, document.pageCount, document.pageCount),
        stringResource(R.string.document_fact_size) to Formatter.formatShortFileSize(context, document.sizeBytes),
        stringResource(R.string.document_fact_folder) to (folder ?: stringResource(R.string.document_no_folder)),
        stringResource(R.string.document_fact_created) to dateFormat.format(java.util.Date(document.createdAt)),
        stringResource(R.string.document_fact_changed) to dateFormat.format(java.util.Date(document.updatedAt)),
    )
    Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { (label, value) ->
                Row {
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.width(96.dp))
                    Text(value, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                }
            }
        }
    }
}

@Composable
private fun BusyLine(busy: Busy, progress: String) {
    Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(
                when (busy) {
                    Busy.PreparingPdf -> R.string.document_preparing_pdf
                    Busy.PreparingImages -> R.string.document_preparing_images
                    Busy.Saving -> R.string.document_saving
                    Busy.Importing -> R.string.document_importing
                    Busy.Splitting -> R.string.document_splitting
                    Busy.Rebuilding -> R.string.rebuilding
                },
            ) + if (busy == Busy.Rebuilding) " $progress" else "",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RenameDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainer,
        title = { Text(stringResource(R.string.document_rename)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.document_name_hint)) },
                shape = MaterialTheme.shapes.medium,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.onSurfaceVariant,
                    unfocusedBorderColor = colors.outlineVariant,
                    cursorColor = colors.primary,
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.document_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.document_cancel), color = colors.onSurfaceVariant) }
        },
    )
}

@Composable
private fun MoveDialog(folders: List<Folder>, currentId: Long?, onMove: (Long?) -> Unit, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainer,
        title = { Text(stringResource(R.string.document_move)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SheetAction(
                    icon = Icons.Rounded.FolderOff,
                    title = stringResource(R.string.document_no_folder),
                    description = null,
                    onClick = { onMove(null) },
                    trailing = if (currentId == null) ({ CurrentMark() }) else null,
                )
                folders.forEach { folder ->
                    SheetAction(
                        icon = Icons.Rounded.Folder,
                        title = folder.name,
                        description = null,
                        onClick = { onMove(folder.id) },
                        trailing = if (folder.id == currentId) ({ CurrentMark() }) else null,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.document_cancel), color = colors.onSurfaceVariant) }
        },
    )
}

@Composable
private fun CurrentMark() {
    Icon(
        Icons.Rounded.Check,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
