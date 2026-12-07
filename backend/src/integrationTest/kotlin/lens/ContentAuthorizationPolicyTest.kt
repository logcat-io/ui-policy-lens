package lens

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 서버의 상수를 가져오지 않고 canary를 따로 적는다.
private val PROTECTED = listOf("트랜잭션 밖으로 빼고", "락 대기 추적하기", "격리 수준 점검표", "/api/files/")

@DisplayName("ContentAuthorization: 권한에 맞는 콘텐츠만 전달")
class ContentAuthorizationPolicyTest {

    @Nested
    @DisplayName("정책: P1.1 권한 없는 콘텐츠는 응답에 없다")
    inner class NoLockedContentPolicy {

        @Test
        @DisplayName("P1.1 Basic × 만료 응답에는 유료 본문·영상·자료 내용과 주소가 0건이고 무료 글과 광고만 있다")
        fun service_basicExpired_containsNoProtectedContent() {
            val response = signedIn("Basic", "expired").get("/api/service")

            assertEquals(200, response.statusCode())
            assertEquals(emptyList(), PROTECTED.filter { it in response.body() })
            assertTrue("인덱스를 타지 않는 쿼리" in response.body())
            assertTrue("기계식 키보드" in response.body())
            assertEquals("private, no-store", response.headers().firstValue("cache-control").orElse(null))
        }

        @Test
        @DisplayName("P1.1 대조군: Basic × 정상 응답에는 유료 본문이 있고 영상·자료 주소는 없다")
        fun service_basicActive_containsPaidArticleOnly() {
            val body = signedIn("Basic", "active").get("/api/service").body()

            assertEquals(listOf("트랜잭션 밖으로 빼고"), PROTECTED.filter { it in body })
        }

        @Test
        @DisplayName("P1.1 비로그인은 401, 계정을 고르지 않은 방문자는 403이고 본문에 콘텐츠가 없다")
        fun service_withoutAccount_rejected() {
            val anonymous = Browser().get("/api/service")
            val visitorOnly = Browser().apply { startDemo() }.get("/api/service")

            assertEquals(401, anonymous.statusCode())
            assertEquals(403, visitorOnly.statusCode())
            listOf(anonymous, visitorOnly).forEach { response ->
                assertEquals(emptyList(), (PROTECTED - "/api/files/").filter { it in response.body() })
            }
        }
    }

    @Nested
    @DisplayName("정책: ADR-003 방문자는 자기 계정만 쓴다")
    inner class OwnerBoundaryPolicy {

        @Test
        @DisplayName("ADR-003 방문자 B가 방문자 A의 Ultimate accountId로 로그인하면 404이고 콘텐츠는 여전히 403이다")
        fun signIn_otherVisitorsAccount_notFound() {
            val aAccount = Browser().startDemo().getValue("Ultimate" to "active")
            val b = Browser().apply { startDemo() }

            val signIn = b.signIn(aAccount)

            assertEquals(404, signIn.statusCode())
            val content = b.get("/api/service")
            assertEquals(403, content.statusCode())
            assertFalse("트랜잭션 밖으로 빼고" in content.body())
        }

        @Test
        @DisplayName("ADR-003 방문자 한 명은 도달 가능한 13개 계정을 받고 두 방문자의 accountId는 겹치지 않는다")
        fun start_twoVisitors_ownDistinctAccounts() {
            val a = Browser().startDemo()
            val b = Browser().startDemo()

            assertEquals(13, a.size)
            assertEquals(listOf("Free" to "active"), a.keys.filter { it.first == "Free" })
            assertTrue(a.values.intersect(b.values.toSet()).isEmpty())
        }
    }

    @Nested
    @DisplayName("정책: 상태를 바꾸는 요청은 CSRF token이 있어야 한다")
    inner class CsrfPolicy {

        @Test
        @DisplayName("CSRF token 없는 방문자 생성 POST는 거부된다")
        fun start_withoutCsrfToken_rejected() {
            val status = Browser().send("POST", "/api/demo/session", "Origin" to DemoApp.baseUrl).statusCode()

            assertTrue(status == 401 || status == 403, "status=$status")
        }

        @Test
        @DisplayName("CSRF 계정 로그인을 하면 세션 ID가 바뀐다")
        fun signIn_ownAccount_rotatesSessionId() {
            val browser = Browser()
            val accounts = browser.startDemo()
            val before = browser.sessionId

            browser.signIn(accounts.getValue("Pro" to "active"))

            assertTrue(before != null && browser.sessionId != before)
        }
    }

    @Nested
    @DisplayName("정책: 결함은 fault-injection 프로필에서만 켤 수 있다")
    inner class FaultProfilePolicy {

        @Test
        @DisplayName("P2 기본 프로필에서 fault=hidden-leak 요청은 400이다")
        fun start_hiddenLeakWithoutProfile_badRequest() {
            assertEquals(400, Browser().post("/api/demo/session?fault=hidden-leak").statusCode())
        }

        @Test
        @DisplayName("P2 프로필을 켜면 Basic × 만료 응답에만 유료 본문이 남고 access는 locked다")
        fun service_hiddenLeakOn_leaksOnlyInBasicExpired() {
            DemoApp.start("fault-injection").use { app ->
                val url = DemoApp.urlOf(app)

                val leaked = signedIn("Basic", "expired", url, "hidden-leak")
                val body = leaked.get("/api/service").body()
                val otherCell = signedIn("Pro", "expired", url, "hidden-leak").get("/api/service").body()
                val otherVisitor = signedIn("Basic", "expired", url).get("/api/service").body()

                assertTrue("트랜잭션 밖으로 빼고" in body)
                assertEquals("locked", leaked.parse(body)["paid"]["access"].asString())
                assertFalse("트랜잭션 밖으로 빼고" in otherCell)
                assertFalse("트랜잭션 밖으로 빼고" in otherVisitor)
            }
        }
    }
}
