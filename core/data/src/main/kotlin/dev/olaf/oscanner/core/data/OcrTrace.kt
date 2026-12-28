package dev.olaf.oscanner.core.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import java.util.UUID

/** Operational fields only. No text, paths, page identifiers or error messages. */
internal class OcrTrace(private val context: Context, private val id: UUID, engine: OcrEngine, private val kind: String = engine.name) {
    private val enabled = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val prefix = "job=" + id.toString().take(8) + " engine=$engine"
    private val created = SystemClock.elapsedRealtime()
    private var decodeAt = 0L
    private var phase = 0

    fun event(name: String) {
        RunLogs.append(context, id, kind, "+${SystemClock.elapsedRealtime() - created}ms $name")
        if (enabled) Log.i("ScannerOCR", "$prefix event=$name ms=" + (SystemClock.elapsedRealtime() - created))
    }

    fun sample(stage: Int, cpu: Long, tokens: Int) {
        val now = SystemClock.elapsedRealtime() - created
        if (stage == 4 && phase != 4) decodeAt = now
        phase = stage
        val step = when (stage) {
            1 -> "prepare"
            2 -> "image"
            3 -> "prefill"
            5 -> "pc"
            6 -> "mapping_boxes"
            else -> "decode"
        }
        val rate = if (stage == 4 && now > decodeAt) " tokens/s=" +
            String.format(java.util.Locale.ROOT, "%.2f", tokens * 1000.0 / (now - decodeAt)) else ""
        event("$step processCpuMs=$cpu tokens=$tokens$rate")
    }
}
