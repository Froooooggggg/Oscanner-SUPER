package dev.olaf.oscanner.feature.capture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.olaf.oscanner.core.data.CapturedImage
import dev.olaf.oscanner.core.data.PageStore
import dev.olaf.oscanner.core.data.SettingsRepository
import dev.olaf.oscanner.core.imaging.PageSignature
import androidx.exifinterface.media.ExifInterface
import dev.olaf.oscanner.core.model.CameraOrientation
import dev.olaf.oscanner.core.model.ScanFixes
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import dev.olaf.oscanner.core.model.Corner
import dev.olaf.oscanner.core.model.DocumentKind
import dev.olaf.oscanner.core.model.Quad
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class CaptureStatus { Searching, HoldSteady, Captured }

/** What the camera is set up to scan. Each page mode makes one kind of document. */
enum class CaptureMode(val kind: DocumentKind?) {
    Document(DocumentKind.Document),
    IdCard(DocumentKind.IdCard),
    Book(DocumentKind.Book),
    Whiteboard(DocumentKind.Whiteboard),
    Slides(DocumentKind.Slides),
    /** QR codes and barcodes: read live, nothing is saved. */
    Code(null),
    ;

    companion object {
        fun of(kind: DocumentKind) = entries.first { it.kind == kind }
    }
}

data class CaptureUiState(
    /** Page outline in normalized upright-frame coordinates. */
    val quad: Quad? = null,
    /** Upright frame width / height, to place the outline over the preview. */
    val frameAspect: Float = 3f / 4f,
    val progress: Float = 0f,
    val status: CaptureStatus = CaptureStatus.Searching,
    val captures: List<CapturedImage> = emptyList(),
    val autoCapture: Boolean = true,
    val mode: CaptureMode = CaptureMode.Document,
    /** Adding pages to an existing document keeps that document's mode. */
    val modeLocked: Boolean = false,
    /** A code that was just read; scanning pauses until it's dismissed. */
    val code: ScannedCode? = null,
    val flash: Boolean = false,
    /** A photo is being taken; the shutter ignores taps until it lands. */
    val busy: Boolean = false,
    val saving: Boolean = false,
    /** A reflection on the page in most recent frames: the screen suggests tilting. */
    val glare: Boolean = false,
    /** The pages taken so far are open for a look; the camera holds off meanwhile. */
    val reviewing: Boolean = false,
    /** A word about the shot: a finger in view, too dark, a slant, and so on. */
    val hint: CaptureHint? = null,
    /** Fixes applied to every page as it's saved. */
    val fixes: ScanFixes = ScanFixes(),
    val orientation: CameraOrientation = CameraOrientation.Auto,
    /** The orientation was changed a moment ago: the status says what it is now. */
    val orientationChanged: Boolean = false,
)

/** Where to go once captures are saved: the document and the index of its first new page. */
data class SavedScan(val documentId: Long, val firstNewPage: Int)

class CaptureViewModel(
    private val pages: PageStore,
    private val settings: SettingsRepository,
    cacheDir: File,
    /** Set when adding pages to an existing document. */
    private val documentId: Long?,
) : ViewModel() {

    private val sessionDir = File(cacheDir, "capture/${UUID.randomUUID()}")
    private val tracker = AutoCaptureTracker()
    private val hints = CaptureHints()
    private val _state = MutableStateFlow(CaptureUiState())
    val state: StateFlow<CaptureUiState> = _state.asStateFlow()

    private val shutter = Channel<Unit>(Channel.CONFLATED)
    /** Auto-capture asks the screen to take a picture through here. */
    val shutterRequests: Flow<Unit> = shutter.receiveAsFlow()

    private val saved = Channel<SavedScan>(Channel.BUFFERED)
    val savedScans: Flow<SavedScan> = saved.receiveAsFlow()

    private var capturedAt = 0L
    /** How far the phone is turned (0, 90, 180, 270); photos come out upright for it. */
    @Volatile private var deviceTurn = 0
    @Volatile private var sensedTurn = 0
    /** How the back camera is mounted: clockwise degrees from its pictures to a portrait screen. */
    @Volatile private var cameraAngle = 90
    /** Glare in each of the last few frames, newest last, so the hint doesn't flicker. */
    private val glareFrames = ArrayDeque<Boolean>()

    init {
        viewModelScope.launch {
            settings.settings.map { it.scanFixes }.distinctUntilChanged().collect { fixes -> _state.update { it.copy(fixes = fixes) } }
        }
        viewModelScope.launch {
            settings.settings.map { it.cameraOrientation }.distinctUntilChanged().collect { o -> _state.update { it.copy(orientation = o) } }
        }
        if (documentId != null) {
            _state.update { it.copy(modeLocked = true) }
            viewModelScope.launch {
                val kind = pages.kindOf(documentId)
                _state.update { it.copy(mode = CaptureMode.of(kind), autoCapture = kind != DocumentKind.Book && it.autoCapture) }
            }
        }
    }

    /** Switches mode; not while a batch is in progress, since a batch is one kind of document. */
    fun setMode(mode: CaptureMode) {
        _state.update { if (it.modeLocked || it.captures.isNotEmpty()) it else if (it.mode == mode) it else it.copy(mode = mode, code = null, autoCapture = mode != CaptureMode.Book && it.autoCapture) }
    }

    /** Called on the analysis thread when a code is read. */
    fun onCode(code: ScannedCode) {
        _state.update { if (it.code == null && it.mode == CaptureMode.Code) it.copy(code = code) else it }
    }

    fun dismissCode() = _state.update { it.copy(code = null) }

    /** Called on the analysis thread for every frame. */
    fun onFrame(
        quad: Quad?,
        sharpness: Double,
        frameAspect: Float,
        glare: Boolean = false,
        signals: FrameSignals? = null,
        now: Long = System.currentTimeMillis(),
    ) {
        val steadyGlare = synchronized(glareFrames) {
            glareFrames.addLast(glare)
            if (glareFrames.size > GLARE_WINDOW) glareFrames.removeFirst()
            glareFrames.count { it } >= GLARE_NEEDED
        }
        latestSharpness = sharpness
        tracker.steadySize = _state.value.mode == CaptureMode.Book
        val result = synchronized(tracker) { tracker.onFrame(quad, sharpness, now, _state.value.autoCapture && !_state.value.reviewing) }
        if (result.fire && !_state.value.busy) {
            shutter.trySend(Unit)
        }
        val status = when {
            now - capturedAt < CAPTURED_HOLD_MS -> CaptureStatus.Captured
            result.quad == null -> CaptureStatus.Searching
            else -> CaptureStatus.HoldSteady
        }
        val hint = synchronized(hints) {
            val s = _state.value
            if (s.mode == CaptureMode.Code) null else hints.onFrame(quad, frameAspect, signals, s.flash, now, card = s.mode == CaptureMode.IdCard)
        }
        _state.update {
            it.copy(
                quad = if (it.busy) it.quad else result.quad,
                progress = result.progress,
                frameAspect = if (it.busy) it.frameAspect else frameAspect,
                status = status,
                glare = steadyGlare && result.quad != null,
                hint = hint,
            )
        }
    }

    /** A new file for the camera to write into. */
    fun newCaptureFile(): File = File(sessionDir.apply { mkdirs() }, "${UUID.randomUUID()}.jpg")

    /**
     * [turn] is how the pages are taken, [sensed] how the phone is actually held; they differ
     * when the orientation is locked, and each photo is then turned to match [turn]. [camera] is
     * how the back camera is mounted (see [backCameraToPortrait]).
     */
    fun setDeviceTurn(turn: Int, sensed: Int, camera: Int) {
        deviceTurn = turn
        sensedTurn = sensed
        cameraAngle = camera
    }

    /** Auto, then always portrait, then always landscape; kept for next time. */
    fun cycleOrientation() {
        val next = CameraOrientation.entries[(_state.value.orientation.ordinal + 1) % CameraOrientation.entries.size]
        _state.update { it.copy(orientation = next, orientationChanged = true) }
        viewModelScope.launch { settings.setCameraOrientation(next) }
        orientationNotice?.cancel()
        orientationNotice = viewModelScope.launch {
            kotlinx.coroutines.delay(ORIENTATION_NOTICE_MS)
            _state.update { it.copy(orientationChanged = false) }
        }
    }

    @Volatile private var latestSharpness = Double.MAX_VALUE
    private var exposure = CaptureUiState()
    private var exposureTurn = 0
    private var exposureSensed = 0
    var weakShot = false
        private set

    fun onShutterPressed() {
        exposure = _state.value.copy(captures = emptyList())
        exposureTurn = deviceTurn
        exposureSensed = sensedTurn
        weakShot = latestSharpness < 28.0
        _state.update { it.copy(busy = true) }
    }

    fun onPictureSaved(file: File) {
        // Each photo is set to the turn the screen shows. The camera tags it by its own reading
        // of how the phone is held, which tips over at 45° rather than well past it as the
        // screen's does, and wobbles while the phone lies flat over a page; going by the
        // difference from the screen's reading left some photos sideways, locked or not.
        runCatching { orientPhoto(file, exposureTurn) }
        synchronized(tracker) { tracker.onCaptured() }
        capturedAt = System.currentTimeMillis()
        _state.update {
            it.copy(
                busy = false,
                status = CaptureStatus.Captured,
                captures = it.captures + CapturedImage(
                    file,
                    liveQuad = exposure.quad?.let { q ->
                        photoAspect(file)?.let { ratio ->
                            val portraitRatio = if (exposureTurn % 180 == 0) ratio else 1f / ratio
                            val mapped = FrameToPhoto.map(q, exposure.frameAspect, portraitRatio)
                            dev.olaf.oscanner.core.imaging.QuadGeometry.rotate(mapped, exposureTurn)
                        }
                    },
                ),
            )
        }
        // Find the page in the full photo now, while the next one is lined up, so it's ready
        // to adjust and Done doesn't have to wait for it.
        val kind = _state.value.mode.kind ?: DocumentKind.Document
        viewModelScope.launch {
            val seen = _state.value.captures.firstOrNull { it.file == file }?.liveQuad
            val found = runCatching { pages.findPage(file, kind, seen) }.getOrNull()
            if (found != null) {
                _state.update { s -> s.copy(captures = s.captures.map { if (it.file == file && it.quad == null) it.copy(quad = found) else it }) }
            }
        }
    }

    // Explicit review only. A match never changes the capture list.
    suspend fun comparePage(capture: CapturedImage): Int? {
        val before = _state.value.captures.takeWhile { it.file != capture.file }
        val mine = pages.signature(capture.file, capture.quad ?: capture.liveQuad ?: Quad.Full) ?: return null
        val existing = documentId?.let { pages.pageSignatures(it) } ?: emptyList()
        val match = existing.indexOfFirst { it != null && PageSignature.similarity(mine, it) >= PageSignature.SAME }
        if (match >= 0) return match + 1
        for ((index, other) in before.withIndex()) {
            val signature = pages.signature(other.file, other.quad ?: other.liveQuad ?: Quad.Full) ?: continue
            if (PageSignature.similarity(mine, signature) >= PageSignature.SAME) return existing.size + index + 1
        }
        return 0
    }

    /** Opens the pages taken so far, to fix an outline or drop a page, without ending the scan. */
    fun openPages() = _state.update { if (it.captures.isEmpty()) it else it.copy(reviewing = true) }

    fun closePages() = _state.update { it.copy(reviewing = false) }

    /** Sets a captured page's outline by hand. */
    fun setOutline(file: File, quad: Quad) =
        _state.update { s -> s.copy(captures = s.captures.map { if (it.file == file) it.copy(quad = quad) else it }) }

    /** Moves one corner of a captured page's outline, keeping the corners moved before. */
    fun moveCorner(file: File, corner: Int, x: Float, y: Float) = _state.update { s ->
        s.copy(
            captures = s.captures.map { capture ->
                if (capture.file != file) return@map capture
                val quad = capture.quad ?: capture.liveQuad ?: Quad.Full
                capture.copy(quad = Quad.of(quad.corners.mapIndexed { i, c -> if (i == corner) Corner(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f)) else c }))
            },
        )
    }

    /**
     * Drops one captured page; with none left, back to the camera. A note that it repeats an
     * earlier page goes with it: kept, it would put the deleted page back.
     */
    fun deleteCapture(file: File) {
        _state.update { s ->
            val left = s.captures.filter { it.file != file }
            s.copy(
                captures = left,
                reviewing = s.reviewing && left.isNotEmpty(),
            )
        }
        viewModelScope.launch(Dispatchers.IO) { file.delete() }
    }

    fun onPictureFailed() {
        _state.update { it.copy(busy = false) }
    }

    fun setAutoCapture(enabled: Boolean) = _state.update { it.copy(autoCapture = enabled) }

    fun toggleFlash() = _state.update { it.copy(flash = !it.flash) }

    /** Saves the fixes for every scan from now on, this one included. */
    fun setFixes(fixes: ScanFixes) {
        _state.update { it.copy(fixes = fixes) }
        viewModelScope.launch { settings.setScanFixes(fixes) }
    }

    fun save(title: String) {
        val captures = _state.value.captures
        if (captures.isEmpty() || _state.value.saving) return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val result = runCatching {
                if (documentId == null) {
                    val kind = _state.value.mode.kind ?: DocumentKind.Document
                    SavedScan(pages.createDocument(title, folderId = null, captures, kind), 0)
                } else {
                    val before = pages.pages(documentId).size
                    pages.addPages(documentId, captures)
                    SavedScan(documentId, before)
                }
            }
            result.onSuccess { saved.send(it) }
            _state.update { it.copy(saving = false, reviewing = false, captures = if (result.isSuccess) emptyList() else it.captures) }
        }
    }

    /** Imports photos as the current mode, e.g. an old picture of a book spread. */
    fun import(uris: List<android.net.Uri>, title: String) {
        if (uris.isEmpty() || _state.value.saving) return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val result = runCatching {
                val before = documentId?.let { pages.pages(it).size } ?: 0
                val kind = _state.value.mode.kind ?: DocumentKind.Document
                SavedScan(pages.importImages(uris, title, documentId, kind), before)
            }
            _state.update { it.copy(saving = false) }
            result.onSuccess { saved.send(it) }
        }
    }

    fun discard() {
        _state.update { it.copy(captures = emptyList()) }
        viewModelScope.launch(Dispatchers.IO) { sessionDir.deleteRecursively() }
    }

    override fun onCleared() {
        // Saved captures were moved out already; anything left is abandoned.
        val dir = sessionDir
        Thread { dir.deleteRecursively() }.start()
    }

    /** The photo's width ÷ height as it stands upright, or null if it can't be read. */
    private fun photoAspect(file: File): Float? = runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.path, bounds)
        val turned = ExifInterface(file).rotationDegrees % 180 != 0
        val w = if (turned) bounds.outHeight else bounds.outWidth
        val h = if (turned) bounds.outWidth else bounds.outHeight
        (w.toFloat() / h).takeIf { it.isFinite() && it > 0f }
    }.getOrNull()

    /**
     * Tags [file] to stand upright for a phone turned clockwise by [turn], without re-encoding
     * it. Cameras store the sensor's picture, wider than tall, and tag the turn; for one that
     * turned the pixels itself instead, the screen's turn is put right by how far it differs
     * from the phone's.
     */
    private fun orientPhoto(file: File, turn: Int) {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth >= bounds.outHeight) {
            setRotation(file, (cameraAngle + turn) % 360)
        } else {
            val extra = (turn - exposureSensed).mod(360)
            if (extra != 0) turnPhoto(file, extra)
        }
    }

    /** Turns [file] clockwise by [degrees] by its EXIF orientation, without re-encoding it. */
    private fun turnPhoto(file: File, degrees: Int) {
        setRotation(file, (ExifInterface(file).rotationDegrees + degrees) % 360)
    }

    /** Tags [file] to be shown turned clockwise by [degrees]. */
    private fun setRotation(file: File, degrees: Int) {
        val exif = ExifInterface(file)
        val tag = when (degrees) {
            90 -> ExifInterface.ORIENTATION_ROTATE_90
            180 -> ExifInterface.ORIENTATION_ROTATE_180
            270 -> ExifInterface.ORIENTATION_ROTATE_270
            else -> ExifInterface.ORIENTATION_NORMAL
        }
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, tag.toString())
        exif.saveAttributes()
    }


    private var orientationNotice: kotlinx.coroutines.Job? = null

    private companion object {
        const val ORIENTATION_NOTICE_MS = 2000L
        const val CAPTURED_HOLD_MS = 900L
        const val GLARE_WINDOW = 6
        const val GLARE_NEEDED = 4
    }
}
