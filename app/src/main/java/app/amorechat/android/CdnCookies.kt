package app.amorechat.android

import android.webkit.CookieManager
import android.webkit.WebView
import java.net.URI

/** In-memory CDN proof only. Call captureAfterManualVerification from the manually opened WebView UI. */
object CdnCookies {
    internal class Proof(val cookie: String, val userAgent: String) {
        override fun toString(): String = "CdnProof[redacted]"
    }
    @Volatile private var proof: Proof? = null

    // Must run on the WebView/UI thread, after the user finishes verification. No WebView is created here.
    fun captureAfterManualVerification(webView: WebView): Boolean {
        val current = webView.url ?: return false
        if (!exactServerOrigin(current)) return false
        val ua = webView.settings.userAgentString.orEmpty()
        val cookies = CookieManager.getInstance().getCookie("$BACKEND_ORIGIN/").orEmpty()
        val filtered = filter(cookies, ua)
        proof = filtered
        return filtered != null
    }

    /** Does not read or erase unrelated WebView/account cookies. No proof survives process death. */
    fun clear() { proof = null }
    internal fun snapshot(): Proof? = proof

    internal fun filter(raw: String, userAgent: String): Proof? {
        if (raw.length > 32_768 || userAgent.isBlank() || userAgent.length > 1024 ||
            userAgent.any { it.code !in 32..126 }) return null
        val kept = LinkedHashMap<String, String>()
        for (part in raw.split(';')) {
            val pair = part.trim().split('=', limit = 2)
            if (pair.size != 2 || pair[0] !in setOf("guard", "guarddata")) continue
            val value = pair[1]
            if (pair[0] in kept || value.isEmpty() || value.length > 4096 ||
                value.any { it.code !in 33..126 || it in ";,\"\\" }) return null
            kept[pair[0]] = value
        }
        if (kept.isEmpty()) return null
        return Proof(kept.entries.joinToString("; ") { "${it.key}=${it.value}" }, userAgent)
    }
}

internal fun exactServerOrigin(raw: String): Boolean = try {
    val uri = URI(raw)
    uri.scheme in setOf("http", "https") && uri.host.equals(BACKEND_HOST, true) &&
        uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443) &&
        raw.none { it.isWhitespace() || it.isISOControl() || it == '\\' }
} catch (_: Exception) { false }
