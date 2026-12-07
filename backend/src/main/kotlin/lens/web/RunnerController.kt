package lens.web

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import lens.application.CellResult
import lens.application.CellVerdict
import lens.application.Runs
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.JsonNode
import java.util.Base64
import java.util.UUID

data class ClaimedCellDto(val cellId: String, val token: String)
data class ClaimDto(val runId: UUID, val attemptId: UUID, val fault: String, val cells: List<ClaimedCellDto>)
data class BootstrapRequest(val token: String)
data class CellResultRequest(val attemptId: UUID, val verdict: String, val evidence: JsonNode, val screenshot: String?)
data class FinishRequest(val attemptId: UUID, val oracleRevision: String)

private const val MAX_EVIDENCE_CHARS = 200_000
private const val MAX_SCREENSHOT_CHARS = 2_000_000
private const val CELL_SESSION_SECONDS = 60

/** 검사기 전용. 인증과 본문 크기 제한은 [RunnerKeyFilter]가 먼저 한다. */
@RestController
@RequestMapping("/api/internal")
class RunnerController(
    private val runs: Runs,
    private val contexts: SecurityContextRepository,
) {

    @PostMapping("/claim")
    fun claim(): ResponseEntity<ClaimDto> {
        val claim = runs.claim() ?: return ResponseEntity.noContent().build()
        val cells = claim.tokens.map { (cellId, token) -> ClaimedCellDto(cellId, token) }.sortedBy { it.cellId }
        return ResponseEntity.ok(ClaimDto(claim.runId, claim.attemptId, claim.fault.code, cells))
    }

    /** 칸 하나만 읽는 짧은 세션을 새로 발급한다. */
    @PostMapping("/bootstrap")
    fun bootstrap(
        @RequestBody body: BootstrapRequest,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) {
        val subject = runs.bootstrap(body.token) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        request.getSession(false)?.invalidate()
        request.getSession(true).maxInactiveInterval = CELL_SESSION_SECONDS
        val context = SecurityContextHolder.createEmptyContext()
        context.authentication = UsernamePasswordAuthenticationToken.authenticated(
            DemoPrincipal(subject.ownerId, subject.accountId, subject.runId),
            null,
            emptyList(),
        )
        contexts.saveContext(context, request, response)
    }

    @PostMapping("/runs/{runId}/cells/{cellId}")
    fun record(
        @PathVariable runId: UUID,
        @PathVariable cellId: String,
        @RequestBody body: CellResultRequest,
    ) {
        val verdict = CellVerdict.entries.singleOrNull { it.name.lowercase() == body.verdict }
            ?.takeIf { it != CellVerdict.UNREACHABLE }
        val evidence = body.evidence.toString()
        val tooBig = evidence.length > MAX_EVIDENCE_CHARS || (body.screenshot?.length ?: 0) > MAX_SCREENSHOT_CHARS
        if (verdict == null || !body.evidence.isObject || tooBig) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        val screenshot = body.screenshot?.let(Base64.getDecoder()::decode)?.takeIf { it.isNotEmpty() }
        // P5.3: 캡처 없이는 일치·어긋남을 받지 않는다.
        if (verdict != CellVerdict.UNINSPECTED && screenshot == null) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        if (!runs.record(runId, body.attemptId, cellId, CellResult(verdict, evidence, screenshot))) {
            throw ResponseStatusException(HttpStatus.CONFLICT)
        }
    }

    @PostMapping("/runs/{runId}/finish")
    fun finish(
        @PathVariable runId: UUID,
        @RequestBody body: FinishRequest,
    ) {
        if (!runs.finish(runId, body.attemptId, body.oracleRevision)) throw ResponseStatusException(HttpStatus.CONFLICT)
    }
}
