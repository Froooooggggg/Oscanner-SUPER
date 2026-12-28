package dev.olaf.oscanner.core.ocr

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** A language Tesseract can read, by its tessdata code. */
data class OcrLanguage(val code: String, val name: String, val installed: Boolean, val bundled: Boolean)

/**
 * Recognition models in `files/tessdata`. English and Simplified Chinese ship in the APK; the others download only
 * when someone asks for them, from the official tessdata_fast repository (Apache-2.0). That
 * download is the only network request the app makes (PLAN.md §5.7).
 */
class Languages(context: Context) {

    private val appContext = context.applicationContext
    /** Tesseract wants the parent of the `tessdata` folder. */
    val dataPath: String = appContext.filesDir.path
    private val dir = File(appContext.filesDir, "tessdata")

    fun isInstalled(code: String) = File(dir, "$code.traineddata").let { it.exists() && it.length() > 0 } ||
        (code in BUNDLED)

    fun list(): List<OcrLanguage> {
        val locale = Locale.getDefault()
        return CATALOG.map { code ->
            OcrLanguage(code, displayName(code, locale), installed = isInstalled(code), bundled = code in BUNDLED)
        }.sortedWith(compareBy<OcrLanguage> { !it.bundled }.thenBy { it.name })
    }

    /** Publish only complete files, even if several readers start simultaneously. */
    fun ensureBundled(codes: List<String>) = synchronized(BUNDLED) {
        dir.mkdirs()
        for (code in BUNDLED.intersect(codes.toSet())) {
            val target = File(dir, "$code.traineddata")
            if (target.length() > 0) continue
            val temp = File.createTempFile("$code-", ".part", dir)
            try {
                appContext.assets.open("tessdata/${target.name}").use { input ->
                    temp.outputStream().use { input.copyTo(it) }
                }
                check(temp.length() > 0 && temp.renameTo(target)) { "Cannot install $code" }
            } finally {
                temp.delete()
            }
        }
    }

    /** Downloads one model. [onProgress] gets 0…1 when the size is known. */
    suspend fun download(code: String, onProgress: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
        require(code in CATALOG) { "Unknown language $code" }
        dir.mkdirs()
        if (code in BUNDLED) return@withContext ensureBundled(listOf(code))
        val (length, expected) = checkNotNull(DOWNLOADS[code])
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val temp = File.createTempFile("$code-", ".part", dir)
        val connection = URL("$SOURCE/$code.traineddata").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            check(connection.responseCode == HttpURLConnection.HTTP_OK) { "Download failed: HTTP ${connection.responseCode}" }
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        check(done <= length) { "Unexpected language data length" }
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
            check(temp.length() == length && digest.digest().joinToString("") { "%02x".format(it) } == expected) {
                "Language data did not match the pinned version"
            }
            check(temp.renameTo(File(dir, "$code.traineddata"))) { "Couldn't save $code" }
        } finally {
            connection.disconnect()
            temp.delete()
        }
    }

    fun remove(code: String) {
        if (code in BUNDLED) return
        File(dir, "$code.traineddata").delete()
    }

    private fun displayName(code: String, locale: Locale): String {
        val tag = TAGS[code] ?: code
        return Locale.forLanguageTag(tag).getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }.ifBlank { code }
    }

    companion object {
        const val ENGLISH = "eng"
        private val BUNDLED = setOf(ENGLISH, "chi_sim")
        private const val SOURCE = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/87416418657359cb625c412a48b6e1d6d41c29bd"
        private val DOWNLOADS = mapOf(
            "deu" to Pair(1525436L, "19d219bbb6672c869d20a9636c6816a81eb9a71796cb93ebe0cb1530e2cdb22d"),
            "fra" to Pair(1130365L, "ced037562e8c80c13122dece28dd477d399af80911a28791a66a63ac1e3445ca"),
            "spa" to Pair(2294433L, "6f2e04d02774a18f01bed44b1111f2cd7f3ba7ac9dc4373cd3f898a40ea6b464"),
            "ita" to Pair(2701314L, "b8f89e1e785118dac4d51ae042c029a64edb5c3ee42ef73027a6d412748d8827"),
            "por" to Pair(1982756L, "c4932b937207a9514b7514d518b931a99938c02a28a5a5a553f8599ed58b7deb"),
            "nld" to Pair(6050296L, "ced0e5e046a84c908a6aa7accbef9a232c4a5d9a8276691b81c6ee64d02963f6"),
            "pol" to Pair(4765518L, "c4476cdbc0e33d898d32345122b7be1cbf85ace15f920f06c7714756e1ef79b2"),
            "ces" to Pair(3795684L, "934bcaf97ef3348413263331131c9fa7f55f30db333c711929c124fb635f7e1b"),
            "slk" to Pair(4427661L, "fbcc400a9c74c6a13d922fcb1211b655d1b165387b675ed75cd2dbd756b974a5"),
            "hun" to Pair(5296273L, "35067e7cfe102dcdc953f9a758fdfaa6296b17a1ee6d874ee780fa306430b9fb"),
            "ron" to Pair(2376323L, "9adfde6b51ba4b97efd10ea37c3070fd3fc2bad7815e81f5c3c198cd96216cc9"),
            "swe" to Pair(4167034L, "f7304988d41f833efebcc2d529df54b1903ecebbc3da1faabd19a0fddd4fe586"),
            "dan" to Pair(2580059L, "acb1fd074487a31d1294fcdfd7d7c673467ffd8aeacb2ccd61ebcbf04eb4e2fa"),
            "nor" to Pair(3610079L, "0451eb4f8049ae78196806bf878a389a2f40f1386fe038568cf4441226ba6ef2"),
            "fin" to Pair(7865732L, "61a04cd62b507c3d9ae0e1cda399e6715ebf49dea9df47897c8acdcd3bd3e13c"),
            "tur" to Pair(4550554L, "7393381111e1152420fc4092cb44eef4237580d21b92bf30d7d221aad192c6b7"),
            "ell" to Pair(1419514L, "4fba8a0b461038d51f1c20d043d4f2ac38c4e778f1b90830847f7bd8fa3ba726"),
            "rus" to Pair(3861738L, "e16e5e036cce1d9ec2b00063cf8b54472625b9e14d893a169e2b0dedeb4df225"),
            "ukr" to Pair(3825102L, "d59e53e2bded32f4445f124b4b00240fcac7e8044c003ab822ccb94f0b3db59b"),
            "bul" to Pair(1675212L, "aebc9b0fcc8cfaf8a9f38a02bb7b85052bd850744696a2c11cf0081820e5b21e"),
            "srp" to Pair(2149931L, "aa41ae3d9cc705e60d398ab38a5c3cc8b772c0d420c7d4f0859beb13d0e321b6"),
            "hrv" to Pair(4103348L, "9e515d9832ce259dbab550b1cc6b998f8b929faf2edacaaca981b05adb130571"),
            "slv" to Pair(3003829L, "b937632c17ce5fdf20535d25feec044da10a0c4c8234f4302d5606fd671cf60d"),
            "ara" to Pair(1432056L, "e3206d3dc87fd50c24a0fb9f01838615911d25168f4e64415244b67d2bb3e729"),
            "heb" to Pair(961404L, "11f9e43ab227f786352a50f75c94c2e9906f1baba86d93276da19da7ce0904db"),
            "fas" to Pair(431500L, "db1c0a91208aff00d3cf1ed2c1d23f76419afd5f024688b4f71adc3f2ce4a505"),
            "hin" to Pair(1122751L, "4c73ffc59d497c186b19d1e90f5d721d678ea6b2e277b719bee4e2af12271825"),
            "ben" to Pair(855841L, "31163084c279aaebd376216f0c3d5c17ad4b5fee8db49dae79c20000b5de5964"),
            "tam" to Pair(3237963L, "d02fbec24be4b07e32e80d0ccfc3b6b67a3c5d61c9d0a7c8532677990912c6ec"),
            "tha" to Pair(1072600L, "294227cc2d1292b0acb28d61d4115c88252b96d466ca90b417cf4cf0c67bf07c"),
            "vie" to Pair(531275L, "79df64caf7bcfb2a27df5042ecb6121e196eada34da774956995747636d5bfa1"),
            "ind" to Pair(1122661L, "69786901da87ab8766c1ea7fbb10b28f2110c14da3f6c8f2735df131fba95d88"),
            "msa" to Pair(1747801L, "e41a3e5febfec50c90371eb1cbb17a48b10cad387900e3420b1f134c1b766cba"),
            "fil" to Pair(1841715L, "2b17f68014ab44b88b5e2334ebcd0ce0090d9af7c6fbef6fab22e0bbd9a934dd"),
            "chi_tra" to Pair(2366642L, "529c5b5797d64b126065cd55f2bb4c7fd7b15790798091b1ff259941a829330b"),
            "jpn" to Pair(2471260L, "1f5de9236d2e85f5fdf4b3c500f2d4926f8d9449f28f5394472d9e8d83b91b4d"),
            "kor" to Pair(1677415L, "6b85e11d9bbf07863b97b3523b1b112844c43e713df8b66418a081fd1060b3b2"),
        )

        /** tessdata codes → BCP 47, for names in the user's language. */
        private val TAGS = mapOf(
            "eng" to "en", "deu" to "de", "fra" to "fr", "spa" to "es", "ita" to "it", "por" to "pt",
            "nld" to "nl", "pol" to "pl", "ces" to "cs", "slk" to "sk", "hun" to "hu", "ron" to "ro",
            "swe" to "sv", "dan" to "da", "nor" to "no", "fin" to "fi", "tur" to "tr", "ell" to "el",
            "rus" to "ru", "ukr" to "uk", "bul" to "bg", "srp" to "sr", "hrv" to "hr", "slv" to "sl",
            "ara" to "ar", "heb" to "he", "fas" to "fa", "hin" to "hi", "ben" to "bn", "tam" to "ta",
            "tha" to "th", "vie" to "vi", "ind" to "id", "msa" to "ms", "fil" to "fil",
            "chi_sim" to "zh-Hans", "chi_tra" to "zh-Hant", "jpn" to "ja", "kor" to "ko",
        )
        val CATALOG: List<String> = TAGS.keys.toList()
    }
}
