package lens.infrastructure.jooq

import lens.application.Account
import lens.application.AccountView
import lens.application.DemoStore
import lens.domain.Fault
import lens.domain.Plan
import lens.domain.Subscription
import lens.domain.SubscriptionStatus
import lens.infrastructure.jooq.generated.tables.references.DEMO_RUN
import lens.infrastructure.jooq.generated.tables.references.DEMO_VISITOR
import lens.infrastructure.jooq.generated.tables.references.FIXTURE_ACCOUNT
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JooqDemoStore(private val dsl: DSLContext) : DemoStore {

    override fun createVisitor(
        ownerId: UUID,
        fault: Fault,
        createdAt: Instant,
        expiresAt: Instant,
        accounts: List<Account>,
    ) {
        dsl.insertInto(DEMO_VISITOR)
            .set(DEMO_VISITOR.OWNER_ID, ownerId)
            .set(DEMO_VISITOR.FAULT, fault.code)
            .set(DEMO_VISITOR.CREATED_AT, createdAt.utc())
            .set(DEMO_VISITOR.EXPIRES_AT, expiresAt.utc())
            .execute()

        val insert = dsl.insertInto(
            FIXTURE_ACCOUNT,
            FIXTURE_ACCOUNT.OWNER_ID,
            FIXTURE_ACCOUNT.ACCOUNT_ID,
            FIXTURE_ACCOUNT.PLAN,
            FIXTURE_ACCOUNT.STATUS,
            FIXTURE_ACCOUNT.ENDS_AT,
            FIXTURE_ACCOUNT.SEED_STATUS,
        )
        accounts.forEach {
            val (plan, status, endsAt) = it.subscription
            insert.values(ownerId, it.accountId, plan.name, status.name, endsAt?.utc(), it.seedStatus.name)
        }
        insert.execute()
    }

    override fun liveVisitors(now: Instant): Int =
        dsl.fetchCount(DEMO_VISITOR, DEMO_VISITOR.EXPIRES_AT.gt(now.utc()))

    override fun accounts(ownerId: UUID, now: Instant): List<Account>? =
        dsl.select(
            FIXTURE_ACCOUNT.ACCOUNT_ID,
            FIXTURE_ACCOUNT.PLAN,
            FIXTURE_ACCOUNT.STATUS,
            FIXTURE_ACCOUNT.ENDS_AT,
            FIXTURE_ACCOUNT.REVISION,
            FIXTURE_ACCOUNT.SEED_STATUS,
        )
            .from(FIXTURE_ACCOUNT)
            .join(DEMO_VISITOR).on(DEMO_VISITOR.OWNER_ID.eq(FIXTURE_ACCOUNT.OWNER_ID))
            .where(
                FIXTURE_ACCOUNT.OWNER_ID.eq(ownerId)
                    .and(FIXTURE_ACCOUNT.RUN_ID.isNull)
                    .and(DEMO_VISITOR.EXPIRES_AT.gt(now.utc())),
            )
            .orderBy(FIXTURE_ACCOUNT.PLAN, FIXTURE_ACCOUNT.STATUS, FIXTURE_ACCOUNT.ACCOUNT_ID)
            .fetch {
                Account(
                    it[FIXTURE_ACCOUNT.ACCOUNT_ID]!!,
                    it.toSubscription(),
                    it[FIXTURE_ACCOUNT.REVISION]!!,
                    SubscriptionStatus.valueOf(it[FIXTURE_ACCOUNT.SEED_STATUS]!!),
                )
            }
            .ifEmpty { null }

    override fun find(ownerId: UUID, accountId: UUID, now: Instant): AccountView? =
        dsl.select(
            FIXTURE_ACCOUNT.PLAN,
            FIXTURE_ACCOUNT.STATUS,
            FIXTURE_ACCOUNT.ENDS_AT,
            FIXTURE_ACCOUNT.REVISION,
            DEMO_VISITOR.FAULT,
            DEMO_RUN.FAULT,
            FIXTURE_ACCOUNT.RUN_ID,
        )
            .from(FIXTURE_ACCOUNT)
            .join(DEMO_VISITOR).on(DEMO_VISITOR.OWNER_ID.eq(FIXTURE_ACCOUNT.OWNER_ID))
            .leftJoin(DEMO_RUN).on(DEMO_RUN.RUN_ID.eq(FIXTURE_ACCOUNT.RUN_ID))
            .where(
                FIXTURE_ACCOUNT.OWNER_ID.eq(ownerId)
                    .and(FIXTURE_ACCOUNT.ACCOUNT_ID.eq(accountId))
                    .and(DEMO_VISITOR.EXPIRES_AT.gt(now.utc())),
            )
            .fetchOne { record ->
                val fault = record[DEMO_RUN.FAULT] ?: record[DEMO_VISITOR.FAULT]
                AccountView(
                    record.toSubscription(),
                    Fault.entries.single { it.code == fault },
                    record[FIXTURE_ACCOUNT.REVISION]!!,
                    record[FIXTURE_ACCOUNT.RUN_ID],
                )
            }

    // 검증과 쓰기를 한 UPDATE에 둔다. 같은 revision의 동시 변경은 행 잠금 뒤 조건이 다시 평가돼 하나만 성공한다.
    override fun updateStatus(
        ownerId: UUID,
        accountId: UUID,
        expectedRevision: Long,
        next: Subscription,
        now: Instant,
    ): Boolean =
        dsl.update(FIXTURE_ACCOUNT)
            .set(FIXTURE_ACCOUNT.STATUS, next.status.name)
            .set(FIXTURE_ACCOUNT.ENDS_AT, next.endsAt?.utc())
            .set(FIXTURE_ACCOUNT.REVISION, expectedRevision + 1)
            .where(
                FIXTURE_ACCOUNT.OWNER_ID.eq(ownerId)
                    .and(FIXTURE_ACCOUNT.ACCOUNT_ID.eq(accountId))
                    .and(FIXTURE_ACCOUNT.RUN_ID.isNull)
                    .and(FIXTURE_ACCOUNT.REVISION.eq(expectedRevision))
                    .andExists(
                        dsl.selectOne().from(DEMO_VISITOR)
                            .where(DEMO_VISITOR.OWNER_ID.eq(ownerId).and(DEMO_VISITOR.EXPIRES_AT.gt(now.utc()))),
                    ),
            )
            .execute() == 1

    private fun Record.toSubscription() = Subscription(
        plan = Plan.valueOf(this[FIXTURE_ACCOUNT.PLAN]!!),
        status = SubscriptionStatus.valueOf(this[FIXTURE_ACCOUNT.STATUS]!!),
        endsAt = this[FIXTURE_ACCOUNT.ENDS_AT]?.toInstant(),
    )

    private fun Instant.utc(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}
