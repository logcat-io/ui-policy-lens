package lens

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val PAID = "트랜잭션 밖으로 빼고"

@DisplayName("SubscriptionChange: 데모 구독 상태 변경")
class SubscriptionChangePolicyTest {

    private class Visitor(val browser: Browser = Browser()) {
        private val accounts = browser.startDemo()
        val ultimate = accounts.getValue("Ultimate" to "active")
        val free = accounts.getValue("Free" to "active")

        init {
            check(browser.signIn(ultimate).statusCode() == 200)
        }

        fun change(status: String, revision: Long, account: String = ultimate, origin: String? = browser.baseUrl) =
            browser.change(
                "PATCH",
                "/api/demo/accounts/$account/subscription",
                """{"status":"$status","revision":$revision}""",
                origin,
            )

        fun service() = browser.get("/api/service").body()
        fun status() = browser.parse(service())["account"]["status"].asString()
    }

    @Nested
    @DisplayName("정책: P3.1 변경 뒤 첫 조회부터 새 권한을 적용한다")
    inner class ImmediatePolicy {

        @Test
        @DisplayName("P3.1 Ultimate를 expired·past_due로 바꾸면 같은 세션의 다음 응답과 파일 접근이 바로 잠긴다")
        fun change_ultimateToLocked_nextRequestLocked() {
            listOf("expired", "past_due").forEach { status ->
                val sut = Visitor()
                val sessionBefore = sut.browser.sessionId
                assertTrue(PAID in sut.service())

                val changed = sut.change(status, 0)

                assertEquals(200, changed.statusCode())
                assertEquals(1, sut.browser.parse(changed.body())["revision"].asLong())
                val body = sut.service()
                assertFalse(PAID in body)
                assertFalse("/api/files/" in body)
                assertEquals(403, sut.browser.get("/api/files/lecture-video").statusCode())
                assertEquals(403, sut.browser.get("/api/files/material").statusCode())
                assertEquals(sessionBefore, sut.browser.sessionId)
            }
        }

        @Test
        @DisplayName("P3.1 다시 active로 바꾸면 다음 응답에 유료 본문이 돌아온다")
        fun change_backToActive_unlocks() {
            val sut = Visitor()
            sut.change("expired", 0)

            assertEquals(200, sut.change("active", 1).statusCode())

            assertTrue(PAID in sut.service())
        }

        @Test
        @DisplayName("P3.1 cancel_scheduled로 바꾸면 종료일 안내와 함께 등급이 유지된다")
        fun change_toCancelScheduled_keepsPlanWithEndDate() {
            val sut = Visitor()

            sut.change("cancel_scheduled", 0)

            val body = sut.browser.parse(sut.service())
            assertEquals("ends-at", body["notice"]["kind"].asString())
            assertTrue(body["notice"]["endsAt"].asString().isNotBlank())
            assertEquals("granted", body["paid"]["access"].asString())
        }
    }

    @Nested
    @DisplayName("정책: D13 Free에는 유료 구독 상태가 없고 알 수 없는 입력은 거부한다")
    inner class InputPolicy {

        @Test
        @DisplayName("D13 Free를 expired로 바꾸면 400, 알 수 없는 status와 빠진 revision도 400이다")
        fun change_invalidInput_badRequest() {
            val sut = Visitor()

            assertEquals(400, sut.change("expired", 0, account = sut.free).statusCode())
            assertEquals(400, sut.change("paused", 0).statusCode())
            val noRevision = sut.browser.change(
                "PATCH",
                "/api/demo/accounts/${sut.ultimate}/subscription",
                """{"status":"expired"}""",
            )
            assertEquals(400, noRevision.statusCode())
            assertEquals("active", sut.status())
        }
    }

    @Nested
    @DisplayName("정책: ADR-003 남의 구독은 바꿀 수 없다")
    inner class OwnerPolicy {

        @Test
        @DisplayName("ADR-003 방문자 B가 A의 계정을 바꾸면 404이고 A의 상태는 그대로다")
        fun change_otherVisitorsAccount_notFound() {
            val a = Visitor()
            val b = Visitor()

            assertEquals(404, b.change("expired", 0, account = a.ultimate).statusCode())

            assertEquals("active", a.status())
        }
    }

    @Nested
    @DisplayName("정책: 동시 변경은 revision 조건부 갱신으로 하나만 성공한다")
    inner class ConcurrencyPolicy {

        @Test
        @DisplayName("CONC 지난 revision으로 바꾸면 409이고 상태는 그대로다")
        fun change_staleRevision_conflict() {
            val sut = Visitor()
            sut.change("expired", 0)

            assertEquals(409, sut.change("past_due", 0).statusCode())

            assertEquals("expired", sut.status())
        }

        @Test
        @DisplayName("CONC 같은 revision의 변경 8개가 동시에 오면 200 1개, 409 7개다 (20회)")
        fun change_eightConcurrentSameRevision_exactlyOneWins() {
            val pool = Executors.newFixedThreadPool(8)
            try {
                repeat(20) {
                    val sut = Visitor()
                    sut.browser.get("/api/demo/csrf")
                    val start = CountDownLatch(1)
                    val results = List(8) { index ->
                        pool.submit<Int> {
                            start.await()
                            sut.change(if (index % 2 == 0) "expired" else "past_due", 0).statusCode()
                        }
                    }
                    start.countDown()

                    val statuses = results.map { it.get(20, TimeUnit.SECONDS) }

                    assertEquals(listOf(200) + List(7) { 409 }, statuses.sorted())
                }
            } finally {
                pool.shutdownNow()
            }
        }
    }

    @Nested
    @DisplayName("정책: D29 Origin이 다른 상태 변경 요청은 거부한다")
    inner class OriginPolicy {

        @Test
        @DisplayName("D29 token이 맞아도 다른 Origin·null·Origin 없음의 PATCH는 403이고 상태는 그대로다")
        fun change_foreignOrMissingOrigin_forbidden() {
            val sut = Visitor()
            val port = sut.browser.baseUrl.substringAfterLast(':')

            listOf("https://evil.example", "null", "http://localhost:$port", "https://127.0.0.1:$port", null)
                .forEach { assertEquals(403, sut.change("expired", 0, origin = it).statusCode(), "origin=$it") }

            assertEquals("active", sut.status())
        }

        @Test
        @DisplayName("D29 다른 Origin의 방문자 생성·계정 로그인 POST도 403이다")
        fun post_foreignOrigin_forbidden() {
            val sut = Visitor()

            val create = Browser().change("POST", "/api/demo/session", origin = "https://evil.example")
            val signIn = sut.browser.change(
                "POST",
                "/api/demo/accounts/${sut.free}/sign-in",
                origin = "https://evil.example",
            )

            assertEquals(403, create.statusCode())
            assertEquals(403, signIn.statusCode())
        }
    }

    @Nested
    @DisplayName("정책: 방문자는 자기 계정 목록과 선택한 계정을 다시 읽을 수 있다")
    inner class ReadBackPolicy {

        @Test
        @DisplayName("P3.1 GET session은 바뀐 status와 revision, 선택한 계정을 돌려주고 비로그인은 401이다")
        fun current_afterChange_reflectsRevision() {
            val sut = Visitor()
            sut.change("expired", 0)

            val body = sut.browser.parse(sut.browser.get("/api/demo/session").body())

            assertEquals(sut.ultimate, body["currentAccountId"].asString())
            val account = body["accounts"].values().single { it["accountId"].asString() == sut.ultimate }
            assertEquals("expired", account["status"].asString())
            assertEquals(1, account["revision"].asLong())
            assertEquals(401, Browser().get("/api/demo/session").statusCode())
        }
    }
}
