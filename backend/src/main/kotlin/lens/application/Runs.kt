package lens.application

import lens.domain.Fault
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/** fixture 계정 구성의 판. 구성이 바뀌면 올린다. */
const val FIXTURE_REVISION = 1

sealed interface CreateRunResult {
    data class Accepted(val runId: UUID) : CreateRunResult
    data object Conflict : CreateRunResult
    data object TooMany : CreateRunResult
    data object ExpiredOwner : CreateRunResult
}

data class Claim(val runId: UUID, val attemptId: UUID, val fault: Fault, val tokens: Map<String, String>)

@Service
class Runs(
    private val store: RunStore,
    private val sessions: DemoSessions,
    private val locks: Locks,
    private val limits: Limits,
    private val clock: Clock,
    private val timing: TimingLog,
) {
    private val random = SecureRandom()

    /** run·계정 사본·16칸을 한 트랜잭션에서 고정한다. 브라우저 작업은 트랜잭션 밖이다. */
    @Transactional
    fun create(ownerId: UUID, fault: Fault, idempotencyKey: String): CreateRunResult {
        locks.holdUntilCommit(Locks.Name.RUNS)
        val now = clock.instant()
        // 같은 key의 재시도보다 먼저 본다. sweep의 삭제와 겹치면 삭제가 끝난 뒤의 행을 본다.
        if (!store.holdLiveOwner(ownerId, now)) return CreateRunResult.ExpiredOwner
        store.findByKey(ownerId, idempotencyKey)?.let {
            return if (it.fault == fault) CreateRunResult.Accepted(it.runId) else CreateRunResult.Conflict
        }
        val full = store.countActive(ownerId, now) >= 1 ||
            store.countActive(null, now) >= limits.maxActiveRuns ||
            store.countAll(ownerId, now) >= limits.maxRunsPerVisitor
        if (full) return CreateRunResult.TooMany

        val run = Run(UUID.randomUUID(), fault, RunStatus.QUEUED, FIXTURE_REVISION, null, now, null)
        store.create(ownerId, run, idempotencyKey, now.plus(limits.evidenceTtl), sessions.reachableAccounts(now))
        timing.record("created", run.runId, null, null, now)
        return CreateRunResult.Accepted(run.runId)
    }

    fun find(ownerId: UUID, runId: UUID): Pair<Run, List<Cell>>? =
        store.find(ownerId, runId, clock.instant())?.let { it to store.cells(ownerId, runId) }

    fun screenshot(ownerId: UUID, runId: UUID, cellId: String): ByteArray? =
        store.screenshot(ownerId, runId, cellId, clock.instant())

    /** 전체 동시 실행 한도 안에서 가장 오래된 대기 run을 하나 가져간다. */
    @Transactional
    fun claim(): Claim? {
        locks.holdUntilCommit(Locks.Name.RUNS)
        if (store.countRunning() >= limits.maxRunning) return null
        val attemptId = UUID.randomUUID()
        val now = clock.instant()
        val claimed = store.claimOldest(attemptId, now) ?: return null
        val tokens = store.reachableCellIds(claimed.runId).associateWith { cellId ->
            newToken().also { store.setBootstrap(claimed.runId, cellId, hash(it), now.plus(limits.bootstrapTtl)) }
        }
        timing.record("claim", claimed.runId, attemptId, null, now)
        return Claim(claimed.runId, attemptId, claimed.fault, tokens)
    }

    @Transactional
    fun bootstrap(token: String): CellSubject? {
        val now = clock.instant()
        val subject = store.consumeBootstrap(hash(token), now)
        if (subject == null) timing.record("bootstrap_miss", null, null, null, now) else timing.record("bootstrap", subject.runId, null, subject.cellId, now)
        return subject
    }

    @Transactional
    fun record(runId: UUID, attemptId: UUID, cellId: String, result: CellResult): Boolean =
        store.record(runId, attemptId, cellId, result, clock.instant())

    @Transactional
    fun finish(runId: UUID, attemptId: UUID, oracleRevision: String): Boolean {
        val now = clock.instant()
        val closed = store.close(runId, attemptId, RunStatus.COMPLETED, oracleRevision, "검사기가 결과를 보내지 않았어", now)
        if (closed) timing.record("finish", runId, attemptId, null, now)
        return closed
    }

    private fun newToken(): String =
        ByteArray(32).also(random::nextBytes).let(Base64.getUrlEncoder().withoutPadding()::encodeToString)

    private fun hash(token: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))
}
