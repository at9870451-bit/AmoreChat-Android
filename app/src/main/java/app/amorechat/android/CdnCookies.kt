package app.amorechat.android

import android.webkit.CookieManager
import android.webkit.WebView

/** In-memory CDN proof only. Call captureAfterManualVerification from the manually opened WebView UI. */
object CdnCookies {
    internal class Proof(val cookie: String, val userAgent: String) {
        override fun toString(): String = "CdnProof[redacted]"
    }
    @Volatile private var proofs: Map<BackendOrigin, Proof> = emptyMap()

    // Must run on the WebView/UI thread, after the user finishes verification. No WebView is created here.
    internal fun captureAfterManualVerification(webView: WebView, origin: BackendOrigin): Boolean {
        val current = webView.url ?: return false
        if (BackendOrigin.ofUrl(current) != origin) return false
        val ua = webView.settings.userAgentString.orEmpty()
        val cookies = CookieManager.getInstance().getCookie("${origin.url}/").orEmpty()
        val filtered = filter(cookies, ua)
        proofs = if (filtered == null) proofs - origin else proofs + (origin to filtered)
        return filtered != null
    }

    /** Does not read or erase unrelated WebView/account cookies. No proof survives process death. */
    fun clear() { proofs = emptyMap() }
    internal fun snapshot(origin: BackendOrigin): Proof? = proofs[origin]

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
