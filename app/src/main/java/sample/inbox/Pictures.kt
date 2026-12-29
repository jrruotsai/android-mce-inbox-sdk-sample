package sample.inbox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** Only static, public PNGs reviewed by the host. Leave empty until exact URLs and digests are approved. */
private val catalog = emptyMap<String, String>()

internal fun approvedPicture(url: String, approved: Map<String, String> = catalog): String? {
    val hash = approved[url]?.takeIf { it.matches(Regex("[a-f0-9]{64}")) } ?: return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host == null || uri.rawUserInfo != null || uri.port != -1 ||
        uri.rawQuery != null || uri.rawFragment != null || uri.normalize() != uri ||
        !uri.rawPath.matches(Regex("/[A-Za-z0-9_/-]+[.]png"))) return null
    return hash
}

/** IO worker only. Never open a browser, send member data, follow a redirect or decode HTML. */
internal fun readPicture(url: String): Bitmap? = runCatching {
    val expected = approvedPicture(url) ?: return null
    if (java.net.CookieHandler.getDefault() != null) return null
    val connection = URI(url).toURL().openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 4500
        connection.readTimeout = 4500
        if (connection.responseCode != 200 || connection.contentType != "image/png" ||
            connection.contentLengthLong !in 1L..524288L) return null
        val bytes = ByteArray(connection.contentLength)
        java.io.DataInputStream(connection.inputStream).use { it.readFully(bytes) }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        if (digest != expected) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outMimeType != "image/png" || bounds.outWidth !in 1..1536 ||
            bounds.outHeight !in 1..1536) return null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } finally {
        connection.disconnect()
    }
}.getOrNull()
