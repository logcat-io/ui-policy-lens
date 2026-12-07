package lens

import lens.application.Housekeeping
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.JsonNode
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private const val KEY = "test-runner-key"
private const val PAID = "트랜잭션 밖으로 빼고"
private const val PNG = "iVBORw0KGgo="

class MovableClock(private var now: Instant = Instant.now()) : Clock() {
    fun advance(by: Duration) {
        now = now.plus(by)
    }

    override fun instant() = now
    override fun getZone() = ZoneOffset.UTC
    override fun withZone(zone: java.time.ZoneId?) = this
}

open class ClockOverride {
    @Bean
    @Primary
    open fun movableClock() = MovableClock()
}

@DisplayName("Run: 실행 snapshot·격리·한도·만료")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RunPolicyTest {

    private lateinit var app: ConfigurableApplicationContext
    private lateinit var url: String
    private lateinit var db: JdbcTemplate

    @BeforeAll
    fun startApp() {
        app = DemoApp.start(
            "fault-injection",
            properties = listOf("--lens.runner-key=$KEY", "--lens.housekeeping-interval=PT1H"),
            sources = listOf(ClockOverride::class.java),
        )
        url = DemoApp.urlOf(app)
        db = JdbcTemplate(app.getBean(DataSource::class.java))
    }

    @AfterAll
    fun stopApp() = app.close()

    // claim은 전역 대기열을 보므로 앞 테스트의 run을 비운다.
    @BeforeEach
    fun emptyQueue() {
        db.update("delete from demo_visitor")
    }

    private fun visitor(fault: String = "none") = Browser(url).also { it.startDemo(fault) }

    private fun Browser.createRun(
        fault: String = "none",
        key: String = UUID.randomUUID().toString(),
        revision: Int = 1,
    ) = change("POST", "/api/runs", """{"fault":"$fault","fixtureRevision":$revision,"idempotencyKey":"$key"}""")

    private fun Browser.newRunId(fault: String = "none"): String {
        val response = createRun(fault)
        assertEquals(202, response.statusCode(), response.body())
        return parse(response.body())["runId"].asString()
    }

    private fun Browser.run(runId: String): JsonNode = parse(get("/api/runs/$runId").body())

    /** 검사기의 호출. cookie 인증이 아니라 내부 key만 쓴다. */
    private fun runner(path: String, body: String? = null, browser: Browser = Browser(url), key: String? = KEY) =
        browser.send(
            "POST",
            "/api/internal$path",
            *listOfNotNull(key?.let { "X-Lens-Runner-Key" to it }, "Content-Type" to "application/json").toTypedArray(),
            body = body,
        )

    private fun claim(): JsonNode? {
        val response: HttpResponse<String> = runner("/claim")
        return if (response.statusCode() == 204) null else Browser(url).parse(response.body())
    }

    private fun bootstrap(token: String, browser: Browser = Browser(url)) =
        runner("/bootstrap", """{"token":"$token"}""", browser)

    private fun record(
        claimed: JsonNode,
        cellId: String,
        verdict: String = "match",
        attempt: String? = null,
        screenshot: String? = PNG,
    ) =
        runner(
            "/runs/${claimed["runId"].asString()}/cells/$cellId",
            """{"attemptId":"${attempt ?: claimed["attemptId"].asString()}","verdict":"$verdict",
               "evidence":{"differences":[],"marker":"$cellId"},"screenshot":${screenshot?.let { "\"$it\"" }}}""",
        )

    private fun finish(claimed: JsonNode) = runner(
        "/runs/${claimed["runId"].asString()}/finish",
        """{"attemptId":"${claimed["attemptId"].asString()}","oracleRevision":"abc"}""",
    )

    private fun JsonNode.token(cellId: String) =
        this["cells"].values().single { it["cellId"].asString() == cellId }["token"].asString()

    private fun JsonNode.cell(cellId: String) = this["cells"].values().single { it["cellId"].asString() == cellId }

    @Nested
    @DisplayName("정책: P4.1 P4.2 run은 16칸이고 도달 불가 3칸은 이유와 함께 남는다")
    inner class SixteenCellsPolicy {

        @Test
        @DisplayName("P4.1 새 run은 16칸이고 13칸은 판정 전, Free의 3칸은 unreachable과 이유다")
        fun create_newRun_sixteenCells() {
            val sut = visitor()

            val run = sut.run(sut.newRunId())

            assertEquals("queued", run["status"].asString())
            assertEquals(1, run["fixtureRevision"].asInt())
            assertTrue(run["buildSha"].asString().isNotBlank())
            assertEquals(16, run["cells"].values().map { it["cellId"].asString() }.toSet().size)
            val unreachable = run["cells"].values().filter { !it["reachable"].asBoolean() }
            assertEquals(
                listOf("free-cancel_scheduled", "free-expired", "free-past_due"),
                unreachable.map { it["cellId"].asString() }.sorted(),
            )
            unreachable.forEach {
                assertEquals("unreachable", it["verdict"].asString())
                assertEquals("Free에는 이 구독 상태가 없어", it["reason"].asString())
            }
            assertTrue(run["cells"].values().filter { it["reachable"].asBoolean() }.all { it["verdict"].isNull })
        }

        @Test
        @DisplayName("P4.1 비로그인 401, 알 수 없는 결함 400, 지난 fixtureRevision 409")
        fun create_invalid_rejected() {
            assertEquals(401, Browser(url).createRun().statusCode())
            assertEquals(400, visitor().createRun(fault = "break-all").statusCode())
            assertEquals(409, visitor().createRun(revision = 0).statusCode())
        }
    }

    @Nested
    @DisplayName("정책: D22 run은 방문자가 바꿀 수 없는 계정 사본과 결함을 고정한다")
    inner class SnapshotPolicy {

        @Test
        @DisplayName("D22 run 생성 뒤 구독을 바꿔도 run 칸의 계정은 원래 상태이고 계정 목록은 13개 그대로다")
        fun change_afterRun_snapshotUntouched() {
            val sut = visitor()
            val ultimate = sut.startDemo().getValue("Ultimate" to "active")
            sut.signIn(ultimate)
            sut.newRunId()
            sut.change("PATCH", "/api/demo/accounts/$ultimate/subscription", """{"status":"expired","revision":0}""")
            val claimed = claim()!!
            val cellBrowser = Browser(url)

            assertEquals(200, bootstrap(claimed.token("ultimate-active"), cellBrowser).statusCode())

            assertTrue(PAID in cellBrowser.get("/api/service").body())
            assertEquals(13, sut.parse(sut.get("/api/demo/session").body())["accounts"].size())
        }

        @Test
        @DisplayName("D22 방문자는 run 계정 사본에 로그인하거나 상태를 바꿀 수 없다(404)")
        fun runAccount_notReachableByVisitor() {
            val sut = visitor()
            val runId = sut.newRunId()
            val subject = sut.run(runId).cell("basic-active")["subjectId"].asString()

            assertEquals(404, sut.signIn(subject).statusCode())
            val change = sut.change(
                "PATCH",
                "/api/demo/accounts/$subject/subscription",
                """{"status":"expired","revision":0}""",
            )
            assertEquals(404, change.statusCode())
        }

        @Test
        @DisplayName("D22 결함은 run마다 고정된다. 같은 방문자의 hidden-leak run만 Basic × 만료가 샌다")
        fun fault_perRun() {
            val sut = visitor()
            val bodies = listOf("hidden-leak", "none").map { fault ->
                sut.newRunId(fault)
                val claimed = claim()!!
                val cell = Browser(url).also { bootstrap(claimed.token("basic-expired"), it) }
                cell.get("/api/service").body().also { finish(claimed) }
            }

            assertTrue(PAID in bodies[0])
            assertFalse(PAID in bodies[1])
        }
    }

    @Nested
    @DisplayName("정책: ADR-003 방문자는 서로의 run·증거에 접근하지 못한다")
    inner class IsolationPolicy {

        @Test
        @DisplayName("ADR-003 두 방문자가 동시에 run을 돌려도 상대 run·칸·캡처는 404이고 계정이 겹치지 않는다")
        fun twoVisitors_crossAccess_notFound() {
            val a = visitor()
            val b = visitor()
            val runA = a.newRunId()
            val runB = b.newRunId()
            listOf(claim()!!, claim()!!).forEach { record(it, "basic-active") }

            listOf("", "/cells/basic-active", "/cells/basic-active/screenshot").forEach { suffix ->
                assertEquals(200, a.get("/api/runs/$runA$suffix").statusCode(), "own $suffix")
                assertEquals(404, b.get("/api/runs/$runA$suffix").statusCode(), "b reads a $suffix")
                assertEquals(404, a.get("/api/runs/$runB$suffix").statusCode(), "a reads b $suffix")
                assertEquals(401, Browser(url).get("/api/runs/$runA$suffix").statusCode(), "anonymous $suffix")
            }
            val subjects = { v: Browser, id: String -> v.run(id)["cells"].values().mapNotNull { it["subjectId"].textValueOrNull() }.toSet() }
            assertTrue(subjects(a, runA).intersect(subjects(b, runB)).isEmpty())
        }

        @Test
        @DisplayName("ADR-003 칸 세션은 칸마다 다르고 run 생성·상태 변경·방문자 API는 403이다")
        fun cellSession_separateAndContentOnly() {
            val sut = visitor()
            sut.newRunId()
            val claimed = claim()!!
            val first = Browser(url)
            val second = Browser(url)

            bootstrap(claimed.token("basic-active"), first)
            bootstrap(claimed.token("pro-active"), second)

            assertNotEquals(first.sessionId, second.sessionId)
            assertTrue("락 대기 추적하기" !in first.get("/api/service").body())
            assertTrue("락 대기 추적하기" in second.get("/api/service").body())
            assertEquals(403, first.createRun().statusCode())
            assertEquals(403, first.get("/api/demo/session").statusCode())
            assertEquals(403, first.post("/api/demo/session").statusCode())
            val runId = claimed["runId"].asString()
            val subject = UUID.randomUUID().toString()
            assertEquals(403, first.get("/api/runs/$runId").statusCode())
            assertEquals(403, first.post("/api/demo/accounts/$subject/sign-in").statusCode())
            val change = first.change(
                "PATCH",
                "/api/demo/accounts/$subject/subscription",
                """{"status":"expired","revision":0}""",
            )
            assertEquals(403, change.statusCode())
        }

        @Test
        @DisplayName("ADR-003 bootstrap token은 한 번만 쓰고, key가 없거나 틀리면 내부 API는 404다")
        fun internalApi_oneTimeAndKeyed() {
            visitor().newRunId()
            val claimed = claim()!!
            val token = claimed.token("basic-active")

            assertEquals(200, bootstrap(token).statusCode())
            assertEquals(404, bootstrap(token).statusCode())
            assertEquals(404, runner("/claim", key = null).statusCode())
            assertEquals(404, runner("/claim", key = "wrong").statusCode())
        }
    }

    @Nested
    @DisplayName("정책: P5.1 결함 3종은 정해진 칸의 실제 응답을 바꾼다")
    inner class FaultPolicy {

        private fun service(fault: String, cellId: String): java.net.http.HttpResponse<String> {
            db.update("delete from demo_visitor")
            visitor().newRunId(fault)
            val cell = Browser(url).also { bootstrap(claim()!!.token(cellId), it) }
            return cell.get("/api/service")
        }

        private fun paid(response: java.net.http.HttpResponse<String>) = Browser(url).parse(response.body())["paid"]

        private fun screenFault(response: java.net.http.HttpResponse<String>) =
            response.headers().firstValue("X-Lens-Screen-Fault").orElse(null)

        @Test
        @DisplayName("P5.1 visible-leak는 Basic × 만료의 유료 본문을 granted로 보낸다")
        fun visibleLeak_basicExpired_grantedWithBody() {
            val response = service("visible-leak", "basic-expired")

            assertEquals("granted", paid(response)["access"].asString())
            assertTrue(PAID in response.body())
            assertFalse(PAID in service("visible-leak", "pro-expired").body())
        }

        @Test
        @DisplayName("P5.1 false-lock은 Basic × 정상의 본문은 그대로 두고 화면 결함 header만 붙인다")
        fun falseLock_basicActive_bodyIntactWithHeader() {
            val response = service("false-lock", "basic-active")

            assertEquals("granted", paid(response)["access"].asString())
            assertTrue(PAID in response.body())
            assertEquals("lock-paid", screenFault(response))
            assertEquals(null, screenFault(service("false-lock", "pro-active")))
            assertEquals(null, screenFault(service("none", "basic-active")))
        }
    }

    @Nested
    @DisplayName("정책: D37 bootstrap token은 발급 후 60초가 지나면 쓸 수 없다")
    inner class BootstrapExpiryPolicy {

        @Test
        @DisplayName("D37 59초에는 200, 60초를 넘기면 404다")
        fun bootstrap_afterSixtySeconds_notFound() {
            visitor().newRunId()
            val claimed = claim()!!
            val clock = app.getBean(MovableClock::class.java)

            clock.advance(Duration.ofSeconds(59))
            assertEquals(200, bootstrap(claimed.token("basic-active")).statusCode())
            clock.advance(Duration.ofSeconds(2))

            assertEquals(404, bootstrap(claimed.token("pro-active")).statusCode())
        }
    }

    @Nested
    @DisplayName("정책: P5.3 검사하지 못한 칸은 일치가 아니다")
    inner class UninspectedPolicy {

        @Test
        @DisplayName("P5.3 결과 없이 끝난 run의 남은 칸은 uninspected이고 match는 보고한 칸뿐이다")
        fun finish_missingCells_uninspected() {
            val sut = visitor()
            val runId = sut.newRunId()
            val claimed = claim()!!
            record(claimed, "basic-active")

            assertEquals(200, finish(claimed).statusCode())

            val verdicts = sut.run(runId)["cells"].values().groupingBy { it["verdict"].asString() }.eachCount()
            assertEquals(mapOf("match" to 1, "uninspected" to 12, "unreachable" to 3), verdicts)
        }

        @Test
        @DisplayName("P5.3 시간 초과한 run은 failed·uninspected가 되고 늦게 온 결과는 409다")
        fun stale_run_lateResultRejected() {
            val sut = visitor()
            val runId = sut.newRunId()
            val claimed = claim()!!
            app.getBean(MovableClock::class.java).advance(Duration.ofSeconds(100))

            app.getBean(Housekeeping::class.java).sweep()

            assertEquals(409, record(claimed, "basic-active").statusCode())
            val run = sut.run(runId)
            assertEquals("failed", run["status"].asString())
            assertEquals("uninspected", run.cell("basic-active")["verdict"].asString())
        }

        @Test
        @DisplayName("P5.3 캡처 없는 match·mismatch 보고는 400이고 칸은 판정 전으로 남는다")
        fun record_verdictWithoutScreenshot_badRequest() {
            val sut = visitor()
            val runId = sut.newRunId()
            val claimed = claim()!!

            listOf("match", "mismatch").forEach {
                assertEquals(400, record(claimed, "basic-active", it, screenshot = null).statusCode(), it)
            }
            assertEquals(400, record(claimed, "basic-active", screenshot = "").statusCode())

            assertTrue(sut.run(runId).cell("basic-active")["verdict"].isNull)
            assertEquals(200, record(claimed, "basic-active", "uninspected", screenshot = null).statusCode())
        }

        @Test
        @DisplayName("P5.3 다른 attemptId, 이미 판정한 칸, 도달 불가 칸의 결과는 409다")
        fun record_wrongAttemptOrTwice_conflict() {
            visitor().newRunId()
            val claimed = claim()!!

            assertEquals(409, record(claimed, "basic-active", attempt = UUID.randomUUID().toString()).statusCode())
            assertEquals(200, record(claimed, "basic-active", "mismatch").statusCode())
            assertEquals(409, record(claimed, "basic-active", "match").statusCode())
            assertEquals(409, record(claimed, "free-expired").statusCode())
        }
    }

    @Nested
    @DisplayName("정책: D30 생성 한도를 넘으면 429, 같은 요청의 재시도는 같은 run이다")
    inner class LimitPolicy {

        @Test
        @DisplayName("D30 방문자당 진행 중 run은 1개고, 전체 대기·실행은 6개를 넘지 못한다")
        fun create_overLimits_tooMany() {
            val first = visitor()
            first.newRunId()
            assertEquals(429, first.createRun().statusCode())

            repeat(5) { visitor().newRunId() }

            assertEquals(429, visitor().createRun().statusCode())
        }

        @Test
        @DisplayName("D30 같은 idempotencyKey·내용은 같은 runId, 다른 내용은 409다")
        fun create_retry_sameRun() {
            val sut = visitor()
            val key = UUID.randomUUID().toString()

            val first = sut.createRun("none", key).body()
            val retry = sut.createRun("none", key)

            assertEquals(202, retry.statusCode())
            assertEquals(first, retry.body())
            assertEquals(409, sut.createRun("hidden-leak", key).statusCode())
        }

        @Test
        @DisplayName("CONC 같은 방문자의 run 생성 8개가 동시에 와도 run은 1개다")
        fun create_concurrent_oneRun() {
            val sut = visitor()
            sut.get("/api/demo/csrf")
            val pool = Executors.newFixedThreadPool(8)
            val start = CountDownLatch(1)

            val results = List(8) { pool.submit<Int> { start.await(); sut.createRun().statusCode() } }
            start.countDown()
            val statuses = results.map { it.get(20, TimeUnit.SECONDS) }.sorted()
            pool.shutdownNow()

            assertEquals(listOf(202) + List(7) { 429 }, statuses)
        }

        @Test
        @DisplayName("CONC 대기 run 6개를 8개 검사기가 동시에 가져가면 2개만 실행되고 겹치지 않는다")
        fun claim_concurrent_twoRunning() {
            repeat(6) { visitor().newRunId() }
            val pool = Executors.newFixedThreadPool(8)
            val start = CountDownLatch(1)

            val results = List(8) { pool.submit<String?> { start.await(); claim()?.get("runId")?.asString() } }
            start.countDown()
            val claimed = results.mapNotNull { it.get(20, TimeUnit.SECONDS) }
            pool.shutdownNow()

            assertEquals(2, claimed.size)
            assertEquals(2, claimed.toSet().size)
        }

        @Test
        @DisplayName("D30 살아 있는 방문자가 한도(3)에 닿으면 방문자 생성은 429다")
        fun startDemo_overVisitorCap_tooMany() {
            DemoApp.start(properties = listOf("--lens.limits.max-visitors=3")).use { small ->
                val smallUrl = DemoApp.urlOf(small)
                repeat(3) { Browser(smallUrl).startDemo() }

                assertEquals(429, Browser(smallUrl).post("/api/demo/session").statusCode())
            }
        }
    }

    @Nested
    @DisplayName("정책: SEC-03 만료된 방문자는 sweep 전에도 run·칸·캡처를 읽거나 만들 수 없다")
    inner class ExpiredOwnerPolicy {

        private fun expire() = db.update("update demo_visitor set expires_at = now() - interval '1 hour'")

        private fun runCount() = db.queryForObject("select count(*) from demo_run", Int::class.java)!!

        @Test
        @DisplayName("SEC-03 run은 미만료, 방문자만 만료면 session 401, run·칸·캡처 404다")
        fun read_expiredOwner_rejected() {
            val sut = visitor()
            val runId = sut.newRunId()
            record(claim()!!, "basic-active")
            assertEquals(200, sut.get("/api/runs/$runId/cells/basic-active/screenshot").statusCode())

            expire()

            assertEquals(401, sut.get("/api/demo/session").statusCode())
            listOf("", "/cells/basic-active", "/cells/basic-active/screenshot").forEach {
                assertEquals(404, sut.get("/api/runs/$runId$it").statusCode(), it)
            }
        }

        @Test
        @DisplayName("SEC-03 만료 방문자의 새 run 생성과 같은 key 재시도는 401이고 run이 늘지 않는다")
        fun create_expiredOwner_unauthorized() {
            val retrying = visitor()
            val key = UUID.randomUUID().toString()
            assertEquals(202, retrying.createRun("none", key).statusCode())
            val idle = visitor()

            expire()

            assertEquals(401, retrying.createRun("none", key).statusCode(), "same key")
            assertEquals(401, idle.createRun().statusCode(), "new run")
            assertEquals(1, runCount())
        }

        @Test
        @DisplayName("SEC-03 만료 방문자의 대기 run은 claim되지 않고 발급한 token은 bootstrap 404다")
        fun runner_expiredOwner_nothing() {
            visitor().newRunId()
            val claimed = claim()!!
            visitor().newRunId()

            expire()

            assertEquals(null, claim())
            assertEquals(404, bootstrap(claimed.token("basic-active")).statusCode())
        }

        @Test
        @DisplayName("CONC SEC-03 만료 owner의 삭제가 진행 중일 때 온 생성은 500 없이 401이다")
        fun create_whileSweepDeletes_unauthorized() {
            val sut = visitor()
            sut.get("/api/demo/csrf")
            val sweeper = app.getBean(DataSource::class.java).connection
            val pool = Executors.newSingleThreadExecutor()
            try {
                sweeper.autoCommit = false
                // 삭제는 했고 commit 전이다. 생성 요청은 그 사이에 들어온다.
                sweeper.createStatement().use { it.executeUpdate("delete from demo_visitor") }
                val created = pool.submit<Int> { sut.createRun().statusCode() }
                awaitBlocked()
                sweeper.commit()

                assertEquals(401, created.get(20, TimeUnit.SECONDS))
                assertEquals(0, runCount())
            } finally {
                sweeper.close()
                pool.shutdownNow()
            }
        }

        // 생성 트랜잭션이 삭제의 행 잠금에 걸릴 때까지 기다린다.
        private fun awaitBlocked() {
            repeat(200) {
                val waiting = db.queryForObject(
                    "select count(*) from pg_stat_activity where datname = current_database() and wait_event_type = 'Lock'",
                    Int::class.java,
                )!!
                if (waiting > 0) return
                Thread.sleep(50)
            }
            error("run creation never waited for the delete")
        }
    }

    @Nested
    @DisplayName("정책: SEC-04 내부 API는 본문을 읽기 전에 key를 확인하고 본문 크기를 제한한다")
    inner class InternalBodyPolicy {

        private val paths = listOf(
            "/claim",
            "/bootstrap",
            "/runs/${UUID.randomUUID()}/cells/basic-active",
            "/runs/${UUID.randomUUID()}/finish",
            "/not-a-handler",
        )
        private val huge = """{"token":"${"x".repeat(3_500_000)}"}"""

        // 거부한 본문을 서버가 다 받아 주지 않아, 이보다 크면 클라이언트가 응답 대신 연결 끊김을 볼 수 있다.
        private val large = """{"token":"${"x".repeat(1_500_000)}"}"""

        @Test
        @DisplayName("SEC-04 key가 없거나 틀리면 깨진 JSON·큰 본문도 모든 내부 경로에서 404다")
        fun noKey_anyBody_notFound() {
            paths.forEach { path ->
                listOf("{", """{"token":"x"}""", large).forEach { body ->
                    listOf(null, "wrong").forEach { key ->
                        val status = runner(path, body, key = key).statusCode()
                        assertEquals(404, status, "$path key=$key length=${body.length}")
                    }
                }
            }
        }

        @Test
        @DisplayName("SEC-04 key가 없으면 본문을 한 바이트도 받기 전에 404다")
        fun noKey_headersOnly_notFound() {
            val target = URI.create(url)

            val statusLine = Socket(target.host, target.port).use { socket ->
                // 서버가 본문을 읽으려 하면 오지 않는 본문을 기다리다 시간 초과가 난다.
                socket.soTimeout = 5_000
                socket.getOutputStream().write(
                    ("POST /api/internal/bootstrap HTTP/1.1\r\nHost: ${target.authority}\r\n" +
                        "Content-Type: application/json\r\nContent-Length: 4000000\r\n\r\n").toByteArray(),
                )
                socket.getInputStream().bufferedReader().readLine()
            }

            assertTrue(statusLine.startsWith("HTTP/1.1 404"), statusLine)
        }

        @Test
        @DisplayName("SEC-04 key가 맞아도 한도를 넘는 본문은 Content-Length가 있든 없든 413이다")
        fun withKey_oversized_tooLarge() {
            assertEquals(413, runner("/bootstrap", huge).statusCode())

            val chunked = HttpRequest.newBuilder(URI.create("$url/api/internal/bootstrap"))
                .header("X-Lens-Runner-Key", KEY)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream { huge.byteInputStream() })
                .build()
            val response = HttpClient.newHttpClient().send(chunked, HttpResponse.BodyHandlers.ofString())

            assertEquals(413, response.statusCode())
        }

        @Test
        @DisplayName("SEC-04 한도 안의 가장 큰 증거와 캡처는 받는다")
        fun withKey_largestAllowed_accepted() {
            visitor().newRunId()
            val claimed = claim()!!
            val screenshot = "A".repeat(2_000_000)

            assertEquals(200, record(claimed, "basic-active", screenshot = screenshot).statusCode())
        }
    }

    @Nested
    @DisplayName("정책: D30 만료된 방문자·run·증거는 읽을 수 없고 삭제된다")
    inner class ExpiryPolicy {

        private fun count(table: String) = db.queryForObject("select count(*) from $table", Int::class.java)!!

        @Test
        @DisplayName("D30 15분이 지난 run은 404이고 sweep이 run·칸·사본 계정을 지운다. 방문자는 남는다")
        fun sweep_afterEvidenceTtl_runDeleted() {
            val sut = visitor()
            val runId = sut.newRunId()
            record(claim()!!, "basic-active")
            app.getBean(MovableClock::class.java).advance(Duration.ofMinutes(16))

            assertEquals(404, sut.get("/api/runs/$runId").statusCode())
            assertEquals(404, sut.get("/api/runs/$runId/cells/basic-active/screenshot").statusCode())
            app.getBean(Housekeeping::class.java).sweep()

            assertEquals(listOf(1, 0, 0, 13), listOf("demo_visitor", "demo_run", "demo_run_cell", "fixture_account").map(::count))
        }

        @Test
        @DisplayName("D30 1시간이 지난 방문자는 401이고 sweep이 모든 행을 지운다")
        fun sweep_afterVisitorTtl_allDeleted() {
            val sut = visitor()
            sut.newRunId()
            app.getBean(MovableClock::class.java).advance(Duration.ofMinutes(61))

            assertEquals(401, sut.get("/api/demo/session").statusCode())
            app.getBean(Housekeeping::class.java).sweep()

            assertEquals(listOf(0, 0, 0, 0), listOf("demo_visitor", "demo_run", "demo_run_cell", "fixture_account").map(::count))
        }
    }
}

private fun JsonNode.textValueOrNull(): String? = if (isNull) null else asString()
