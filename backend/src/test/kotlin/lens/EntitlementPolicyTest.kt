package lens

import lens.domain.Entitlement
import lens.domain.Notice
import lens.domain.Plan
import lens.domain.Subscription
import lens.domain.SubscriptionStatus
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals

@DisplayName("Entitlement: 등급과 구독 상태의 권한 판정")
class EntitlementPolicyTest {

    private val now = Instant.parse("2026-12-04T00:00:00Z")
    private val later = Instant.parse("2026-12-18T00:00:00Z")

    // 조립서 D18 표를 손으로 옮긴 값: 유료 아티클, 영상, 자료, 광고
    private val free = listOf(false, false, false, true)
    private val basic = listOf(true, false, false, false)
    private val pro = listOf(true, true, false, false)
    private val ultimate = listOf(true, true, true, false)

    private fun sut(plan: Plan, status: SubscriptionStatus, endsAt: Instant? = later, at: Instant = now) =
        Entitlement.of(Subscription(plan, status, endsAt), at)

    private fun Entitlement.row() = listOf(paidArticle, lectureVideo, materialDownload, advert)

    @Nested
    @DisplayName("정책: P1.3 도달 가능한 13조합이 권한 표를 따른다")
    inner class MatrixPolicy {

        @Test
        @DisplayName("P1.3 정상과 종료일 전 해지 예약은 등급 그대로, 결제 실패와 만료는 Free와 같다")
        fun of_thirteenReachableCells_matchPermissionTable() {
            assertEquals(free, sut(Plan.FREE, SubscriptionStatus.ACTIVE).row())
            mapOf(Plan.BASIC to basic, Plan.PRO to pro, Plan.ULTIMATE to ultimate).forEach { (plan, own) ->
                assertEquals(own, sut(plan, SubscriptionStatus.ACTIVE).row(), "$plan active")
                assertEquals(own, sut(plan, SubscriptionStatus.CANCEL_SCHEDULED).row(), "$plan cancel_scheduled")
                assertEquals(free, sut(plan, SubscriptionStatus.PAST_DUE).row(), "$plan past_due")
                assertEquals(free, sut(plan, SubscriptionStatus.EXPIRED).row(), "$plan expired")
            }
        }

        @Test
        @DisplayName("P1.3 해지 예약의 종료 시각에 도달하면 Free 권한이 된다")
        fun of_cancelScheduledAtEndsAt_locks() {
            val oneBefore = sut(Plan.ULTIMATE, SubscriptionStatus.CANCEL_SCHEDULED, at = later.minusMillis(1))
            val atEnd = sut(Plan.ULTIMATE, SubscriptionStatus.CANCEL_SCHEDULED, at = later)

            assertEquals(ultimate, oneBefore.row())
            assertEquals(free, atEnd.row())
        }

        @Test
        @DisplayName("P1.3 상태별 안내는 없음, 결제 수단 확인, 종료일, 다시 구독이다")
        fun of_eachStatus_notice() {
            assertEquals(
                listOf(Notice.NONE, Notice.PAYMENT_METHOD, Notice.ENDS_AT, Notice.RESUBSCRIBE),
                SubscriptionStatus.entries.map { sut(Plan.PRO, it).notice },
            )
        }
    }
}
