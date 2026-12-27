package dev.olaf.oscanner.core.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import java.util.UUID

/** Operational fields only. No text, paths, page identifiers or error messages. */
internal class OcrTrace(context: Context, id: UUID, engine: OcrEngine) {
    private val enabled = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val prefix = "job=" + id.toString().take(8) + " engine=$engine"
    private val created = SystemClock.elapsedRealtime()
    private var last = -10000L
    private var phase = 0

    fun event(name: String) {
        if (enabled) Log.i("ScannerOCR", "$prefix event=$name ms=" + (SystemClock.elapsedRealtime() - created))
    }

    fun sample(stage: Int, cpu: Long, tokens: Int) {
        if (!enabled) return
        val now = SystemClock.elapsedRealtime() - created
        if (phase == stage && now - last < 10000) return
        phase = stage
        last = now
        val step = when (stage) {
            1 -> "prepare"
            2 -> "image"
            3 -> "prefill"
            5 -> "pc"
            6 -> "mapping_boxes"
            else -> "decode"
        }
        Log.i("ScannerOCR", "$prefix event=$step ms=$now cpu=$cpu tokens=$tokens")
    }
}
