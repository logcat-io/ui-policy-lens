package lens.web

import lens.application.Cell
import lens.application.CellVerdict
import lens.application.CreateRunResult
import lens.application.FIXTURE_REVISION
import lens.application.Run
import lens.application.Runs
import lens.domain.Fault
import lens.domain.reachable
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.util.UUID

data class CreateRunRequest(val fault: String?, val fixtureRevision: Int?, val idempotencyKey: String?)
data class CreatedRunDto(val runId: UUID)

data class CellDto(
    val cellId: String,
    val plan: String,
    val status: String,
    val reachable: Boolean,
    val reason: String?,
    val verdict: String?,
    val subjectId: UUID?,
    val subscriptionRevision: Long?,
    val capturedAt: String?,
    val screenshot: String?,
    /** 검사기가 보낸 관찰·차이. 격자 응답에서는 응답 원문(responses)을 뺀다. */
    val evidence: JsonNode?,
)

data class RunDto(
    val schemaVersion: Int,
    val runId: UUID,
    val fault: String,
    val status: String,
    val fixtureRevision: Int,
    val buildSha: String,
    val oracleRevision: String?,
    val createdAt: String,
    val finishedAt: String?,
    val cells: List<CellDto>,
)

private const val UNREACHABLE_REASON = "Free에는 이 구독 상태가 없어"
private const val NO_STORE = "private, no-store"

@RestController
@RequestMapping("/api/runs")
class RunController(
    private val runs: Runs,
    private val faults: FaultInjection,
    private val json: JsonMapper,
    @Value("\${lens.build-sha}") private val buildSha: String,
) {

    @PostMapping
    fun create(
        @RequestBody body: CreateRunRequest,
        @AuthenticationPrincipal principal: DemoPrincipal,
    ): ResponseEntity<CreatedRunDto> {
        val ownerId = principal.asVisitor().ownerId
        val fault = Fault.entries.singleOrNull { it.code == body.fault && faults.supports(it) }
        val key = body.idempotencyKey?.takeIf { it.length in 1..100 }
        if (fault == null || key == null || body.fixtureRevision == null) throw error(HttpStatus.BAD_REQUEST)
        if (body.fixtureRevision != FIXTURE_REVISION) throw error(HttpStatus.CONFLICT)
        return when (val result = runs.create(ownerId, fault, key)) {
            is CreateRunResult.Accepted -> ResponseEntity.accepted().body(CreatedRunDto(result.runId))
            CreateRunResult.Conflict -> throw error(HttpStatus.CONFLICT)
            CreateRunResult.TooMany -> throw error(HttpStatus.TOO_MANY_REQUESTS)
            CreateRunResult.ExpiredOwner -> throw error(HttpStatus.UNAUTHORIZED)
        }
    }

    @GetMapping("/{runId}")
    fun run(@PathVariable runId: UUID, @AuthenticationPrincipal principal: DemoPrincipal): ResponseEntity<RunDto> {
        val (run, cells) = owned(principal, runId)
        return noStore(run.toDto(cells.map { it.toDto(run.runId, withResponses = false) }))
    }

    @GetMapping("/{runId}/cells/{cellId}")
    fun cell(
        @PathVariable runId: UUID,
        @PathVariable cellId: String,
        @AuthenticationPrincipal principal: DemoPrincipal,
    ): ResponseEntity<RunDto> {
        val (run, cells) = owned(principal, runId)
        val cell = cells.singleOrNull { it.cellId == cellId } ?: throw error(HttpStatus.NOT_FOUND)
        return noStore(run.toDto(listOf(cell.toDto(run.runId, withResponses = true))))
    }

    @GetMapping("/{runId}/cells/{cellId}/screenshot")
    fun screenshot(
        @PathVariable runId: UUID,
        @PathVariable cellId: String,
        @AuthenticationPrincipal principal: DemoPrincipal,
    ): ResponseEntity<ByteArray> {
        val image = runs.screenshot(principal.asVisitor().ownerId, runId, cellId) ?: throw error(HttpStatus.NOT_FOUND)
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE).contentType(MediaType.IMAGE_PNG).body(image)
    }

    // 남의 run과 없는 run을 구별해 주지 않는다.
    private fun owned(principal: DemoPrincipal, runId: UUID) =
        runs.find(principal.asVisitor().ownerId, runId) ?: throw error(HttpStatus.NOT_FOUND)

    private fun <T : Any> noStore(body: T) = ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE).body(body)

    private fun error(status: HttpStatus) = ResponseStatusException(status)

    private fun Run.toDto(cells: List<CellDto>) = RunDto(
        schemaVersion = 1,
        runId = runId,
        fault = fault.code,
        status = status.name.lowercase(),
        fixtureRevision = fixtureRevision,
        buildSha = buildSha,
        oracleRevision = oracleRevision,
        createdAt = createdAt.toString(),
        finishedAt = finishedAt?.toString(),
        cells = cells,
    )

    private fun Cell.toDto(runId: UUID, withResponses: Boolean): CellDto {
        val reachable = reachable(plan, status)
        val node = evidence?.let(json::readTree)
        if (!withResponses) (node as? ObjectNode)?.remove("responses")
        return CellDto(
            cellId = cellId,
            plan = plan.code(),
            status = status.code(),
            reachable = reachable,
            reason = UNREACHABLE_REASON.takeUnless { reachable },
            verdict = verdict?.name?.lowercase(),
            subjectId = accountId,
            subscriptionRevision = subscriptionRevision,
            capturedAt = capturedAt?.toString(),
            screenshot = "/api/runs/$runId/cells/$cellId/screenshot".takeIf { hasScreenshot && verdict != CellVerdict.UNINSPECTED },
            evidence = node,
        )
    }
}
