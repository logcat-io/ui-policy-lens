package lens.infrastructure.jooq

import lens.application.Account
import lens.application.Cell
import lens.application.CellResult
import lens.application.CellSubject
import lens.application.CellVerdict
import lens.application.ClaimedRun
import lens.application.ExistingRun
import lens.application.Locks
import lens.application.Run
import lens.application.RunStatus
import lens.application.RunStore
import lens.application.cellId
import lens.domain.Fault
import lens.domain.Plan
import lens.domain.SubscriptionStatus
import lens.domain.reachable
import lens.infrastructure.jooq.generated.tables.references.DEMO_RUN
import lens.infrastructure.jooq.generated.tables.references.DEMO_RUN_CELL
import lens.infrastructure.jooq.generated.tables.references.DEMO_VISITOR
import lens.infrastructure.jooq.generated.tables.references.FIXTURE_ACCOUNT
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JooqLocks(private val dsl: DSLContext) : Locks {
    override fun holdUntilCommit(name: Locks.Name) {
        dsl.execute("select pg_advisory_xact_lock({0})", DSL.value(LOCK_SPACE + name.ordinal))
    }

    private companion object {
        const val LOCK_SPACE = 0x6c656e73_0000L
    }
}

@Repository
class JooqRunStore(private val dsl: DSLContext) : RunStore {

    override fun holdLiveOwner(ownerId: UUID, now: Instant): Boolean =
        dsl.select(DEMO_VISITOR.OWNER_ID)
            .from(DEMO_VISITOR)
            .where(DEMO_VISITOR.OWNER_ID.eq(ownerId).and(DEMO_VISITOR.EXPIRES_AT.gt(now.utc())))
            .forShare()
            .fetchOne() != null

    override fun findByKey(ownerId: UUID, idempotencyKey: String): ExistingRun? =
        dsl.select(DEMO_RUN.RUN_ID, DEMO_RUN.FAULT)
            .from(DEMO_RUN)
            .where(DEMO_RUN.OWNER_ID.eq(ownerId).and(DEMO_RUN.IDEMPOTENCY_KEY.eq(idempotencyKey)))
            .fetchOne { ExistingRun(it[DEMO_RUN.RUN_ID]!!, fault(it[DEMO_RUN.FAULT]!!)) }

    override fun countActive(ownerId: UUID?, now: Instant): Int {
        val active = DEMO_RUN.STATUS.`in`(RunStatus.QUEUED.name, RunStatus.RUNNING.name)
            .and(DEMO_RUN.EXPIRES_AT.gt(now.utc()))
        return dsl.fetchCount(DEMO_RUN, if (ownerId == null) active else active.and(DEMO_RUN.OWNER_ID.eq(ownerId)))
    }

    override fun countAll(ownerId: UUID, now: Instant): Int =
        dsl.fetchCount(DEMO_RUN, DEMO_RUN.OWNER_ID.eq(ownerId).and(DEMO_RUN.EXPIRES_AT.gt(now.utc())))

    override fun create(ownerId: UUID, run: Run, idempotencyKey: String, expiresAt: Instant, accounts: List<Account>) {
        dsl.insertInto(DEMO_RUN)
            .set(DEMO_RUN.OWNER_ID, ownerId)
            .set(DEMO_RUN.RUN_ID, run.runId)
            .set(DEMO_RUN.FAULT, run.fault.code)
            .set(DEMO_RUN.FIXTURE_REVISION, run.fixtureRevision)
            .set(DEMO_RUN.STATUS, run.status.name)
            .set(DEMO_RUN.IDEMPOTENCY_KEY, idempotencyKey)
            .set(DEMO_RUN.CREATED_AT, run.createdAt.utc())
            .set(DEMO_RUN.EXPIRES_AT, expiresAt.utc())
            .execute()

        val copies = dsl.insertInto(
            FIXTURE_ACCOUNT,
            FIXTURE_ACCOUNT.OWNER_ID,
            FIXTURE_ACCOUNT.ACCOUNT_ID,
            FIXTURE_ACCOUNT.RUN_ID,
            FIXTURE_ACCOUNT.PLAN,
            FIXTURE_ACCOUNT.STATUS,
            FIXTURE_ACCOUNT.ENDS_AT,
            FIXTURE_ACCOUNT.SEED_STATUS,
        )
        accounts.forEach {
            val (plan, status, endsAt) = it.subscription
            copies.values(ownerId, it.accountId, run.runId, plan.name, status.name, endsAt?.utc(), status.name)
        }
        copies.execute()

        val byCell = accounts.associateBy { cellId(it.subscription.plan, it.subscription.status) }
        val cells = dsl.insertInto(
            DEMO_RUN_CELL,
            DEMO_RUN_CELL.OWNER_ID,
            DEMO_RUN_CELL.RUN_ID,
            DEMO_RUN_CELL.CELL_ID,
            DEMO_RUN_CELL.PLAN,
            DEMO_RUN_CELL.STATUS,
            DEMO_RUN_CELL.ACCOUNT_ID,
            DEMO_RUN_CELL.VERDICT,
        )
        Plan.entries.forEach { plan ->
            SubscriptionStatus.entries.forEach { status ->
                val id = cellId(plan, status)
                val verdict = if (reachable(plan, status)) null else CellVerdict.UNREACHABLE.name
                cells.values(ownerId, run.runId, id, plan.name, status.name, byCell[id]?.accountId, verdict)
            }
        }
        cells.execute()
    }

    override fun find(ownerId: UUID, runId: UUID, now: Instant): Run? =
        dsl.select(
            DEMO_RUN.FAULT,
            DEMO_RUN.STATUS,
            DEMO_RUN.FIXTURE_REVISION,
            DEMO_RUN.ORACLE_REVISION,
            DEMO_RUN.CREATED_AT,
            DEMO_RUN.FINISHED_AT,
        )
            .from(DEMO_RUN)
            .join(DEMO_VISITOR).on(DEMO_VISITOR.OWNER_ID.eq(DEMO_RUN.OWNER_ID))
            .where(
                DEMO_RUN.OWNER_ID.eq(ownerId)
                    .and(DEMO_RUN.RUN_ID.eq(runId))
                    .and(DEMO_RUN.EXPIRES_AT.gt(now.utc()))
                    .and(DEMO_VISITOR.EXPIRES_AT.gt(now.utc())),
            )
            .fetchOne {
                Run(
                    runId,
                    fault(it[DEMO_RUN.FAULT]!!),
                    RunStatus.valueOf(it[DEMO_RUN.STATUS]!!),
                    it[DEMO_RUN.FIXTURE_REVISION]!!,
                    it[DEMO_RUN.ORACLE_REVISION],
                    it[DEMO_RUN.CREATED_AT]!!.toInstant(),
                    it[DEMO_RUN.FINISHED_AT]?.toInstant(),
                )
            }

    override fun cells(ownerId: UUID, runId: UUID): List<Cell> {
        val hasScreenshot = DSL.field(DEMO_RUN_CELL.SCREENSHOT.isNotNull).`as`("has_screenshot")
        return dsl.select(
            DEMO_RUN_CELL.PLAN,
            DEMO_RUN_CELL.STATUS,
            DEMO_RUN_CELL.ACCOUNT_ID,
            FIXTURE_ACCOUNT.REVISION,
            DEMO_RUN_CELL.VERDICT,
            DEMO_RUN_CELL.EVIDENCE,
            hasScreenshot,
            DEMO_RUN_CELL.CAPTURED_AT,
        )
            .from(DEMO_RUN_CELL)
            .leftJoin(FIXTURE_ACCOUNT)
            .on(FIXTURE_ACCOUNT.OWNER_ID.eq(DEMO_RUN_CELL.OWNER_ID).and(FIXTURE_ACCOUNT.ACCOUNT_ID.eq(DEMO_RUN_CELL.ACCOUNT_ID)))
            .where(DEMO_RUN_CELL.OWNER_ID.eq(ownerId).and(DEMO_RUN_CELL.RUN_ID.eq(runId)))
            .fetch {
                Cell(
                    Plan.valueOf(it[DEMO_RUN_CELL.PLAN]!!),
                    SubscriptionStatus.valueOf(it[DEMO_RUN_CELL.STATUS]!!),
                    it[DEMO_RUN_CELL.ACCOUNT_ID],
                    it[FIXTURE_ACCOUNT.REVISION],
                    it[DEMO_RUN_CELL.VERDICT]?.let(CellVerdict::valueOf),
                    it[DEMO_RUN_CELL.EVIDENCE]?.data(),
                    it[hasScreenshot]!!,
                    it[DEMO_RUN_CELL.CAPTURED_AT]?.toInstant(),
                )
            }
            .sortedWith(compareBy({ it.status }, { it.plan }))
    }

    override fun screenshot(ownerId: UUID, runId: UUID, cellId: String, now: Instant): ByteArray? =
        dsl.select(DEMO_RUN_CELL.SCREENSHOT)
            .from(DEMO_RUN_CELL)
            .join(DEMO_RUN).on(DEMO_RUN.RUN_ID.eq(DEMO_RUN_CELL.RUN_ID))
            .join(DEMO_VISITOR).on(DEMO_VISITOR.OWNER_ID.eq(DEMO_RUN_CELL.OWNER_ID))
            .where(
                DEMO_RUN_CELL.OWNER_ID.eq(ownerId)
                    .and(DEMO_RUN_CELL.RUN_ID.eq(runId))
                    .and(DEMO_RUN_CELL.CELL_ID.eq(cellId))
                    .and(DEMO_RUN.EXPIRES_AT.gt(now.utc()))
                    .and(DEMO_VISITOR.EXPIRES_AT.gt(now.utc())),
            )
            .fetchOne()
            ?.get(DEMO_RUN_CELL.SCREENSHOT)

    override fun countRunning(): Int = dsl.fetchCount(DEMO_RUN, DEMO_RUN.STATUS.eq(RunStatus.RUNNING.name))

    // 호출부가 RUNS 잠금을 쥐고 있어 두 검사기가 같은 run을 고르지 않는다.
    override fun claimOldest(attemptId: UUID, now: Instant): ClaimedRun? {
        val oldest = dsl.select(DEMO_RUN.OWNER_ID, DEMO_RUN.RUN_ID, DEMO_RUN.FAULT)
            .from(DEMO_RUN)
            .join(DEMO_VISITOR).on(DEMO_VISITOR.OWNER_ID.eq(DEMO_RUN.OWNER_ID))
            .where(
                DEMO_RUN.STATUS.eq(RunStatus.QUEUED.name)
                    .and(DEMO_RUN.EXPIRES_AT.gt(now.utc()))
                    .and(DEMO_VISITOR.EXPIRES_AT.gt(now.utc())),
            )
            .orderBy(DEMO_RUN.CREATED_AT)
            .limit(1)
            .fetchOne { ClaimedRun(it[DEMO_RUN.OWNER_ID]!!, it[DEMO_RUN.RUN_ID]!!, fault(it[DEMO_RUN.FAULT]!!)) }
            ?: return null
        dsl.update(DEMO_RUN)
            .set(DEMO_RUN.STATUS, RunStatus.RUNNING.name)
            .set(DEMO_RUN.ATTEMPT_ID, attemptId)
            .set(DEMO_RUN.STARTED_AT, now.utc())
            .where(DEMO_RUN.RUN_ID.eq(oldest.runId))
            .execute()
        return oldest
    }

    override fun reachableCellIds(runId: UUID): List<String> =
        dsl.select(DEMO_RUN_CELL.CELL_ID)
            .from(DEMO_RUN_CELL)
            .where(DEMO_RUN_CELL.RUN_ID.eq(runId).and(DEMO_RUN_CELL.ACCOUNT_ID.isNotNull))
            .fetch { it[DEMO_RUN_CELL.CELL_ID]!! }

    override fun setBootstrap(runId: UUID, cellId: String, tokenHash: String, expiresAt: Instant) {
        dsl.update(DEMO_RUN_CELL)
            .set(DEMO_RUN_CELL.BOOTSTRAP_HASH, tokenHash)
            .set(DEMO_RUN_CELL.BOOTSTRAP_EXPIRES_AT, expiresAt.utc())
            .where(DEMO_RUN_CELL.RUN_ID.eq(runId).and(DEMO_RUN_CELL.CELL_ID.eq(cellId)))
            .execute()
    }

    override fun consumeBootstrap(tokenHash: String, now: Instant): CellSubject? {
        val subject = dsl.select(DEMO_RUN_CELL.OWNER_ID, DEMO_RUN_CELL.ACCOUNT_ID, DEMO_RUN_CELL.RUN_ID, DEMO_RUN_CELL.CELL_ID)
            .from(DEMO_RUN_CELL)
            .join(DEMO_RUN).on(DEMO_RUN.RUN_ID.eq(DEMO_RUN_CELL.RUN_ID))
            .join(DEMO_VISITOR).on(DEMO_VISITOR.OWNER_ID.eq(DEMO_RUN_CELL.OWNER_ID))
            .where(
                DEMO_RUN_CELL.BOOTSTRAP_HASH.eq(tokenHash)
                    .and(DEMO_VISITOR.EXPIRES_AT.gt(now.utc()))
                    .and(DEMO_RUN_CELL.BOOTSTRAP_EXPIRES_AT.gt(now.utc()))
                    .and(DEMO_RUN.STATUS.eq(RunStatus.RUNNING.name))
                    .and(DEMO_RUN.EXPIRES_AT.gt(now.utc())),
            )
            .forUpdate()
            .of(DEMO_RUN_CELL)
            .fetchOne {
                CellSubject(it[DEMO_RUN_CELL.OWNER_ID]!!, it[DEMO_RUN_CELL.ACCOUNT_ID]!!, it[DEMO_RUN_CELL.RUN_ID]!!, it[DEMO_RUN_CELL.CELL_ID]!!)
            }
            ?: return null
        dsl.update(DEMO_RUN_CELL)
            .setNull(DEMO_RUN_CELL.BOOTSTRAP_HASH)
            .where(DEMO_RUN_CELL.BOOTSTRAP_HASH.eq(tokenHash))
            .execute()
        return subject
    }

    override fun record(runId: UUID, attemptId: UUID, cellId: String, result: CellResult, now: Instant): Boolean =
        dsl.update(DEMO_RUN_CELL)
            .set(DEMO_RUN_CELL.VERDICT, result.verdict.name)
            .set(DEMO_RUN_CELL.EVIDENCE, JSONB.valueOf(result.evidence))
            .set(DEMO_RUN_CELL.SCREENSHOT, result.screenshot)
            .set(DEMO_RUN_CELL.CAPTURED_AT, now.utc())
            .where(
                DEMO_RUN_CELL.RUN_ID.eq(runId)
                    .and(DEMO_RUN_CELL.CELL_ID.eq(cellId))
                    .and(DEMO_RUN_CELL.VERDICT.isNull)
                    .andExists(
                        // run 행을 공유 잠금해 close와 겹치지 않게 한다.
                        dsl.selectOne().from(DEMO_RUN)
                            .where(
                                DEMO_RUN.RUN_ID.eq(runId)
                                    .and(DEMO_RUN.ATTEMPT_ID.eq(attemptId))
                                    .and(DEMO_RUN.STATUS.eq(RunStatus.RUNNING.name)),
                            )
                            .forShare(),
                    ),
            )
            .execute() == 1

    override fun close(
        runId: UUID,
        attemptId: UUID,
        next: RunStatus,
        oracleRevision: String?,
        reason: String,
        now: Instant,
    ): Boolean {
        val closed = dsl.update(DEMO_RUN)
            .set(DEMO_RUN.STATUS, next.name)
            .set(DEMO_RUN.ORACLE_REVISION, oracleRevision)
            .set(DEMO_RUN.FINISHED_AT, now.utc())
            .where(
                DEMO_RUN.RUN_ID.eq(runId)
                    .and(DEMO_RUN.ATTEMPT_ID.eq(attemptId))
                    .and(DEMO_RUN.STATUS.eq(RunStatus.RUNNING.name)),
            )
            .execute() == 1
        if (!closed) return false
        dsl.update(DEMO_RUN_CELL)
            .set(DEMO_RUN_CELL.VERDICT, CellVerdict.UNINSPECTED.name)
            .set(DEMO_RUN_CELL.EVIDENCE, JSONB.valueOf(DSL_REASON.format(reason)))
            .setNull(DEMO_RUN_CELL.BOOTSTRAP_HASH)
            .where(DEMO_RUN_CELL.RUN_ID.eq(runId).and(DEMO_RUN_CELL.VERDICT.isNull))
            .execute()
        return true
    }

    override fun stale(startedBefore: Instant): List<Pair<UUID, UUID>> =
        dsl.select(DEMO_RUN.RUN_ID, DEMO_RUN.ATTEMPT_ID)
            .from(DEMO_RUN)
            .where(DEMO_RUN.STATUS.eq(RunStatus.RUNNING.name).and(DEMO_RUN.STARTED_AT.lt(startedBefore.utc())))
            .fetch { it[DEMO_RUN.RUN_ID]!! to it[DEMO_RUN.ATTEMPT_ID]!! }

    override fun deleteExpired(now: Instant) {
        dsl.deleteFrom(DEMO_RUN).where(DEMO_RUN.EXPIRES_AT.le(now.utc())).execute()
        dsl.deleteFrom(DEMO_VISITOR).where(DEMO_VISITOR.EXPIRES_AT.le(now.utc())).execute()
    }

    private fun fault(code: String) = Fault.entries.single { it.code == code }

    private fun Instant.utc(): OffsetDateTime = atOffset(ZoneOffset.UTC)

    private companion object {
        // reason은 이 파일 호출부의 고정 문장뿐이다.
        const val DSL_REASON = """{"reason":"%s","differences":[]}"""
    }
}
