package dev.olaf.oscanner.core.data

import android.content.Context
import android.os.SystemClock
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.olaf.oscanner.core.data.db.OscannerDatabase
import dev.olaf.oscanner.core.data.db.PageEntity
import dev.olaf.oscanner.core.ocr.OcrResult
import dev.olaf.oscanner.core.ocr.OcrWord
import dev.olaf.oscanner.core.ocr.VisionPack
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

enum class VisionPhase { Idle, Waiting, Preparing, Encoding, Prefill, Decoding, Pc, Locating, Ready, Failed, TimedOut }
data class VisionStatus(
    val phase: VisionPhase = VisionPhase.Idle,
    val started: Long = 0,
    val lastSample: Long = 0,
    val cpuMillis: Long = 0,
    val tokens: Int = 0,
) {
    val busy get() = phase in listOf(VisionPhase.Waiting, VisionPhase.Preparing, VisionPhase.Encoding, VisionPhase.Prefill, VisionPhase.Decoding, VisionPhase.Pc, VisionPhase.Locating)
    val failed get() = phase == VisionPhase.TimedOut || phase == VisionPhase.Failed
}

/** WorkManager stores IDs and phase only. Pending text lives beside the private page. */
class VisionQueue internal constructor(private val context: Context, private val db: OscannerDatabase) {
    private val manager get() = WorkManager.getInstance(context)
    private val changes = MutableStateFlow(0)

    private fun name(id: Long) = "vision-page-$id"
    private fun draft(page: PageEntity) = File(File(page.originalPath).parentFile, "vision-preview.json")

    fun enqueue(id: Long, engine: OcrEngine, pcPin: String? = null) {
        val work = OneTimeWorkRequestBuilder<VisionWorker>().addTag(BackgroundJobs.TAG)
            .setInputData(workDataOf("page" to id, "version" to 18, "engine" to engine.name, "pcPin" to pcPin, "profile" to if (engine == OcrEngine.Vision) VisionPack(context).active else null))
            .addTag("queued:" + System.currentTimeMillis())
            .apply {
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                }
            }
            .keepResultsForAtLeast(7, TimeUnit.DAYS)
            .build()
        OcrTrace(context, work.id, engine).event("requested")
        manager.enqueueUniqueWork(name(id), ExistingWorkPolicy.KEEP, work)
    }

    fun cancel(id: Long) { manager.cancelUniqueWork(name(id)) }

    fun observe(id: Long) = manager.getWorkInfosForUniqueWorkFlow(name(id)).combine(changes) { list, _ ->
        val work = list.firstOrNull { !it.state.isFinished } ?: list.firstOrNull()
        val queued = work?.tags?.firstOrNull { it.startsWith("queued:") }
            ?.substringAfter(':')?.toLongOrNull() ?: System.currentTimeMillis()
        val waiting = VisionStatus(VisionPhase.Waiting, queued)
        when (work?.state) {
            WorkInfo.State.RUNNING -> if (work.progress.getLong("start", 0) == 0L) waiting else VisionStatus(
                when (work.progress.getInt("stage", 0)) {
                    1 -> VisionPhase.Preparing
                    2 -> VisionPhase.Encoding
                    3 -> VisionPhase.Prefill
                    4 -> VisionPhase.Decoding
                    5 -> VisionPhase.Pc
                    6 -> VisionPhase.Locating
                    else -> VisionPhase.Waiting
                },
                work.progress.getLong("start", 0),
                work.progress.getLong("sample", 0),
                work.progress.getLong("cpu", 0),
                work.progress.getInt("tokens", 0),
            )
            WorkInfo.State.BLOCKED, WorkInfo.State.ENQUEUED -> waiting
            WorkInfo.State.FAILED -> VisionStatus(
                if (work.outputData.getBoolean("timeout", false)) VisionPhase.TimedOut else VisionPhase.Failed,
            )
            else -> if (load(id) != null) VisionStatus(VisionPhase.Ready) else VisionStatus()
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun fingerprint(page: PageEntity): String {
        val input = JSONArray().put(page.id).put(page.revision).put(page.editsJson).put(page.ocrText).toString()
        return MessageDigest.getInstance("SHA-256").digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    internal fun encode(preview: OcrPreview): String {
        val rows = JSONArray()
        for (w in preview.result.words) {
            rows.put(JSONArray().put(w.text).put(w.left.toDouble()).put(w.top.toDouble())
                .put(w.right.toDouble()).put(w.bottom.toDouble()))
        }
        return JSONObject().put("version", fingerprint(preview.page)).put("text", preview.text)
            .put("turn", preview.result.turn).put("rows", rows).toString()
    }

    internal suspend fun save(pageId: Long, encoded: String) = db.withTransaction {
        val page = db.pages().get(pageId) ?: return@withTransaction
        if (JSONObject(encoded).getString("version") != fingerprint(page)) return@withTransaction
        val file = draft(page)
        val temp = File.createTempFile("vision-", ".tmp", file.parentFile)
        try {
            temp.writeText(encoded)
            check(temp.renameTo(file))
        } finally {
            temp.delete()
        }
        changes.update { it + 1 }
    }

    suspend fun load(id: Long): OcrPreview? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val page = db.pages().get(id) ?: return@withContext null
        val file = draft(page)
        if (!file.isFile) return@withContext null
        runCatching {
            val json = JSONObject(file.readText())
            if (json.getString("version") != fingerprint(page)) return@runCatching null
            val rows = json.getJSONArray("rows")
            val words = List(rows.length()) { i ->
                val w = rows.getJSONArray(i)
                OcrWord(w.getString(0), w.getDouble(1).toFloat(), w.getDouble(2).toFloat(),
                    w.getDouble(3).toFloat(), w.getDouble(4).toFloat(), 0f)
            }
            OcrPreview(page, OcrResult(json.getString("text"), words, true, json.getInt("turn")))
        }.getOrNull()
    }

    suspend fun discard(id: Long) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        db.pages().get(id)?.let { draft(it).delete() }
        changes.update { it + 1 }
    }
}

/** One page per request. Bound peak memory even if several albums are queued together. */
class VisionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val page = inputData.getLong("page", -1)
        val engine = OcrEngine.entries.firstOrNull { it.name == inputData.getString("engine") } ?: return Result.failure()
        val trace = OcrTrace(applicationContext, id, engine)
        trace.event("worker attempt=$runAttemptCount profile=" + inputData.getString("profile").orEmpty())
        if (inputData.getInt("version", 0) != 18 || page < 0 ||
            (engine == OcrEngine.Vision && !VisionPack(applicationContext).installed)
        ) {
            trace.event("invalid_input_or_pack")
            return Result.failure()
        }
        val reader = (applicationContext as DataContainerOwner).container.text
        return try {
            if (runAttemptCount > 2) {
                trace.event("retry_limit")
                return Result.failure()
            }
            promoteIfVisible()
            modelQueue.withLock {
                val start = SystemClock.elapsedRealtime()
                suspend fun publish(stage: Int, tokens: Int, cpu: Long) {
                    trace.sample(stage, cpu, tokens)
                    setProgress(workDataOf("stage" to stage, "start" to start, "tokens" to tokens,
                        "sample" to SystemClock.elapsedRealtime(), "cpu" to cpu))
                }
                publish(1, 0, 0)
                val encoded = runVision(applicationContext, page, engine, inputData.getString("pcPin"), start, trace, ::publish, profile = inputData.getString("profile"))
                trace.event("saving")
                if (isStopped) throw CancellationException()
                reader.vision.save(page, encoded)
            }
            trace.event("completed")
            Result.success()
        } catch (e: VisionTimeout) {
            trace.event(e.reason)
            Result.failure(workDataOf("timeout" to true))
        } catch (e: CancellationException) {
            trace.event("cancelled")
            throw e
        } catch (e: Exception) {
            trace.event("failed_" + e.javaClass.simpleName)
            Result.failure()
        }
    }

}

// All album and single-page model jobs enter through this FIFO mutex in the app process.
internal val modelQueue = Mutex()
