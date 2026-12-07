package lens.web

import lens.application.AccountView
import lens.application.DemoSessions
import lens.domain.Entitlement
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.Resource
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.time.Clock

@RestController
class ContentController(
    private val sessions: DemoSessions,
    private val faults: FaultInjection,
    private val clock: Clock,
) {

    @GetMapping("/api/service")
    fun service(@AuthenticationPrincipal principal: DemoPrincipal): ResponseEntity<ServiceResponse> {
        val (view, entitlement) = current(principal)
        val response = ServiceResponse.of(view.subscription, entitlement)
        val delivery = faults.apply(view.fault, view.subscription, response)
        val ok = ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE)
        delivery.screenFault?.let { ok.header("X-Lens-Screen-Fault", it) }
        return ok.body(delivery.body)
    }

    // GET·HEAD·Range가 모두 이 메서드를 지나므로 매번 현재 권한을 확인한다.
    @GetMapping(SyntheticContent.VIDEO_PATH)
    fun video(@AuthenticationPrincipal principal: DemoPrincipal): ResponseEntity<Resource> =
        file(current(principal).second.lectureVideo, SyntheticContent.VIDEO_BYTES, MediaType.parseMediaType("video/mp4"))

    @GetMapping(SyntheticContent.MATERIAL_PATH)
    fun material(@AuthenticationPrincipal principal: DemoPrincipal): ResponseEntity<Resource> =
        file(current(principal).second.materialDownload, SyntheticContent.MATERIAL_BYTES, MediaType.APPLICATION_OCTET_STREAM)

    /** 권한을 세션에 담지 않는다. 요청마다 한 번 읽은 구독으로 판정과 응답을 만든다. */
    private fun current(principal: DemoPrincipal): Pair<AccountView, Entitlement> {
        val view = principal.accountId?.let { sessions.find(principal.ownerId, it) }
            ?: throw ResponseStatusException(HttpStatus.FORBIDDEN)
        return view to Entitlement.of(view.subscription, clock.instant())
    }

    private fun file(allowed: Boolean, bytes: ByteArray, type: MediaType): ResponseEntity<Resource> {
        if (!allowed) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
            .contentType(type)
            .body(ByteArrayResource(bytes))
    }

    private companion object {
        const val NO_STORE = "private, no-store"
    }
}
