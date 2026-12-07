package lens.web

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import lens.application.Account
import lens.application.ChangeResult
import lens.application.DemoSessions
import lens.domain.Fault
import lens.domain.SubscriptionStatus
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

data class CsrfDto(val headerName: String, val token: String)
data class TestAccountDto(
    val accountId: UUID,
    val plan: String,
    val status: String,
    val revision: Long,
    val seedStatus: String,
)
data class DemoSessionDto(val accounts: List<TestAccountDto>, val currentAccountId: UUID?)
data class ChangeRequest(val status: String?, val revision: Long?)

@RestController
@RequestMapping("/api/demo")
class DemoController(
    private val sessions: DemoSessions,
    private val faults: FaultInjection,
    private val contexts: SecurityContextRepository,
    private val clientIps: ClientIpResolver,
    private val createLimit: CreateRateLimiter,
    private val clock: java.time.Clock,
) {

    @GetMapping("/csrf")
    fun csrf(token: CsrfToken) = CsrfDto(token.headerName, token.token)

    /** 이미 살아 있는 방문자면 새로 만들지 않는다. */
    @PostMapping("/session")
    fun start(
        @RequestParam(defaultValue = "none") fault: String,
        @AuthenticationPrincipal current: DemoPrincipal?,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): DemoSessionDto {
        val requested = Fault.entries.singleOrNull { it.code == fault && faults.supports(it) }
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported fault")
        current?.asVisitor()?.let { principal -> sessions.accounts(principal.ownerId)?.let { return it.toDto(principal.accountId) } }

        // 살아 있는 owner 재사용은 위에서 먼저 돌려줬다. 여기부터는 새 방문자 생성 시도이고 실패해도 소비된다.
        val client = clientIps.resolve(request)
        val decision = createLimit.tryAcquire(client, clock.instant())
        if (!decision.allowed) {
            response.setHeader("Retry-After", decision.retryAfterSeconds.toString())
            throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
        }
        val (ownerId, accounts) = sessions.create(requested)
            ?: throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
        remember(DemoPrincipal(ownerId, null), request, response)
        return accounts.toDto(null)
    }

    @GetMapping("/session")
    fun current(@AuthenticationPrincipal current: DemoPrincipal?): DemoSessionDto {
        val principal = current?.asVisitor() ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        val accounts = sessions.accounts(principal.ownerId) ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        return accounts.toDto(principal.accountId)
    }

    /** 데모 제어. 방문자는 자기 시험 계정이면 로그인 중이 아니어도 바꿀 수 있다. */
    @PatchMapping("/accounts/{accountId}/subscription")
    fun change(
        @PathVariable accountId: UUID,
        @RequestBody body: ChangeRequest,
        @AuthenticationPrincipal current: DemoPrincipal,
    ): TestAccountDto {
        val status = SubscriptionStatus.entries.singleOrNull { it.code() == body.status }
        val revision = body.revision
        if (status == null || revision == null) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        return when (val result = sessions.changeStatus(current.asVisitor().ownerId, accountId, status, revision)) {
            is ChangeResult.Changed -> result.account.toDto()
            ChangeResult.NotFound -> throw ResponseStatusException(HttpStatus.NOT_FOUND)
            ChangeResult.NotAllowed -> throw ResponseStatusException(HttpStatus.BAD_REQUEST)
            ChangeResult.Conflict -> throw ResponseStatusException(HttpStatus.CONFLICT)
        }
    }

    @PostMapping("/accounts/{accountId}/sign-in")
    fun signIn(
        @PathVariable accountId: UUID,
        @AuthenticationPrincipal current: DemoPrincipal,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) {
        // 남의 계정과 없는 계정을 구별해 주지 않는다.
        sessions.find(current.asVisitor().ownerId, accountId)?.takeIf { it.runId == null }
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        remember(DemoPrincipal(current.ownerId, accountId), request, response)
    }

    private fun remember(principal: DemoPrincipal, request: HttpServletRequest, response: HttpServletResponse) {
        // 신원이 바뀔 때마다 세션 ID를 바꾼다(session fixation).
        if (request.getSession(false) != null) request.changeSessionId()
        val context = SecurityContextHolder.createEmptyContext()
        context.authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, emptyList())
        SecurityContextHolder.setContext(context)
        contexts.saveContext(context, request, response)
    }

    private fun Account.toDto() =
        TestAccountDto(accountId, subscription.plan.code(), subscription.status.code(), revision, seedStatus.code())

    private fun List<Account>.toDto(currentAccountId: UUID?) = DemoSessionDto(map { it.toDto() }, currentAccountId)
}
