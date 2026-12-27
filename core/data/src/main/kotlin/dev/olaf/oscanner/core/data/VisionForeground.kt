package dev.olaf.oscanner.core.data

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException

/** A request started while visible can remain foreground during local file processing.
 * Background starts may be restricted; those stay scheduled as regular work. */
internal suspend fun androidx.work.CoroutineWorker.promoteIfVisible() {
    val info = ActivityManager.RunningAppProcessInfo()
    ActivityManager.getMyMemoryState(info)
    if (info.importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
    val context = applicationContext
    val channel = if (this is RebuildWorker) "document_rebuild" else "local_ocr"
    val title = if (this is RebuildWorker) "AI 文档重建" else context.getString(R.string.vision_title)
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(channel, title, NotificationManager.IMPORTANCE_LOW))
    val stop = WorkManager.getInstance(context).createCancelPendingIntent(id)
    val notification = Notification.Builder(context, channel)
        .setSmallIcon(android.R.drawable.ic_menu_search)
        .setContentTitle(title)
        .setContentText(if (this is RebuildWorker) "正在重建文档，完成后可在原文件夹查看" else context.getString(R.string.vision_processing))
        .setOngoing(true)
        .setProgress(0, 0, true)
        .addAction(Notification.Action.Builder(null, context.getString(R.string.vision_stop), stop).build())
        .build()
    val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
    try {
        setForeground(ForegroundInfo(id.hashCode().or(1), notification, type))
    } catch (e: CancellationException) {
        throw e
    } catch (_: IllegalStateException) {
        // The activity may have gone into the background during promotion.
    } catch (_: SecurityException) {
        // Some devices independently restrict foreground service starts.
    }
}
