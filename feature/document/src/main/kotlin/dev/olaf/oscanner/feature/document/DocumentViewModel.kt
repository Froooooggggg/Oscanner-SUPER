package dev.olaf.oscanner.feature.document

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.olaf.oscanner.core.model.PdfQuality
import dev.olaf.oscanner.core.data.DocumentRepository
import dev.olaf.oscanner.core.data.FolderRepository
import dev.olaf.oscanner.core.data.PageCut
import dev.olaf.oscanner.core.data.PageStore
import dev.olaf.oscanner.core.data.PageWork
import dev.olaf.oscanner.core.data.TagRepository
import dev.olaf.oscanner.core.model.Document
import dev.olaf.oscanner.core.model.Folder
import dev.olaf.oscanner.core.model.IdBackground
import dev.olaf.oscanner.core.model.IdPhotoSize
import dev.olaf.oscanner.core.model.Page
import dev.olaf.oscanner.core.model.Tag
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class DocumentUiState(
    val loading: Boolean = true,
    val document: Document? = null,
    val pages: List<Page> = emptyList(),
    val folders: List<Folder> = emptyList(),
    /** Every tag in use, offered as suggestions. */
    val allTags: List<Tag> = emptyList(),
    /** Set while a PDF or images are being prepared; the dock shows it in words. */
    val busy: Busy? = null,
    /** Pages (by id) being cleaned up or rendered again in the background. */
    val working: Map<Long, PageWork> = emptyMap(),
)

enum class Busy { PreparingPdf, PreparingImages, Saving, Importing, Splitting, Rebuilding }

private const val TAG = "DocumentViewModel"
private const val PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"

/** Things the screen does with Android APIs once the files are ready. */
sealed interface DocumentEvent {
    data class SharePdf(val file: File) : DocumentEvent
    data class ShareImages(val files: List<File>) : DocumentEvent
    data class ShareFile(val file: File, val mime: String) : DocumentEvent
    data class Print(val file: File, val title: String) : DocumentEvent
    data class SendToComputer(val file: File, val title: String) : DocumentEvent
    data object Saved : DocumentEvent
    data object Failed : DocumentEvent
    data object NoFace : DocumentEvent
    data object NoQuestions : DocumentEvent
    data class Open(val documentId: Long) : DocumentEvent
    data class Trashed(val documentId: Long) : DocumentEvent
}

class DocumentViewModel(
    private val documents: DocumentRepository,
    private val folders: FolderRepository,
    private val tags: TagRepository,
    private val store: PageStore,
    val documentId: Long,
) : ViewModel() {

    private val busy = MutableStateFlow<Busy?>(null)
    private val events = Channel<DocumentEvent>(Channel.BUFFERED)
    val eventFlow: Flow<DocumentEvent> = events.receiveAsFlow()

    val state: StateFlow<DocumentUiState> = combine(
        documents.observeDocument(documentId),
        store.observePages(documentId),
        combine(folders.observeFolders(), tags.observeTags(), ::Pair),
        combine(busy, store.working, ::Pair),
    ) { document, pages, (folderList, tagList), (working, pageWork) ->
        DocumentUiState(
            loading = false,
            document = document,
            pages = pages,
            folders = folderList,
            allTags = tagList,
            busy = working,
            working = pageWork.filterValues { it.documentId == documentId }.mapValues { it.value.work },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DocumentUiState())

    fun profiles() = store.profiles()
    fun profile() = store.profile()
    fun selectProfile(value: String) = store.selectProfile(value)
    fun pairedComputer() = store.pairedComputer()
    fun localReady() = store.localReady()

    fun repair(ids: Set<Long>, force: Boolean) = work(Busy.Rebuilding) {
        store.queueRebuild(documentId, emptyList(),ids,local=true,repair=true,force=force)
        null
    }

    fun rebuild(local: Boolean, computer: Pair<String, String>?, strokes: List<dev.olaf.oscanner.core.data.IgnoreInk>, revisions: Map<Long, Long>, original: Boolean, directRegions: Boolean) = work(Busy.Rebuilding) {
        store.queueRebuild(documentId, strokes,revisions.keys,local,original=original,computer=computer,revisions=revisions,directRegions=directRegions)
        null
    }

    fun sharePdf(password: String? = null) = work(Busy.PreparingPdf) { DocumentEvent.SharePdf(store.exportPdf(documentId, password)) }

    /** A PDF small enough for email or a form's upload limit, whatever the quality setting. */
    fun shareSmallPdf() = work(Busy.PreparingPdf) { DocumentEvent.SharePdf(store.exportPdf(documentId, quality = PdfQuality.Small)) }

    fun shareImages() = work(Busy.PreparingImages) { DocumentEvent.ShareImages(store.exportJpegs(documentId)) }

    fun shareLongImage() = work(Busy.PreparingImages) { DocumentEvent.ShareImages(listOf(store.exportLongImage(documentId))) }

    fun selectedPdf(ids: Set<Long>) = work(Busy.PreparingPdf) {
        DocumentEvent.SharePdf(store.exportPdf(documentId, selected = ids))
    }

    fun reorder(from: Int, to: Int) = work(Busy.Saving) {
        store.movePage(documentId,from,to)
        null
    }

    fun saveImages(ids: Set<Long>) = work(Busy.Saving) {
        store.saveImages(documentId,ids)
        DocumentEvent.Saved
    }

    fun longGroups(groups: List<List<Long>>, target: dev.olaf.oscanner.core.data.LongTarget) = work(Busy.Saving) {
        val (doc,file) = store.longGroups(documentId,groups,target)
        when {
            doc != null -> DocumentEvent.Open(doc)
            file != null -> DocumentEvent.SharePdf(file)
            else -> DocumentEvent.Saved
        }
    }

    fun selectedImage(ids: Set<Long>) = work(Busy.PreparingImages) {
        DocumentEvent.ShareImages(listOf(store.exportLongImage(documentId, ids)))
    }

    fun selectedWord(ids: Set<Long>) = work(Busy.Saving) {
        DocumentEvent.ShareFile(store.selectedWord(documentId, ids),
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
    }

    suspend fun suggestAlbum(ids: List<Long>) = store.suggestAlbum(ids)

    fun saveCuts(cuts: List<PageCut>, folder: String) = work(Busy.Splitting) {
        DocumentEvent.Open(store.cropAlbum(documentId, cuts, folder))
    }

    fun deletePage(pageId: Long) {
        viewModelScope.launch { store.deletePage(pageId) }
    }

    /** Marks a page as answered wrong, or clears the mark once it's right. */
    fun markWrong(pageId: Long, wrong: Boolean) {
        viewModelScope.launch { store.markWrong(listOf(pageId), wrong) }
    }

    /** The pages marked wrong, copied into a new document [title] to practise them again. */
    fun practiseWrong(title: String) = work(Busy.Splitting) {
        val ids = state.value.pages.filter { it.wrong }.map { it.id }
        DocumentEvent.Open(store.extractPages(documentId, ids, title))
    }

    fun splitQuestions(title: String) = work(Busy.Splitting) {
        store.splitQuestions(documentId, title)?.let { DocumentEvent.Open(it) } ?: DocumentEvent.NoQuestions
    }

    fun shareIdPhoto(page: Int, size: IdPhotoSize, background: IdBackground) = work(Busy.PreparingImages) {
        store.exportIdPhoto(documentId, page, size, background)?.let { DocumentEvent.ShareImages(it) } ?: DocumentEvent.NoFace
    }

    fun shareSlides() = work(Busy.PreparingImages) { DocumentEvent.ShareFile(store.exportPptx(documentId), PPTX) }

    /** The PDF, to be downloaded by a computer on the same Wi-Fi. */
    fun sendToComputer() = work(Busy.PreparingPdf) {
        DocumentEvent.SendToComputer(store.exportPdf(documentId), state.value.document?.title ?: "Scan")
    }

    fun print() = work(Busy.PreparingPdf) {
        DocumentEvent.Print(store.exportPdf(documentId), state.value.document?.title ?: "Scan")
    }

    /** Writes the PDF to a place the user picked with the system file picker. */
    fun savePdfTo(uri: Uri, open: (Uri) -> java.io.OutputStream?) = saveTo(uri,false,open)
    fun saveWordTo(uri: Uri, open: (Uri) -> java.io.OutputStream?) = saveTo(uri,true,open)

    private fun saveTo(uri: Uri, word: Boolean, open: (Uri) -> java.io.OutputStream?) = work(Busy.Saving) {
        withContext(Dispatchers.IO) {
            // Finish rendering before opening the selected destination for writing.
            val file = if (word) store.exportDocx(documentId) else store.exportPdf(documentId)
            try {
                checkNotNull(open(uri)).use { out -> file.inputStream().use { it.copyTo(out) } }
            } finally {
                file.delete()
            }
        }
        DocumentEvent.Saved
    }

    fun importPages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        work(Busy.Importing) {
            store.importImages(uris, title = "", documentId = documentId)
            null
        }
    }

    fun rename(title: String) {
        viewModelScope.launch { documents.rename(documentId, title) }
    }

    fun moveTo(folderId: Long?) {
        viewModelScope.launch { documents.move(documentId, folderId) }
    }

    fun addTag(name: String) {
        viewModelScope.launch { tags.addTag(documentId, name) }
    }

    fun removeTag(name: String) {
        viewModelScope.launch { tags.removeTag(documentId, name) }
    }

    fun setNote(note: String) {
        viewModelScope.launch { documents.setNote(documentId, note) }
    }

    fun moveToTrash() {
        viewModelScope.launch {
            documents.moveToTrash(documentId)
            events.send(DocumentEvent.Trashed(documentId))
        }
    }

    private fun work(kind: Busy, block: suspend () -> DocumentEvent?) {
        if (busy.value != null) return
        busy.value = kind
        viewModelScope.launch {
            val event = runCatching { block() }.getOrElse {
                Log.w(TAG, "$kind failed", it)
                DocumentEvent.Failed
            }
            busy.value = null
            event?.let { events.send(it) }
        }
    }
}
