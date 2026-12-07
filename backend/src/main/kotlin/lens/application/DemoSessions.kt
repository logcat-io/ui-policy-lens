package lens.application

import lens.domain.Fault
import lens.domain.Plan
import lens.domain.Subscription
import lens.domain.SubscriptionStatus
import lens.domain.reachable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

sealed interface ChangeResult {
    data class Changed(val account: Account) : ChangeResult
    data object NotFound : ChangeResult
    data object NotAllowed : ChangeResult
    data object Conflict : ChangeResult
}

@Service
class DemoSessions(
    private val store: DemoStore,
    private val locks: Locks,
    private val limits: Limits,
    private val clock: Clock,
) {

    /** 방문자와 도달 가능한 13개 시험 계정을 한 트랜잭션으로 만든다. */
    @Transactional
    fun create(fault: Fault): Pair<UUID, List<Account>>? {
        // 세는 것과 넣는 것 사이에 다른 요청이 끼지 못하게 잠근다.
        locks.holdUntilCommit(Locks.Name.VISITORS)
        val now = clock.instant()
        if (store.liveVisitors(now) >= limits.maxVisitors) return null
        val ownerId = UUID.randomUUID()
        val accounts = reachableAccounts(now)
        store.createVisitor(ownerId, fault, now, now.plus(VISITOR_TTL), accounts)
        return ownerId to accounts
    }

    /** 도달 가능한 13개 조합의 새 계정(D13·D17). */
    fun reachableAccounts(now: Instant): List<Account> = Plan.entries.flatMap { plan ->
        SubscriptionStatus.entries.filter { reachable(plan, it) }.map { status ->
            Account(UUID.randomUUID(), Subscription(plan, status, endsAt(status, now)))
        }
    }

    fun accounts(ownerId: UUID): List<Account>? = store.accounts(ownerId, clock.instant())

    fun find(ownerId: UUID, accountId: UUID): AccountView? = store.find(ownerId, accountId, clock.instant())

    /** 등급은 두고 구독 상태만 바꾼다. */
    fun changeStatus(ownerId: UUID, accountId: UUID, status: SubscriptionStatus, expectedRevision: Long): ChangeResult {
        val now = clock.instant()
        val current = store.find(ownerId, accountId, now)?.takeIf { it.runId == null } ?: return ChangeResult.NotFound
        // D13: 등급은 바뀌지 않으므로 이 검사는 갱신과 경쟁하지 않는다.
        if (!reachable(current.subscription.plan, status)) return ChangeResult.NotAllowed
        val next = Subscription(current.subscription.plan, status, endsAt(status, now))
        return if (store.updateStatus(ownerId, accountId, expectedRevision, next, now)) {
            ChangeResult.Changed(Account(accountId, next, expectedRevision + 1))
        } else {
            ChangeResult.Conflict
        }
    }

    private fun endsAt(status: SubscriptionStatus, now: Instant): Instant? =
        if (status == SubscriptionStatus.CANCEL_SCHEDULED) now.plus(CANCEL_NOTICE) else null

    private companion object {
        val VISITOR_TTL: Duration = Duration.ofHours(1)
        val CANCEL_NOTICE: Duration = Duration.ofDays(14)
    }
}
