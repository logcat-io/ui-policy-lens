package lens

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.net.http.HttpResponse
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@DisplayName("AssetAuthorization: 파일 주소 직접 접근")
class AssetAuthorizationPolicyTest {

    /** Ultimate 응답에서 실제로 받은 주소. 테스트가 주소를 지어내지 않는다. */
    private fun urlsIssuedToUltimate(ultimate: Browser): Pair<String, String> {
        val body = ultimate.parse(ultimate.get("/api/service").body())
        return body["video"]["src"].asString() to body["download"]["href"].asString()
    }

    private fun Browser.attempts(path: String): List<HttpResponse<String>> =
        listOf(get(path), send("HEAD", path), get(path, "Range" to "bytes=0-9"))

    private fun assertDenied(status: Int, browser: Browser, path: String, who: String) {
        browser.attempts(path).forEach { response ->
            assertEquals(status, response.statusCode(), "$who ${response.request().method()} $path")
            assertFalse("LENS-" in response.body(), "$who $path")
        }
    }

    @Nested
    @DisplayName("정책: P1.2 파일 주소를 직접 열어도 권한 없는 세션과 비로그인은 거부한다")
    inner class DirectAccessPolicy {

        @Test
        @DisplayName("P1.2 Ultimate가 받은 영상·자료 주소는 Ultimate에게 GET 200, HEAD 200, Range 206이다")
        fun file_ultimate_allowed() {
            val ultimate = signedIn("Ultimate", "active")
            val (video, material) = urlsIssuedToUltimate(ultimate)

            listOf(video to "LENS-VIDEO", material to "LENS-MATE").forEach { (path, prefix) ->
                val (get, head, range) = ultimate.attempts(path)
                assertEquals(listOf(200, 200, 206), listOf(get, head, range).map { it.statusCode() }, path)
                assertTrue(get.body().startsWith(prefix))
                assertEquals(10, range.body().length)
            }
        }

        @Test
        @DisplayName("P1.2 만료·결제 실패·Free·Basic 세션이 같은 주소를 열면 403이다")
        fun file_reusedByUnentitledSession_forbidden() {
            val (video, material) = urlsIssuedToUltimate(signedIn("Ultimate", "active"))
            val denied = listOf(
                "Free" to "active",
                "Basic" to "active",
                "Basic" to "expired",
                "Ultimate" to "expired",
                "Ultimate" to "past_due",
            )

            denied.forEach { (plan, status) ->
                val browser = signedIn(plan, status)
                listOf(video, material).forEach { assertDenied(403, browser, it, "$plan/$status") }
            }
        }

        @Test
        @DisplayName("P1.2 Pro 정상은 영상 200, 자료 403이다")
        fun file_pro_videoOnly() {
            val (video, material) = urlsIssuedToUltimate(signedIn("Ultimate", "active"))
            val pro = signedIn("Pro", "active")

            assertEquals(200, pro.get(video).statusCode())
            assertDenied(403, pro, material, "Pro/active")
        }

        @Test
        @DisplayName("P1.2 비로그인은 401, 계정 없는 다른 방문자는 403이다")
        fun file_anonymousOrOtherVisitor_rejected() {
            val (video, material) = urlsIssuedToUltimate(signedIn("Ultimate", "active"))
            val otherVisitor = Browser().apply { startDemo() }

            listOf(video, material).forEach {
                assertDenied(401, Browser(), it, "anonymous")
                assertDenied(403, otherVisitor, it, "other visitor")
            }
        }
    }
}
