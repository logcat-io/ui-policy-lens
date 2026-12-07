package lens.application

import lens.domain.Fault
import lens.domain.Plan
import lens.domain.SubscriptionStatus
import java.time.Instant
import java.util.UUID

enum class RunStatus { QUEUED, RUNNING, COMPLETED, FAILED }

/** 판정은 검사기가 낸다. 서버는 저장만 하고 UNREACHABLE과 결과 없는 UNINSPECTED만 스스로 채운다. */
enum class CellVerdict { MATCH, MISMATCH, UNINSPECTED, UNREACHABLE }

data class Run(
    val runId: UUID,
    val fault: Fault,
    val status: RunStatus,
    val fixtureRevision: Int,
    val oracleRevision: String?,
    val createdAt: Instant,
    val finishedAt: Instant?,
)

data class Cell(
    val plan: Plan,
    val status: SubscriptionStatus,
    val accountId: UUID?,
    val subscriptionRevision: Long?,
    val verdict: CellVerdict?,
    /** 검사기가 보낸 JSON 원문. 서버는 해석하지 않는다. */
    val evidence: String?,
    val hasScreenshot: Boolean,
    val capturedAt: Instant?,
) {
    val cellId: String get() = cellId(plan, status)
}

fun cellId(plan: Plan, status: SubscriptionStatus) = "${plan.name.lowercase()}-${status.name.lowercase()}"

data class ExistingRun(val runId: UUID, val fault: Fault)

data class ClaimedRun(val ownerId: UUID, val runId: UUID, val fault: Fault)

data class CellSubject(val ownerId: UUID, val accountId: UUID, val runId: UUID, val cellId: String)

data class CellResult(val verdict: CellVerdict, val evidence: String, val screenshot: ByteArray?)

/** 방문자 조회는 모두 ownerId와 만료 시각을 조건에 넣는다. */
interface RunStore {
    /** 살아 있는 owner면 트랜잭션이 끝날 때까지 방문자 행이 지워지지 않게 잠근다. */
    fun holdLiveOwner(ownerId: UUID, now: Instant): Boolean

    fun findByKey(ownerId: UUID, idempotencyKey: String): ExistingRun?
    fun countActive(ownerId: UUID?, now: Instant): Int
    fun countAll(ownerId: UUID, now: Instant): Int
    fun create(ownerId: UUID, run: Run, idempotencyKey: String, expiresAt: Instant, accounts: List<Account>)

    fun find(ownerId: UUID, runId: UUID, now: Instant): Run?
    fun cells(ownerId: UUID, runId: UUID): List<Cell>
    fun screenshot(ownerId: UUID, runId: UUID, cellId: String, now: Instant): ByteArray?

    fun countRunning(): Int
    fun claimOldest(attemptId: UUID, now: Instant): ClaimedRun?
    fun reachableCellIds(runId: UUID): List<String>
    fun setBootstrap(runId: UUID, cellId: String, tokenHash: String, expiresAt: Instant)

    /** 한 번 쓰면 지워진다. */
    fun consumeBootstrap(tokenHash: String, now: Instant): CellSubject?

    /** 실행 중인 같은 attempt의 아직 판정 없는 칸만 쓴다. */
    fun record(runId: UUID, attemptId: UUID, cellId: String, result: CellResult, now: Instant): Boolean

    /** RUNNING → next. 남은 칸은 UNINSPECTED가 된다. */
    fun close(runId: UUID, attemptId: UUID, next: RunStatus, oracleRevision: String?, reason: String, now: Instant): Boolean

    fun stale(startedBefore: Instant): List<Pair<UUID, UUID>>
    fun deleteExpired(now: Instant)
}
