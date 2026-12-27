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
    fun enqueue(context: Context, doc: Long, strokes: List<IgnoreInk>, ids: Set<Long>, local: Boolean, repair: Boolean = false, original: Boolean = false) {
        val pin = if (local) "" else dev.olaf.oscanner.core.ocr.PcPair.load(context).pin
        val job = OneTimeWorkRequestBuilder<RebuildWorker>()
            .addTag(TAG).addTag(name(doc))
            .setInputData(workDataOf("repair" to repair,"original" to original,"doc" to doc,"local" to local,"profile" to if (local && !repair) dev.olaf.oscanner.core.ocr.VisionPack(context).active else null,"pin" to pin,"masked" to strokes.isNotEmpty(),"subset" to true))
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS).build()
        require(ids.isNotEmpty())
        val dir = File(context.cacheDir,"rebuild-"+job.id).apply { mkdirs() }
        File(dir,"scope").writeText(ids.joinToString(","))
        if (strokes.isNotEmpty()) IgnoreMask.save(File(context.cacheDir,"rebuild-"+job.id), strokes)
        WorkManager.getInstance(context).enqueueUniqueWork(name(doc), ExistingWorkPolicy.KEEP, job)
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
        var page = 0
        var retry = false
        return try {
            promoteIfVisible()
            albumQueue.withLock {
                val target = store.rebuildDocument(doc,dir,inputData.getString("pin").orEmpty(), inputData.getBoolean("masked",false), inputData.getBoolean("subset",false), local, inputData.getString("profile"),repair,inputData.getBoolean("original",false)) { current,total ->
                    page = current
                    val stage = if (current > total) "保存中" else if (repair) "本机修复 $current/$total" else (if (local) "本机 " + inputData.getString("profile").orEmpty() else "PC") + " 重建 $current/$total"
                    setProgress(workDataOf("stage" to stage))
                }
                withContextToast(if (repair) "修复完成，原图集已保留" else "重建完成，可在原文件夹查看新文档")
                Result.success(workDataOf("target" to target))
            }
        } catch (e: CancellationException) {
            retry = !isStopped
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ScannerRebuild","document=$doc page=$page attempt=$runAttemptCount",e)
            retry = (e is java.io.IOException && runAttemptCount < 3) ||
                (local && e is kotlinx.coroutines.channels.ClosedReceiveChannelException && runAttemptCount < 1)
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
