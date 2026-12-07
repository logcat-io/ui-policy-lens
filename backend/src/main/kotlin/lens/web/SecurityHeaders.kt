package lens.web

import org.apache.catalina.connector.Response

/** T5 공개 기본 헤더. 필요한 directive만 추가한다. unsafe-inline·wildcard로 풀지 않는다. */
object SecurityHeaders {
    const val CSP = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; font-src 'self'; " +
        "connect-src 'self'; media-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'"

    /** E2에서 실제 HTTPS를 확인한 뒤에만 켠다. includeSubDomains·preload는 넣지 않는다. TLS를 edge가 끝내도 나가도록 앱이 직접 쓴다. */
    const val HSTS = "max-age=31536000"

    private val base = linkedMapOf(
        "Content-Security-Policy" to CSP,
        "Referrer-Policy" to "no-referrer",
        "X-Content-Type-Options" to "nosniff",
        "X-Frame-Options" to "DENY",
        "Permissions-Policy" to "camera=(), microphone=(), geolocation=()",
    )

    fun values(hsts: Boolean): Map<String, String> = if (hsts) base + ("Strict-Transport-Security" to HSTS) else base

    fun apply(response: Response, hsts: Boolean) = values(hsts).forEach { (name, value) -> response.setHeader(name, value) }
}
