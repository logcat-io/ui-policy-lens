package lens.web

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter
import java.net.URI

/**
 * D29: 상태를 바꾸는 요청은 Origin이 이 앱과 같아야 한다. 없거나 `null`이어도 거부한다.
 * TLS를 앞에서 끝내는 배포에서는 `lens.public-origin`(LENS_PUBLIC_ORIGIN)을 지정한다.
 */
class OriginCheckFilter(private val publicOrigin: String?) : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest) =
        request.method in SAFE_METHODS || request.servletPath.startsWith("/api/internal/")

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val expected = publicOrigin ?: originOf(request)
        if (request.getHeader("Origin") != expected) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN)
            return
        }
        chain.doFilter(request, response)
    }

    private fun originOf(request: HttpServletRequest): String {
        val url = URI.create(request.requestURL.toString())
        return "${url.scheme}://${url.authority}"
    }

    private companion object {
        val SAFE_METHODS = setOf("GET", "HEAD", "OPTIONS", "TRACE")
    }
}
