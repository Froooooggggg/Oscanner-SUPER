package dev.olaf.oscanner.core.ocr

import android.content.Context
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Only accept the two pinned weights. Never use a ZIP name as a path. */
class VisionPack(context: Context, private val requested: String? = null) {
    private val preferences = context.getSharedPreferences("vl",0)
    private val original = File(context.noBackupFilesDir, "paddle-vl-1.8")
    private val mobile = File(context.noBackupFilesDir, "paddle-vl-1.8-q8")
    private fun complete(dir: File, pair: List<Weight>) = pair.all { File(dir, it.name).length() == it.size }
    private val variants = linkedMapOf(
        "Q8 / Q8" to (mobile to q8),
        "Q8 / Q5_K_M" to (File(original.parentFile,"paddle-vl-1.8-q8-q5") to q5),
        "Q6 mix / Q4_K_M" to (File(original.parentFile,"paddle-vl-1.8-q6-q4") to q4),
        "BF16" to (original to weights)
    )
    fun profiles() = variants.filter { (_,v) -> complete(v.first,v.second) }.keys.toList()
    val active: String get() {
        if (requested != null) return requested
        val available = profiles()
        return preferences.getString("profile",null)?.takeIf { it in available }
            ?: available.firstOrNull() ?: "BF16"
    }
    fun select(profile: String) {
        require(profile in profiles())
        preferences.edit().putString("profile",profile).apply()
    }
    val quantized get() = active != "BF16" && installed
    internal val directory get() = variants.getValue(active).first
    val installed get() = variants[active]?.let { complete(it.first,it.second) } == true

    suspend fun install(progress: (Long) -> Unit = {}, open: () -> InputStream) = withContext(Dispatchers.IO) {
        installLock.withLock {
            val staging = File(directory.parentFile, "paddle-vl-1.8.part")
            staging.deleteRecursively()
            check(staging.mkdir())
            try {
                val remaining = weights.map { it.name }.toMutableSet()
                var pairs = variants.values.map { it.second }
                var written = 0L
                var reported = 0L
                ZipInputStream(open().buffered()).use { zip ->
                    val buffer = ByteArray(256 * 1024)
                    while (remaining.isNotEmpty()) {
                        val entry = checkNotNull(zip.nextEntry)
                        check(remaining.remove(entry.name))
                        val candidates = pairs.map { pair -> pair.single { it.name == entry.name } }
                        val limit = candidates.maxOf { it.size }
                        val digest = MessageDigest.getInstance("SHA-256")
                        var total = 0L
                        File(staging, candidates.first().name).outputStream().use { output ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = zip.read(buffer)
                                if (n < 0) break
                                total += n
                                check(total <= limit)
                                digest.update(buffer, 0, n)
                                output.write(buffer, 0, n)
                                written += n
                                if (written - reported >= 4_000_000L) {
                                    reported = written
                                    progress(written)
                                }
                            }
                        }
                        val verified = Weight(entry.name, total, digest.digest().joinToString("") { "%02x".format(it) })
                        pairs = pairs.filter { verified in it }
                        check(pairs.isNotEmpty())
                    }
                }
                val pair = pairs.single()
                val profile = variants.entries.single { it.value.second == pair }
                val target = profile.value.first
                if (!complete(target, pair)) {
                    if (target.exists()) check(target.deleteRecursively())
                    check(staging.renameTo(target))
                }
                if (profile.key != "BF16" || !quantized) select(profile.key)
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    private data class Weight(val name: String, val size: Long, val hash: String)
    private companion object {
        val installLock = Mutex()
        val q8 = listOf(
            Weight("model.gguf", 498318880, "b1c7f07585c9e168379b17596a07d005435e9d1646943152f7070f657a916108"),
            Weight("mmproj.gguf", 597575680, "ee1be23f799e53a7fc87e41bfcb34054c2836e93212c359da311abdaa4a78d4a"),
        )
        val q5 = listOf(
            Weight("model.gguf", 341476896, "63dba5cc77dd916bcd5a2ca37d548f36c6715afaeb6dd1bc68c623f2ed7b89b2"),
            q8.last(),
        )
        val q4 = listOf(
            Weight("model.gguf", 300221984, "fbce17d05967a45dac61e902fc4f05b6a1f15579d2e7df0630bd29d0f1460fa2"),
            Weight("mmproj.gguf", 591290368, "24e1bdcd0dfd1f1d4b429dc69a45aa06ee0340bff97dfc358fbeee96b9edbb55"),
        )
        val weights = listOf(
            Weight("model.gguf", 935768736, "01583c92c074f87c87b6b79f40097848fdc79c752eb312dd77dfed4af61414ac"),
            Weight("mmproj.gguf", 881770560, "7562bdda11508e21e988791409a01b2e65a7e7dd97d8ecd5baec475ec76ab567"),
        )
    }
}
