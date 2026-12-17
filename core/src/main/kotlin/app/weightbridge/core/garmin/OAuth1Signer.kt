package app.weightbridge.core.garmin

import okhttp3.HttpUrl
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** OAuth 1.0a HMAC-SHA1 -allekirjoitus (RFC 5849). */
object OAuth1Signer {
    private val random = SecureRandom()

    fun authorizationHeader(
        method: String,
        url: HttpUrl,
        formParams: List<Pair<String, String>>,
        consumerKey: String,
        consumerSecret: String,
        token: String? = null,
        tokenSecret: String? = null,
        nonce: String = newNonce(),
        timestamp: Long = System.currentTimeMillis() / 1000,
    ): String {
        val oauth = buildList {
            add("oauth_consumer_key" to consumerKey)
            add("oauth_nonce" to nonce)
            add("oauth_signature_method" to "HMAC-SHA1")
            add("oauth_timestamp" to timestamp.toString())
            if (token != null) add("oauth_token" to token)
            add("oauth_version" to "1.0")
        }
        val signature = signature(method, url, formParams, oauth, consumerSecret, tokenSecret)
        return "OAuth " + (oauth + ("oauth_signature" to signature))
            .sortedBy { it.first }
            .joinToString(", ") { (k, v) -> "${encode(k)}=\"${encode(v)}\"" }
    }

    internal fun signature(
        method: String,
        url: HttpUrl,
        formParams: List<Pair<String, String>>,
        oauthParams: List<Pair<String, String>>,
        consumerSecret: String,
        tokenSecret: String?,
    ): String {
        val query = (0 until url.querySize).map { url.queryParameterName(it) to (url.queryParameterValue(it) ?: "") }
        val normalized = (query + formParams + oauthParams)
            .map { encode(it.first) to encode(it.second) }
            .sortedWith(compareBy({ it.first }, { it.second }))
            .joinToString("&") { "${it.first}=${it.second}" }
        val defaultPort = if (url.scheme == "https") 443 else 80
        val base = buildString {
            append(url.scheme).append("://").append(url.host.lowercase())
            if (url.port != defaultPort) append(":").append(url.port)
            append(url.encodedPath)
        }
        val baseString = "${method.uppercase()}&${encode(base)}&${encode(normalized)}"
        val key = "${encode(consumerSecret)}&${encode(tokenSecret ?: "")}"
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA1"))
        return Base64.getEncoder().encodeToString(mac.doFinal(baseString.toByteArray(Charsets.UTF_8)))
    }

    fun encode(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') {
                sb.append(ch)
            } else {
                sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 0xF])
            }
        }
        return sb.toString()
    }

    private fun newNonce(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
