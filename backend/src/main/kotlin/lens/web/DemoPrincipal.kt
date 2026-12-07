package lens.web

import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import java.io.Serializable
import java.util.UUID

/**
 * 세션에는 식별자만 둔다. 등급·상태는 매 요청 DB에서 읽는다.
 * accountId가 null이면 방문자일 뿐이고 콘텐츠 권한이 없다.
 */
data class DemoPrincipal(
    val ownerId: UUID,
    val accountId: UUID?,
    /** 있으면 검사기의 칸 세션이다. 콘텐츠만 읽는다. */
    val runId: UUID? = null,
) : Serializable

/** 방문자 제어 API는 칸 세션을 거부한다. */
fun DemoPrincipal.asVisitor(): DemoPrincipal =
    if (runId == null) this else throw ResponseStatusException(HttpStatus.FORBIDDEN)
