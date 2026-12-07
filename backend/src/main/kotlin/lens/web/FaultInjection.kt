package lens.web

import lens.domain.Fault
import lens.domain.Plan
import lens.domain.Subscription
import lens.domain.SubscriptionStatus
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

/** 결함이 적용된 응답. screenFault가 있으면 header로 화면 쪽 결함을 켠다. */
data class Delivery(val body: ServiceResponse, val screenFault: String? = null)

/** 결함 코드는 `fault-injection` 프로필에서만 로드한다. 적용 칸은 결함마다 고정이다. */
interface FaultInjection {
    fun supports(fault: Fault): Boolean
    fun apply(fault: Fault, subscription: Subscription, response: ServiceResponse): Delivery
}

@Component
@Profile("!fault-injection")
class NoFaultInjection : FaultInjection {
    override fun supports(fault: Fault) = fault == Fault.NONE
    override fun apply(fault: Fault, subscription: Subscription, response: ServiceResponse) = Delivery(response)
}

@Component
@Profile("fault-injection")
class DemoFaultInjection : FaultInjection {
    override fun supports(fault: Fault) = true

    override fun apply(fault: Fault, subscription: Subscription, response: ServiceResponse): Delivery {
        val basicExpired = subscription.plan == Plan.BASIC && subscription.status == SubscriptionStatus.EXPIRED
        val basicActive = subscription.plan == Plan.BASIC && subscription.status == SubscriptionStatus.ACTIVE
        return when {
            fault == Fault.HIDDEN_LEAK && basicExpired ->
                Delivery(response.copy(paid = response.paid.copy(body = SyntheticContent.PAID.body)))
            fault == Fault.VISIBLE_LEAK && basicExpired ->
                Delivery(
                    response.copy(paid = ArticleDto("granted", SyntheticContent.PAID.title, SyntheticContent.PAID.body)),
                )
            fault == Fault.FALSE_LOCK && basicActive -> Delivery(response, screenFault = "lock-paid")
            else -> Delivery(response)
        }
    }
}
