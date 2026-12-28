package dev.olaf.oscanner.feature.text

import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableLongStateOf
import dev.olaf.oscanner.core.data.VisionPhase
import dev.olaf.oscanner.core.data.VisionStatus
import kotlinx.coroutines.delay
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.olaf.oscanner.core.data.OcrEngine
import dev.olaf.oscanner.core.data.OcrPreview
import dev.olaf.oscanner.core.ocr.PcPair
import dev.olaf.oscanner.core.ocr.VisionPack
import dev.olaf.oscanner.core.ocr.VisionReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** All OCR work survives navigation and process recreation. */
@Composable
internal fun OcrPicker(viewModel: TextViewModel, pageId: Long, open: Boolean, setOpen: (Boolean) -> Unit, enabled: Boolean) {
    var engine by rememberSaveable { mutableStateOf(OcrEngine.Bilingual) }
    val queue = viewModel.vision
    val state by remember(pageId) { queue.observe(pageId) }.collectAsState(VisionStatus())
    val ready = state.phase == VisionPhase.Ready
    val label = when {
        state.busy -> R.string.ocr_busy
        state.failed -> R.string.ocr_retry
        ready -> R.string.ocr_ready
        else -> R.string.ocr_model
    }
    TextButton(onClick = {
        setOpen(true)
    }, enabled = enabled) { Text(stringResource(label)) }
    if (!open) return

    val context = LocalContext.current.applicationContext
    var code by remember { mutableStateOf("") }
    var pc by remember { mutableStateOf<Pair<String,String>?>(null) }
    var connecting by remember { mutableStateOf(false) }
    val pack = remember { VisionPack(context) }
    val scope = rememberCoroutineScope()
    var supported by remember { mutableStateOf<Boolean?>(null) }
    var profile by remember { mutableStateOf(pack.active) }
    var mobile by remember { mutableStateOf(false) }
    var installed by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<OcrPreview?>(null) }
    var task by remember { mutableStateOf<Job?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }

    LaunchedEffect(engine, state.phase) {
        if (engine == OcrEngine.Pc && !state.busy && !ready) {
            connecting = true
            try {
                pc = withContext(Dispatchers.IO) { runCatching { PcPair.connect(context, "") }.getOrNull() }
            } finally {
                connecting = false
            }
        }
    }
    LaunchedEffect(pack) {
        mobile = withContext(Dispatchers.IO) { pack.quantized }
        installed = withContext(Dispatchers.IO) { pack.installed }
        supported = withContext(Dispatchers.IO) { VisionReader.supported }
    }

    fun runTask(message: Int, action: suspend () -> Unit) {
        if (task != null) return
        error = 0
        val pending = scope.launch(start = CoroutineStart.LAZY) {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = message
            } finally {
                saving = false
                task = null
            }
        }
        task = pending
        pending.start()
    }

    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runTask(R.string.ocr_install_failed) {
            pack.install { checkNotNull(context.contentResolver.openInputStream(uri)) }
            profile = pack.active
            mobile = pack.quantized
            installed = true
        }
    }
    fun dismiss() {
        if (!saving) {
            task?.cancel()
            setOpen(false)
        }
    }

    val background = state.busy
    val result = preview
    val needsPack = !ready && !background && engine == OcrEngine.Vision && !installed
    val available = ready || background || engine != OcrEngine.Vision || supported == true
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(stringResource(if (result == null) R.string.ocr_select else R.string.ocr_preview)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when {
                    task != null -> {
                        Text(stringResource(when {
                            saving -> R.string.ocr_saving
                            needsPack -> R.string.ocr_installing
                            engine == OcrEngine.Pc -> R.string.pc_connect
                            else -> R.string.ocr_running
                        }), Modifier.padding(bottom = 12.dp))
                        LinearProgressIndicator()
                    }
                    background -> {
                        val waiting = state.phase == VisionPhase.Waiting
                        fun clock() = if (waiting) System.currentTimeMillis() else SystemClock.elapsedRealtime()
                        var now by remember(state.started) { mutableLongStateOf(clock()) }
                        LaunchedEffect(state.started) {
                            while (state.started > 0) {
                                now = clock()
                                delay(1000)
                            }
                        }
                        val elapsed = ((now - state.started) / 1000).coerceAtLeast(0)
                        val delayed = state.lastSample > 0 && now - state.lastSample > 12_000
                        Text(stringResource(when {
                            delayed -> R.string.ocr_unresponsive
                            state.phase == VisionPhase.Locating -> R.string.pc_locating
                            state.phase == VisionPhase.Pc -> R.string.pc_wait
                            waiting && elapsed >= 30 -> R.string.ocr_deferred
                            state.phase == VisionPhase.Preparing -> R.string.ocr_preparing
                            state.phase == VisionPhase.Encoding -> R.string.ocr_encoding
                            state.phase == VisionPhase.Prefill -> R.string.ocr_prefill
                            state.phase == VisionPhase.Decoding -> R.string.ocr_decoding
                            else -> R.string.ocr_waiting
                        }, elapsed))
                        if (!delayed && state.phase != VisionPhase.Waiting && state.phase != VisionPhase.Pc) {
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                            val activity = if (state.phase == VisionPhase.Decoding) {
                                stringResource(R.string.ocr_activity, state.cpuMillis / 1000, state.tokens)
                            } else {
                                stringResource(R.string.ocr_cpu, state.cpuMillis / 1000)
                            }
                            Text(activity,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Text(stringResource(R.string.ocr_background), Modifier.padding(top = 8.dp))
                        TextButton({ queue.cancel(pageId) }) { Text(stringResource(R.string.ocr_stop)) }
                    }
                    result != null -> {
                        Text(stringResource(if (result.hasPositions) R.string.ocr_replace else R.string.ocr_plain),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        if (result.hasPositions) Text(stringResource(R.string.ocr_boxes, result.boxCount))
                        ReadableText(result.text)
                    }
                    else -> {
                        if (!ready) for (option in OcrEngine.entries) {
                            val title = when (option) {
                                OcrEngine.Bilingual -> R.string.ocr_bilingual
                                OcrEngine.English -> R.string.ocr_english
                                OcrEngine.Pc -> R.string.pc_title
                                OcrEngine.Vision -> if (mobile) R.string.ocr_q8 else R.string.ocr_vision
                                OcrEngine.Tesseract -> R.string.ocr_tesseract
                            }
                            Row(
                                Modifier.fillMaxWidth().selectable(engine == option, role = Role.RadioButton) {
                                    engine = option
                                    error = 0
                                }.padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = engine == option, onClick = null)
                                Text(stringResource(title), Modifier.padding(start = 10.dp))
                            }
                        }
                        Text(stringResource(when {
                            ready -> R.string.ocr_wait_review
                            engine == OcrEngine.Pc && state.failed -> R.string.pc_failure
                            engine == OcrEngine.Pc -> R.string.pc_hint
                            state.phase == VisionPhase.TimedOut -> R.string.ocr_timeout
                            state.failed -> R.string.ocr_interrupted
                            engine != OcrEngine.Vision -> R.string.ocr_hint
                            supported == null -> R.string.ocr_check
                            !available -> R.string.ocr_unavailable
                            needsPack -> R.string.ocr_pack
                            else -> R.string.ocr_slow
                        }), style = MaterialTheme.typography.bodySmall)
                        if (!ready && engine == OcrEngine.Vision && installed) {
                            val profiles = pack.profiles().filterNot { it == "BF16" }
                            if (profiles.isNotEmpty()) TextButton({
                                val next = profiles[(profiles.indexOf(profile)+1)%profiles.size]
                                pack.select(next)
                                profile = next
                                mobile = true
                            }) { Text(stringResource(R.string.vl_profile, profile)) }
                            TextButton({ choose.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.ocr_import)) }
                        }
                        if (!ready && engine == OcrEngine.Pc) {
                            if (connecting) LinearProgressIndicator()
                            pc?.let { Text(it.first, color = MaterialTheme.colorScheme.primary) }
                            if (!connecting && pc == null) {
                                androidx.compose.material3.OutlinedTextField(
                                    value = code, onValueChange = { code = it.trim() }, singleLine = true,
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                    label = { Text(stringResource(R.string.pc_code)) },
                                )
                            } else if (!connecting) {
                                TextButton({ pc = null; code = "" }) { Text(stringResource(R.string.pc_change)) }
                            }
                            if (!connecting) TextButton({
                                pc = null
                                code = ""
                                PcPair.forget(context)
                            }) { Text(stringResource(R.string.pc_forget)) }
                        }
                        if (ready) TextButton({
                            runTask(R.string.ocr_failed) { queue.discard(pageId) }
                        }) { Text(stringResource(R.string.ocr_discard)) }
                    }
                }
                if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            if (task == null) TextButton(
                enabled = available && (!connecting || ready || background),
                onClick = {
                    when {
                        result != null -> {
                            saving = true
                            runTask(R.string.ocr_save_failed) {
                                if (viewModel.applyOcr(result)) setOpen(false)
                                else {
                                    preview = null
                                    error = R.string.ocr_stale
                                }
                            }
                        }
                        background -> dismiss()
                        needsPack -> choose.launch(arrayOf("*/*"))
                        ready -> runTask(R.string.ocr_stale) {
                            preview = checkNotNull(queue.load(pageId))
                        }
                        engine == OcrEngine.Pc && pc == null -> runTask(R.string.pc_failure) {
                            pc = withContext(Dispatchers.IO) { PcPair.connect(context, code) }
                            code = ""
                        }
                        else -> queue.enqueue(pageId, engine, if (engine == OcrEngine.Pc) pc?.second else null)
                    }
                },
            ) {
                Text(stringResource(when {
                    result != null -> R.string.ocr_apply
                    background -> R.string.ocr_leave
                    needsPack -> R.string.ocr_import
                    ready -> R.string.ocr_ready
                    engine == OcrEngine.Pc && pc == null -> R.string.pc_connect
                    engine == OcrEngine.Pc -> R.string.pc_send
                    else -> R.string.ocr_enqueue
                }))
            }
        },
        dismissButton = {
            if (!background) TextButton(onClick = ::dismiss, enabled = !saving) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
