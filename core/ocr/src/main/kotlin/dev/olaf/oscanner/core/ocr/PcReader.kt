package dev.olaf.oscanner.core.ocr

import android.content.Context
import android.graphics.Bitmap
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import org.json.JSONObject

/** One paired LAN endpoint. Authenticate the certificate before sending any credentials. */
class PcPair private constructor(val host: String, val pin: String, private val token: String) {
    private fun matches(cert: X509Certificate): Boolean =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) } == pin

    private val trust = object : X509TrustManager {
        override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            throw CertificateException()
        }
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val leaf = chain.firstOrNull() ?: throw CertificateException()
            leaf.checkValidity()
            if (!matches(leaf)) throw CertificateException()
        }
    }

    fun request(jpeg: ByteArray? = null, rebuild: Boolean = false): JSONObject {
        val path = if (jpeg == null) "health" else if (rebuild) "rebuild" else "ocr"
        val connection = URL("https://$host:17862/$path").openConnection(Proxy.NO_PROXY) as HttpsURLConnection
        try {
            connection.sslSocketFactory = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf(trust), null)
            }.socketFactory
            connection.setHostnameVerifier { name, session ->
                name == host && matches(session.peerCertificates.first() as X509Certificate)
            }
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 6000
            connection.readTimeout = if (jpeg == null) 6000 else 255000
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (jpeg != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "image/jpeg")
                connection.setFixedLengthStreamingMode(jpeg.size)
                connection.outputStream.use { it.write(jpeg) }
            }
            val status = connection.responseCode
            if (status == 503 || status == 502) throw java.io.IOException("PC HTTP $status")
            check(status == 200) { "PC HTTP $status" }
            return connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "pc-pair"))
        private fun parse(code: String): PcPair {
            val parts = code.trim().split('/')
            require(parts.size == 3 && parts[1].matches(Regex("[a-f0-9]{64}")) && parts[2].matches(Regex("[a-f0-9]{48}")))
            val ip = parts[0].split('.').map { it.toInt() }
            require(ip.size == 4 && ip.all { it in 0..255 } && ip.joinToString(".") == parts[0])
            require(ip[0] == 10 || ip[0] == 192 && ip[1] == 168 || ip[0] == 172 && ip[1] in 16..31)
            return PcPair(parts[0], parts[1], parts[2])
        }
        fun forget(context: Context) = file(context).delete()
        fun load(context: Context) = parse(file(context).readFully().decodeToString())
        fun connect(context: Context, code: String): Pair<String,String> {
            val pair = if (code.isBlank()) load(context) else parse(code)
            val status = pair.request()
            check(status.getBoolean("online"))
            if (code.isNotBlank()) {
                val target = file(context)
                val stream = target.startWrite()
                try {
                    stream.write(code.trim().toByteArray())
                    target.finishWrite(stream)
                } catch (e: Exception) {
                    target.failWrite(stream)
                    throw e
                }
            }
            return pair.host + " · " + status.getString("model") to pair.pin
        }
    }
}

class PcReader(private val pair: PcPair) : PageReader {
    override fun read(image: Bitmap, onProgress: (Float) -> Unit): OcrResult {
        val ratio = minOf(1f, 2200f / maxOf(image.width, image.height))
        val scaled = Bitmap.createScaledBitmap(image, (image.width * ratio).toInt().coerceAtLeast(1),
            (image.height * ratio).toInt().coerceAtLeast(1), true)
        val output = ByteArrayOutputStream()
        try {
            check(scaled.compress(Bitmap.CompressFormat.JPEG, 94, output))
        } finally {
            if (scaled !== image) scaled.recycle()
        }
        onProgress(0.2f)
        val response = pair.request(output.toByteArray())
        onProgress(0.8f)
        return RebuildResponse.parseResult(response)
    }
    override fun close() = Unit
}

object RebuildResponse {
    fun parseResult(response: JSONObject): OcrResult {
        val text = response.getString("text")
        val turn = response.getInt("turn")
        require(turn in listOf(0, 90, 180, 270))
        val rows = response.getJSONArray("rows")
        val words = List(rows.length()) { index ->
            val row = rows.getJSONArray(index)
            fun coord(i: Int) = row.getDouble(i).toFloat().also { require(it in 0f..1f) }
            OcrWord(row.getString(0), coord(1), coord(2), coord(3), coord(4), coord(5))
        }
        return OcrResult(text, words, rowOrdered = true, turn = turn)
    }
}
