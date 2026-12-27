package dev.olaf.oscanner.core.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.io.File

enum class LongTarget { Album, Gallery, Pdf }

internal object Gallery {
    fun save(context: Context, files: List<File>) {
        val resolver = context.contentResolver
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val created = mutableListOf<android.net.Uri>()
        try {
            files.forEachIndexed { index,file ->
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, file.nameWithoutExtension+"-"+(index+1)+".jpg")
                    put(MediaStore.MediaColumns.MIME_TYPE,"image/jpeg")
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.MediaColumns.RELATIVE_PATH,"Pictures/Oscanner")
                        put(MediaStore.MediaColumns.IS_PENDING,1)
                    }
                }
                val uri = checkNotNull(resolver.insert(images,values))
                created.add(uri)
                checkNotNull(resolver.openOutputStream(uri)).use { out -> file.inputStream().use { it.copyTo(out) } }
            }
            if (Build.VERSION.SDK_INT >= 29) created.forEach {
                check(resolver.update(it,ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) },null,null)>0)
            }
        } catch (e: Throwable) {
            created.forEach { runCatching { resolver.delete(it,null,null) } }
            throw e
        }
    }
}
