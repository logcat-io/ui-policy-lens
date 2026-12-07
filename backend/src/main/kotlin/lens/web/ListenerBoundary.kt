package lens.web

import org.apache.catalina.connector.Connector
import org.apache.catalina.connector.Request
import org.apache.catalina.connector.Response
import org.apache.catalina.valves.ValveBase
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory
import org.springframework.boot.web.server.WebServerFactoryCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.net.InetAddress

private const val INTERNAL_PREFIX = "/api/internal"

/**
 * SEC-02: 같은 Tomcat이 공개·내부 connector를 갖고, 요청이 들어온 소켓의 local port로만 경계를 정한다.
 * Host·Origin·forwarded 헤더는 보지 않는다. `lens.internal-port`가 비어 있으면 개발용 단일 포트다.
 */
@Configuration
class ListenerBoundaryConfig {

    @Bean
    fun internalListener(
        @Value("\${lens.internal-port:}") raw: String,
        @Value("\${server.address:}") address: String,
        @Value("\${lens.public-origin:}") publicOrigin: String,
        @Value("\${lens.internal-hosts:}") internalHosts: String,
        @Value("\${lens.enforce-hosts:false}") enforceHosts: Boolean,
        @Value("\${lens.security-headers:false}") headers: Boolean,
        @Value("\${lens.hsts:false}") hsts: Boolean,
    ): WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
        val internal = parseInternalPort(raw)
        return WebServerFactoryCustomizer { factory ->
            if (internal == null) return@WebServerFactoryCustomizer
            check(factory.port != internal) { "lens.internal-port must differ from server.port" }
            val connector = Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL).apply {
                port = internal
                if (address.isNotBlank()) setProperty("address", InetAddress.getByName(address).hostAddress)
            }
            factory.addAdditionalConnectors(connector)
            val hosts = if (!enforceHosts) null else HostPolicy(
                publicHosts = DeployGuard.publicHosts(publicOrigin),
                internalHosts = internalHosts.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
            )
            factory.addContextValves(PortBoundaryValve(internal, hosts, headers, hsts))
        }
    }

    companion object {
        /** 비어 있으면 null(개발 단일 포트). 값이 있으면 1..65535 정수여야 한다. */
        fun parseInternalPort(raw: String): Int? {
            if (raw.isBlank()) return null
            val port = raw.trim().toIntOrNull()
            require(port != null && port in 1..65535) { "lens.internal-port is invalid" }
            return port
        }
    }
}

/**
 * 인증·본문 읽기·controller 앞에서 한 번 분류한다. 내부 dispatch(forward/error)는 이 valve를 다시 지나지 않는다.
 * 모호한 경로는 둘 중 어느 쪽 해석으로도 handler에 닿지 않게 400으로 끊는다.
 */
class HostPolicy(val publicHosts: Set<String>, val internalHosts: Set<String>)

class PortBoundaryValve(
    private val internalPort: Int,
    private val hosts: HostPolicy? = null,
    private val headers: Boolean = false,
    private val hsts: Boolean = false,
) : ValveBase(true) {

    override fun invoke(request: Request, response: Response) {
        val raw = request.requestURI ?: ""
        val lowered = raw.lowercase()
        if (ambiguous(raw, lowered)) return reject(request, response, 400)
        val path = request.decodedRequestURI ?: raw
        val isInternalPort = request.localPort == internalPort
        val internalPath = path == INTERNAL_PREFIX || path.startsWith("$INTERNAL_PREFIX/")
        val resembles = path.lowercase().let { it == INTERNAL_PREFIX || it.startsWith("$INTERNAL_PREFIX/") }
        val host = request.getHeader("Host")?.lowercase()
        val hostRejected = hosts != null && !(path == "/healthz" && !isInternalPort) &&
            host !in (if (isInternalPort) hosts.internalHosts else hosts.publicHosts)
        when {
            isInternalPort && !internalPath -> reject(request, response, 404)
            !isInternalPort && resembles -> reject(request, response, 404)
            hostRejected -> reject(request, response, 400)
            else -> next.invoke(request, response)
        }
    }

    private fun ambiguous(raw: String, lowered: String) =
        raw.any { it == ';' || it == '\\' || it == '\u0000' } ||
            lowered.contains("%2f") || lowered.contains("%5c") || lowered.contains("%2e") ||
            lowered.contains("%00") || lowered.contains("%25") || lowered.contains("%3b") ||
            raw.contains("//") || raw.split('/').any { it == "." || it == ".." } ||
            raw.contains("%") && Regex("%(?![0-9a-fA-F]{2})").containsMatchIn(raw)

    private fun reject(request: Request, response: Response, status: Int) {
        response.status = status
        response.setContentLength(0)
        if (headers) SecurityHeaders.apply(response, hsts && request.localPort != internalPort)
    }
}

/** 고정 상태만. key·환경·DB 상세는 없다. */
@RestController
class HealthController {
    @GetMapping("/healthz", produces = ["application/json"])
    fun health() = """{"status":"ok"}"""
}
