package dev.olaf.oscanner.core.data

import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Single writer in the app process. All pages and retries share one job file. */
object RunLogs {
    private val writer = Executors.newSingleThreadExecutor()
    private fun directory(context: Context) = File(context.noBackupFilesDir, "diagnostics")

    internal fun append(context: Context, id: UUID, kind: String, event: String) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        writer.execute {
            runCatching {
                val dir = directory(app)
                val date = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.ROOT)
                    .format(java.util.Date(now))
                val header = if (!File(dir, "$id.txt").exists()) {
                    @Suppress("DEPRECATION")
                    val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
                    "$date  $kind\napp=$version Android=${Build.VERSION.SDK_INT} ${Build.MANUFACTURER} ${Build.MODEL} " +
                        "abi=${Build.SUPPORTED_ABIS.firstOrNull()} cores=${Runtime.getRuntime().availableProcessors()}\n"
                } else ""
                write(dir, id, header + "${date.takeLast(12)} uptimeMs=$elapsed $event\n")
            }.onFailure { android.util.Log.w("RunLogs", it.javaClass.simpleName) }
        }
    }

    @Synchronized internal fun write(dir: File, id: UUID, text: String) {
        dir.mkdirs()
        val file = File(dir, "$id.txt")
        file.appendText(text)
        entries(dir).filterNot { it == file }.drop(9).forEach { it.delete() }
    }

    internal fun entries(dir: File) = dir.listFiles().orEmpty().filter { it.extension == "txt" }
        .sortedByDescending { it.lastModified() }

    @Synchronized fun list(context: Context) = entries(directory(context)).map {
        it to it.bufferedReader().use { reader -> reader.readLine().orEmpty() }
    }

    @Synchronized fun snapshot(context: Context, file: File): File {
        require(file.parentFile == directory(context))
        val out = File(context.cacheDir, "exports/log-${UUID.randomUUID()}/diagnostics.txt")
        out.parentFile?.mkdirs()
        return file.copyTo(out)
    }
}
