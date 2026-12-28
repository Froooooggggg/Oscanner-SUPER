package dev.olaf.oscanner.core.data

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.TimeUnit

object BackgroundJobs {
    const val TAG = "scanner-processing"
    private fun name(doc: Long) = "rebuild-$doc"

    fun cancel(context: Context, doc: Long) { WorkManager.getInstance(context).cancelUniqueWork(name(doc)) }
    fun enqueue(context: Context, doc: Long, strokes: List<IgnoreInk>, ids: Set<Long>, local: Boolean, repair: Boolean = false, original: Boolean = false, force: Boolean = false, computer: Pair<String, String>?, revisions: Map<Long, Long>, directRegions: Boolean) {
        val destination = if (local) null else checkNotNull(computer).also {
            val current = dev.olaf.oscanner.core.ocr.PcPair.load(context)
            check(current.host == it.first && current.pin == it.second)
        }
        val job = OneTimeWorkRequestBuilder<RebuildWorker>()
            .addTag(TAG).addTag(name(doc))
            .setInputData(workDataOf("regions" to (local && !repair && directRegions),"force" to force,"repair" to repair,"original" to original,"doc" to doc,"local" to local,"profile" to if (local && !repair) dev.olaf.oscanner.core.ocr.VisionPack(context).active else null,"pin" to destination?.second.orEmpty(),"host" to destination?.first.orEmpty(),"masked" to strokes.isNotEmpty(),"subset" to true))
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS).build()
        require(ids.isNotEmpty())
        // Called on Dispatchers.IO. KEEP can succeed without scheduling our particular UUID.
        val manager = WorkManager.getInstance(context)
        val dir = File(context.cacheDir,"rebuild-"+job.id)
        try {
            check(dir.mkdirs())
            File(dir,"scope").writeText(ids.joinToString(","))
            if (!repair) {
                require(revisions.keys == ids)
                ConfirmedPages.save(dir, revisions)
            }
            if (strokes.isNotEmpty()) IgnoreMask.save(dir, strokes)
            manager.enqueueUniqueWork(name(doc), ExistingWorkPolicy.KEEP, job).result.get()
            check(manager.getWorkInfoById(job.id).get() != null) { "Another job is active" }
            RunLogs.append(context, job.id, if (repair) "Repair" else if (local) "Local rebuild" else "PC rebuild",
                "queued pages=${ids.size} original=$original masked=${strokes.isNotEmpty()} force=$force directRegions=$directRegions")
        } catch (failure: Exception) {
            if (runCatching { manager.getWorkInfoById(job.id).get() == null }.getOrDefault(false))
                dir.deleteRecursively()
            throw failure
        }
    }

    internal fun cleanFinished(context: Context) {
        val manager = WorkManager.getInstance(context)
        context.cacheDir.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("rebuild-") }.forEach { dir ->
            val id = runCatching { java.util.UUID.fromString(dir.name.removePrefix("rebuild-")) }.getOrNull() ?: return@forEach
            val info = manager.getWorkInfoById(id).get()
            if (info?.state?.isFinished == true || (info == null && System.currentTimeMillis() - dir.lastModified() > TimeUnit.DAYS.toMillis(1)))
                dir.deleteRecursively()
        }
    }

    fun observe(context: Context, doc: Long? = null) =
        WorkManager.getInstance(context).getWorkInfosByTagFlow(doc?.let(::name) ?: TAG).map { jobs ->
            val active = jobs.filterNot { it.state.isFinished }
            val job = active.firstOrNull { it.state == WorkInfo.State.RUNNING } ?: active.firstOrNull()
            if (job == null) "" else {
                val count = if (active.size > 1) " ×" + active.size else ""
                val stage = job.progress.getString("stage")
                when {
                    job.state != WorkInfo.State.RUNNING && job.runAttemptCount > 0 -> "等待重试"
                    job.state != WorkInfo.State.RUNNING -> "排队中"
                    stage != null -> stage
                    job.tags.contains(RebuildWorker::class.java.name) -> "准备重建"
                    else -> "文字识别"
                } + count
            }
        }
}

private val albumQueue = kotlinx.coroutines.sync.Mutex()

class RebuildWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context,params) {


    override suspend fun doWork(): Result {
        val repair = inputData.getBoolean("repair",false)
        val local = inputData.getBoolean("local", false)
        val doc = inputData.getLong("doc",-1)
        val store = (applicationContext as DataContainerOwner).container.pages
        val dir = File(applicationContext.cacheDir,"rebuild-$id")
        val trace = OcrTrace(applicationContext, id, OcrEngine.Vision,
            if (repair) "Repair" else if (local) "Local rebuild" else "PC rebuild")
        trace.event("worker attempt=$runAttemptCount profile=" + inputData.getString("profile").orEmpty())
        var page = 0
        var retry = false
        return try {
            promoteIfVisible()
            trace.event("waiting_album_queue")
            albumQueue.withLock {
                trace.event("album_started")
                val target = store.rebuildDocument(doc,dir,inputData.getString("pin").orEmpty(),inputData.getString("host").orEmpty(), inputData.getBoolean("masked",false), inputData.getBoolean("subset",false), local, inputData.getString("profile"),repair,inputData.getBoolean("original",false),inputData.getBoolean("force",false),trace,inputData.getBoolean("regions",false)) { current,total ->
                    trace.event(if (current > total) "saving" else "page $current/$total")
                    page = current
                    val stage = if (current > total) "保存中" else if (repair) "本机修复 $current/$total" else (if (local) "本机 " + inputData.getString("profile").orEmpty() else "PC") + " 重建 $current/$total"
                    setProgress(workDataOf("stage" to stage))
                }
                trace.event("waiting_render")
                store.awaitRenders(target)
                if (repair) {
                    val reports = dir.listFiles().orEmpty().filter { it.name.startsWith("uv-") && it.extension == "status" }
                    val applied = reports.count { RepairOutcome.valueOf(it.readText()) != RepairOutcome.UNCHANGED }
                    trace.event("flattened=$applied total=${reports.size}")
                    withContextToast("应用展平 $applied 页，未展平 ${reports.size-applied} 页。请在副本查看详情")
                } else withContextToast("重建完成，可在原文件夹查看新文档")
                trace.event("completed")
                Result.success(workDataOf("target" to target))
            }
        } catch (e: CancellationException) {
            trace.event("cancelled")
            retry = !isStopped
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ScannerRebuild","document=$doc page=$page attempt=$runAttemptCount",e)
            retry = (e is java.io.IOException && runAttemptCount < 3) ||
                (local && e is kotlinx.coroutines.channels.ClosedReceiveChannelException && runAttemptCount < 1)
            trace.event("failed page=$page retry=$retry type=${e.javaClass.simpleName} cause=${e.cause?.javaClass?.simpleName}")
            if (retry) Result.retry() else {
                withContextToast(if (repair) "本机修复失败，原图集已保留（进度 $page）" else if (local) "本机重建失败，请检查离线模型和存储空间（进度 $page）" else "重建失败，请检查电脑连接及存储空间（进度 $page）")
                Result.failure()
            }
        } finally {
            if (!retry && !isStopped) dir.deleteRecursively()
        }
    }

    private suspend fun withContextToast(message: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        android.widget.Toast.makeText(applicationContext,message,android.widget.Toast.LENGTH_LONG).show()
    }
}
