package lens.web

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.core.userdetails.UsernameNotFoundException
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.HttpStatusEntryPoint
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.security.web.csrf.CookieCsrfTokenRepository
import org.springframework.security.web.csrf.CsrfFilter

@Configuration
class SecurityConfig {

    @Bean
    fun securityContextRepository(): SecurityContextRepository = HttpSessionSecurityContextRepository()

    // 비밀번호 로그인이 없다. 기본 생성 계정이 만들어지지 않게 막는다.
    @Bean
    fun noPasswordUsers() = UserDetailsService { throw UsernameNotFoundException("password login is disabled") }

    @Bean
    fun filterChain(
        http: HttpSecurity,
        contexts: SecurityContextRepository,
        @Value("\${lens.public-origin:}") publicOrigin: String,
        @Value("\${lens.runner-key:}") runnerKey: String,
        @Value("\${server.servlet.session.cookie.secure:false}") secureCookie: Boolean,
    ): SecurityFilterChain {
        http.addFilterBefore(OriginCheckFilter(publicOrigin.ifBlank { null }), CsrfFilter::class.java)
        http.addFilterBefore(RunnerKeyFilter(runnerKey), CsrfFilter::class.java)
        // 내부 검사 API는 cookie가 아니라 key header로 인증한다.
        http.csrf {
            it.spa().ignoringRequestMatchers("/api/internal/**")
            // JS가 읽어야 해서 HttpOnly는 아니다. 나머지 속성은 명시한다.
            it.csrfTokenRepository(
                CookieCsrfTokenRepository.withHttpOnlyFalse().apply {
                    setCookieCustomizer { cookie -> cookie.secure(secureCookie).sameSite("Lax").path("/") }
                },
            )
        }
        // HSTS는 E2에서 실제 HTTPS를 확인한 뒤 켠다(max-age만, includeSubDomains 없음).
        http.headers { it.httpStrictTransportSecurity { hsts -> hsts.disable() } }
        http.requestCache { it.disable() }
        http.logout { it.disable() }
        http {
            securityContext { securityContextRepository = contexts }
            exceptionHandling { authenticationEntryPoint = HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED) }
            authorizeHttpRequests {
                authorize("/api/service", authenticated)
                authorize("/api/files/**", authenticated)
                authorize("/api/demo/accounts/**", authenticated)
                authorize("/api/demo/**", permitAll)
                authorize("/api/runs/**", authenticated)
                authorize("/api/internal/**", permitAll)
                authorize("/api/**", denyAll)
                authorize(anyRequest, permitAll)
            }
        }
        return http.build()
    }
}
