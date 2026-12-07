package lens.application

import lens.domain.Fault
import lens.domain.Subscription
import lens.domain.SubscriptionStatus
import java.time.Instant
import java.util.UUID

data class Account(
    val accountId: UUID,
    val subscription: Subscription,
    val revision: Long = 0,
    /** 만들 때의 상태. 상태를 바꾼 계정을 목록에서 구별한다. */
    val seedStatus: SubscriptionStatus = subscription.status,
)

/** runId가 있으면 검사용 사본이라 방문자가 직접 쓰지 못한다. */
data class AccountView(val subscription: Subscription, val fault: Fault, val revision: Long, val runId: UUID?)

/** 모든 연산이 ownerId를 받는다. accountId만으로 찾는 경로를 만들지 않는다(ADR-003). */
interface DemoStore {
    fun createVisitor(ownerId: UUID, fault: Fault, createdAt: Instant, expiresAt: Instant, accounts: List<Account>)

    /** 살아 있는 방문자 수. 생성 한도 검사에 쓴다. */
    fun liveVisitors(now: Instant): Int

    /** 만료됐거나 없는 방문자는 null. run 사본 계정은 빼고 돌려준다. */
    fun accounts(ownerId: UUID, now: Instant): List<Account>?

    /** 만료된 방문자이거나 남의 계정이면 null. */
    fun find(ownerId: UUID, accountId: UUID, now: Instant): AccountView?

    /** revision이 같을 때만 바꾸고 1을 올린다. 바꾼 행이 없으면 false. */
    fun updateStatus(ownerId: UUID, accountId: UUID, expectedRevision: Long, next: Subscription, now: Instant): Boolean
}
