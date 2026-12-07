package lens.domain

import java.time.Instant

// 선언 순서가 등급 순서다. 상위 등급은 하위를 포함한다(D10).
enum class Plan { FREE, BASIC, PRO, ULTIMATE }

enum class SubscriptionStatus { ACTIVE, PAST_DUE, CANCEL_SCHEDULED, EXPIRED }

enum class Notice { NONE, PAYMENT_METHOD, ENDS_AT, RESUBSCRIBE }

/** D13: Free에는 유료 구독 상태가 없다. */
fun reachable(plan: Plan, status: SubscriptionStatus): Boolean =
    plan != Plan.FREE || status == SubscriptionStatus.ACTIVE

data class Subscription(val plan: Plan, val status: SubscriptionStatus, val endsAt: Instant?)

/** 서버의 권한 판정. 검사기의 기대값과는 따로 쓴 규칙이다(D20). */
data class Entitlement(
    val paidArticle: Boolean,
    val lectureVideo: Boolean,
    val materialDownload: Boolean,
    val advert: Boolean,
    val notice: Notice,
) {
    companion object {
        fun of(subscription: Subscription, now: Instant): Entitlement {
            val (plan, status, endsAt) = subscription
            val stillPaidFor = endsAt != null && now.isBefore(endsAt)
            val effective = when (status) {
                SubscriptionStatus.ACTIVE -> plan
                SubscriptionStatus.PAST_DUE, SubscriptionStatus.EXPIRED -> Plan.FREE
                SubscriptionStatus.CANCEL_SCHEDULED -> if (stillPaidFor) plan else Plan.FREE
            }
            val notice = when (status) {
                SubscriptionStatus.ACTIVE -> Notice.NONE
                SubscriptionStatus.PAST_DUE -> Notice.PAYMENT_METHOD
                SubscriptionStatus.CANCEL_SCHEDULED -> if (stillPaidFor) Notice.ENDS_AT else Notice.RESUBSCRIBE
                SubscriptionStatus.EXPIRED -> Notice.RESUBSCRIBE
            }
            return Entitlement(
                paidArticle = effective >= Plan.BASIC,
                lectureVideo = effective >= Plan.PRO,
                materialDownload = effective >= Plan.ULTIMATE,
                advert = effective == Plan.FREE,
                notice = notice,
            )
        }
    }
}
