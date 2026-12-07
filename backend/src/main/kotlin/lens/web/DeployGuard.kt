package lens.web

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.Ordered
import org.springframework.web.filter.OncePerRequestFilter
import java.net.URI

/** 배포 profile의 필수 설정. 하나라도 어긋나면 시작하지 않는다. */
@Configuration
@Profile("deploy")
class DeployGuard(
    @Value("\${lens.public-origin:}") private val origin: String,
    @Value("\${lens.internal-port:}") private val internalPort: String,
    @Value("\${lens.runner-key:}") private val runnerKey: String,
    @Value("\${server.servlet.session.cookie.secure:false}") private val secure: Boolean,
    @Value("\${server.forward-headers-strategy:none}") private val forward: String,
    @Value("\${lens.enforce-hosts:false}") private val enforceHosts: Boolean,
    @Value("\${lens.security-headers:false}") private val securityHeaders: Boolean,
) {
    @PostConstruct
    fun validate() {
        publicHosts(origin)
        check(secure) { "deploy requires LENS_SECURE_COOKIE=true" }
        check(ListenerBoundaryConfig.parseInternalPort(internalPort) != null) { "deploy requires lens.internal-port" }
        check(runnerKey.isNotBlank()) { "deploy requires lens.runner-key" }
        check(enforceHosts) { "deploy requires lens.enforce-hosts=true" }
        check(securityHeaders) { "deploy requires lens.security-headers=true" }
        check(forward.equals("none", true)) { "forwarded header handling must be NONE" }
    }

    companion object {
        /** 정확한 HTTPS origin만 받고, 허용할 Host 값(기본 포트면 host와 host:port 둘 다)을 돌려준다. */
        fun publicHosts(origin: String): Set<String> {
            val uri = runCatching { URI.create(origin) }.getOrNull()
            require(uri != null && uri.scheme == "https" && !uri.host.isNullOrBlank()) { "lens.public-origin must be an https origin" }
            require(uri.userInfo == null && uri.query == null && uri.fragment == null && (uri.rawPath.isNullOrEmpty())) {
                "lens.public-origin must be scheme://host[:port] only"
            }
            val host = uri.host.lowercase()
            return if (uri.port == -1 || uri.port == 443) setOf(host, "$host:443") else setOf("$host:${uri.port}")
        }
    }
}

/** 보호 응답에 기본 보안 헤더를 붙인다. 404·413 등 오류 응답과 error dispatch도 포함한다. */
@Configuration
class SecurityHeadersConfig {
    @Bean
    fun securityHeadersFilter(
        @Value("\${lens.security-headers:false}") enabled: Boolean,
        @Value("\${lens.hsts:false}") hsts: Boolean,
        @Value("\${lens.internal-port:}") internalPort: String,
    ) =
        FilterRegistrationBean(object : OncePerRequestFilter() {
            override fun shouldNotFilter(request: HttpServletRequest) = !enabled
            override fun shouldNotFilterErrorDispatch() = false
            override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
                // 내부 HTTP listener에는 HSTS가 필요 없다.
                val internal = ListenerBoundaryConfig.parseInternalPort(internalPort)?.let { it == request.localPort } ?: false
                SecurityHeaders.values(hsts && !internal).forEach { (name, value) -> response.setHeader(name, value) }
                chain.doFilter(request, response)
            }
        }).apply {
            order = Ordered.HIGHEST_PRECEDENCE
            setDispatcherTypes(java.util.EnumSet.allOf(jakarta.servlet.DispatcherType::class.java))
        }
}
