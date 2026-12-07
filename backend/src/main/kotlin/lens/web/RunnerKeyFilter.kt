package lens.web

import jakarta.servlet.FilterChain
import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter
import java.io.ByteArrayInputStream
import java.security.MessageDigest

private const val KEY_HEADER = "X-Lens-Runner-Key"

/** 증거 200,000자(한글 3바이트)와 캡처 base64 2,000,000자를 담고 남는 크기다. */
private const val MAX_BODY_BYTES = 3_000_000

/**
 * 내부 검사 API 전체의 인증. 본문을 읽기 전에 key를 보고, 설정이 없거나 틀리면 없는 경로처럼 404다.
 * 통과한 본문은 실제로 읽은 바이트로 제한한다. Content-Length가 없는 요청도 같다.
 */
class RunnerKeyFilter(private val key: String) : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest) =
        request.servletPath.let { it != "/api/internal" && !it.startsWith("/api/internal/") }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val given = request.getHeader(KEY_HEADER)
        if (key.isBlank() || given == null || !MessageDigest.isEqual(key.toByteArray(), given.toByteArray())) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND)
            return
        }
        val body = request.inputStream.readNBytes(MAX_BODY_BYTES + 1)
        if (body.size > MAX_BODY_BYTES) {
            response.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE)
            return
        }
        chain.doFilter(BufferedBody(request, body), response)
    }

    private class BufferedBody(request: HttpServletRequest, private val body: ByteArray) :
        HttpServletRequestWrapper(request) {

        private val stream = object : ServletInputStream() {
            private val source = ByteArrayInputStream(body)
            override fun read() = source.read()
            override fun read(target: ByteArray, offset: Int, length: Int) = source.read(target, offset, length)
            override fun isFinished() = source.available() == 0
            override fun isReady() = true
            override fun setReadListener(listener: ReadListener) = throw UnsupportedOperationException()
        }

        override fun getInputStream() = stream
        override fun getReader() = stream.bufferedReader(Charsets.UTF_8)
    }
}
