package lens.web

import com.fasterxml.jackson.annotation.JsonInclude
import lens.domain.Entitlement
import lens.domain.Notice
import lens.domain.Plan
import lens.domain.Subscription
import lens.domain.SubscriptionStatus

fun Plan.code(): String = name.lowercase().replaceFirstChar { it.uppercase() }
fun SubscriptionStatus.code(): String = name.lowercase()
fun Notice.code(): String = name.lowercase().replace('_', '-')

data class AccountDto(val plan: String, val status: String)

data class NoticeDto(val kind: String, @get:JsonInclude(JsonInclude.Include.NON_NULL) val endsAt: String?)

/** 잠긴 자리는 access 외의 필드를 아예 직렬화하지 않는다(R1). */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class ArticleDto(val access: String, val title: String? = null, val body: String? = null)

@JsonInclude(JsonInclude.Include.NON_NULL)
data class VideoDto(val access: String, val title: String? = null, val src: String? = null)

@JsonInclude(JsonInclude.Include.NON_NULL)
data class DownloadDto(val access: String, val name: String? = null, val href: String? = null)

data class ServiceResponse(
    val account: AccountDto,
    val notice: NoticeDto,
    val free: SyntheticContent.Article,
    val paid: ArticleDto,
    val video: VideoDto,
    val download: DownloadDto,
    val advert: String?,
) {
    companion object {
        private const val GRANTED = "granted"
        private const val LOCKED = "locked"

        fun of(subscription: Subscription, entitlement: Entitlement) = ServiceResponse(
            account = AccountDto(subscription.plan.code(), subscription.status.code()),
            notice = NoticeDto(
                entitlement.notice.code(),
                subscription.endsAt?.takeIf { entitlement.notice == Notice.ENDS_AT }?.toString(),
            ),
            free = SyntheticContent.FREE,
            paid = if (entitlement.paidArticle) {
                ArticleDto(GRANTED, SyntheticContent.PAID.title, SyntheticContent.PAID.body)
            } else {
                ArticleDto(LOCKED)
            },
            video = if (entitlement.lectureVideo) {
                VideoDto(GRANTED, SyntheticContent.VIDEO_TITLE, SyntheticContent.VIDEO_PATH)
            } else {
                VideoDto(LOCKED)
            },
            download = if (entitlement.materialDownload) {
                DownloadDto(GRANTED, SyntheticContent.MATERIAL_NAME, SyntheticContent.MATERIAL_PATH)
            } else {
                DownloadDto(LOCKED)
            },
            advert = SyntheticContent.ADVERT.takeIf { entitlement.advert },
        )
    }
}
