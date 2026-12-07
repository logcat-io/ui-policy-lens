package lens

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.Executors
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** T3(SEC-01): 신뢰한 peer에서만 X-Real-IP를 쓰고, IP당 rolling 60초에 신규 방문자 5회까지만 만든다. */
@DisplayName("T3 신뢰 client IP와 생성 제한")
class CreateLimitPolicyTest {

    private fun post(browser: Browser, path: String = "/api/demo/session"): HttpResponse<String> = browser.post(path)

    private fun visitor(base: String, ip: String?, vararg more: Pair<String, String>) =
        Browser(base, listOfNotNull(ip?.let { "X-Real-IP" to it }) + more)

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("신뢰 proxy에서 온 요청")
    inner class TrustedPeer {
        private lateinit var app: ConfigurableApplicationContext
        private lateinit var url: String
        private lateinit var db: JdbcTemplate

        @BeforeAll
        fun start() {
            app = DemoApp.start(
                "fault-injection",
                properties = listOf("--lens.trusted-proxy-cidrs=127.0.0.1/32", "--lens.create-limit.per-window=5", "--lens.housekeeping-interval=PT1H"),
                sources = listOf(ClockOverride::class.java),
            )
            url = DemoApp.urlOf(app)
            db = JdbcTemplate(app.getBean(DataSource::class.java))
        }

        @AfterAll
        fun stop() = app.close()

        @BeforeEach
        fun reset() {
            db.update("delete from demo_visitor")
            app.getBean(lens.web.CreateRateLimiter::class.java).clear()
        }

        private val clock get() = app.getBean(MovableClock::class.java)

        @Test
        @DisplayName("T3 A의 독립 cookie 6개는 5개까지 허용하고 6번째는 429+Retry-After, B는 허용, A의 기존 owner는 200")
        fun sixthFromSameIp_tooMany() {
            val owners = (1..5).map { visitor(url, "203.0.113.10").also { b -> assertEquals(200, post(b).statusCode()) } }
            val sixth = post(visitor(url, "203.0.113.10"))
            assertEquals(429, sixth.statusCode())
            val retry = sixth.headers().firstValue("Retry-After").orElseThrow().toInt()
            assertTrue(retry in 1..60, "Retry-After=$retry")
            assertEquals(200, post(visitor(url, "203.0.113.11")).statusCode())
            assertEquals(200, post(owners[0]).statusCode(), "살아 있는 owner 재사용은 소비하지 않는다")
            assertEquals(429, post(visitor(url, "203.0.113.10")).statusCode())
        }

        @Test
        @DisplayName("T3 같은 A의 동시 20개 요청에서 허용은 5개 이하다")
        fun concurrent_atMostFive() {
            val pool = Executors.newFixedThreadPool(20)
            try {
                val statuses = (1..20).map { pool.submit<Int> { post(visitor(url, "203.0.113.20")).statusCode() } }.map { it.get() }
                assertTrue(statuses.count { it == 200 } <= 5, statuses.toString())
                assertEquals(20, statuses.count { it == 200 || it == 429 })
            } finally {
                pool.shutdownNow()
            }
        }

        @Test
        @DisplayName("T3 59.999초에는 막히고 정확히 60초 뒤에는 첫 허용분이 풀린다")
        fun rollingWindow_boundary() {
            repeat(5) { assertEquals(200, post(visitor(url, "203.0.113.30")).statusCode()) }
            clock.advance(Duration.ofMillis(59_999))
            assertEquals(429, post(visitor(url, "203.0.113.30")).statusCode())
            clock.advance(Duration.ofMillis(1))
            assertEquals(200, post(visitor(url, "203.0.113.30")).statusCode())
        }

        @Test
        @DisplayName("T3 IPv4와 IPv4-mapped IPv6는 같은 key다")
        fun mappedIpv6_sameKey() {
            repeat(3) { assertEquals(200, post(visitor(url, "203.0.113.40")).statusCode()) }
            repeat(2) { assertEquals(200, post(visitor(url, "::ffff:203.0.113.40")).statusCode()) }
            assertEquals(429, post(visitor(url, "203.0.113.40")).statusCode())
        }

        @Test
        @DisplayName("SEC-01 IPv6는 /64로 묶는다: 같은 /64 안에서 주소를 바꿔도 6번째는 429, 다른 /64는 허용")
        fun ipv6_sameSlash64_sharesKey() {
            val owner = visitor(url, "2001:db8:1234:1::1").also { assertEquals(200, post(it).statusCode()) }
            (2..5).forEach { assertEquals(200, post(visitor(url, "2001:db8:1234:1::$it")).statusCode()) }
            assertEquals(429, post(visitor(url, "2001:db8:1234:1:ffff:ffff:ffff:ffff")).statusCode())
            assertEquals(429, post(visitor(url, "2001:DB8:1234:1::9")).statusCode(), "대소문자 표기가 달라도 같은 /64")
            assertEquals(200, post(visitor(url, "2001:db8:1234:2::1")).statusCode(), "다른 /64는 별개")
            assertEquals(200, post(owner).statusCode(), "기존 owner 재사용은 소비하지 않는다")
        }

        @Test
        @DisplayName("SEC-01 /64 집계가 IPv4·IPv4-mapped 동일 key를 깨지 않는다")
        fun ipv4_unchangedBy64Grouping() {
            repeat(5) { assertEquals(200, post(visitor(url, "198.51.100.7")).statusCode()) }
            assertEquals(429, post(visitor(url, "::ffff:198.51.100.7")).statusCode())
            assertEquals(200, post(visitor(url, "198.51.100.8")).statusCode(), "같은 /24여도 IPv4는 주소별이다")
        }

        @Test
        @DisplayName("T3 신뢰 peer의 누락·빈 값·목록·hostname·port·zone·중복 헤더는 400이고 방문자가 생기지 않는다")
        fun malformedHeader_badRequest() {
            val before = db.queryForObject("select count(*) from demo_visitor", Int::class.java)
            listOf(null, "", "1.1.1.1, 2.2.2.2", "example.com", "1.1.1.1:80", "fe80::1%eth0", "[::1]", "999.1.1.1").forEach { value ->
                assertEquals(400, post(visitor(url, value)).statusCode(), "X-Real-IP=$value")
            }
            // 헤더를 두 번 보낸다.
            val doubled = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("$url/api/demo/session")).POST(HttpRequest.BodyPublishers.noBody())
                    .header("X-Real-IP", "1.1.1.1").header("X-Real-IP", "2.2.2.2").build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertTrue(doubled.statusCode() in 400..403, "중복 헤더는 생성하지 않는다: ${doubled.statusCode()}")
            assertEquals(before, db.queryForObject("select count(*) from demo_visitor", Int::class.java))
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("기본 설정(신뢰 목록 비어 있음)")
    inner class Untrusted {
        private lateinit var app: ConfigurableApplicationContext
        private lateinit var url: String

        @BeforeAll
        fun start() {
            app = DemoApp.start("fault-injection", properties = listOf("--lens.housekeeping-interval=PT1H", "--lens.create-limit.per-window=5", "--lens.create-limit.max-keys=2"))
            url = DemoApp.urlOf(app)
        }

        @AfterAll
        fun stop() = app.close()

        @BeforeEach
        fun reset() = app.getBean(lens.web.CreateRateLimiter::class.java).clear()

        @Test
        @DisplayName("T3 직접 접속에서 위조한 X-Real-IP·X-Forwarded-For·Forwarded는 key를 바꾸지 못한다")
        fun directSpoof_ignored() {
            repeat(5) { i ->
                val spoof = visitor(url, "198.51.100.$i", "X-Forwarded-For" to "198.51.100.$i", "Forwarded" to "for=198.51.100.$i")
                assertEquals(200, post(spoof).statusCode())
            }
            assertEquals(429, post(visitor(url, "198.51.100.99", "X-Forwarded-For" to "198.51.100.99")).statusCode())
        }

        @Test
        @DisplayName("T3 key 맵이 가득 차면 새 key의 생성은 429이고 살아 있는 key는 쫓겨나지 않는다")
        fun mapSaturated_newKeyRejected() {
            val limiter = app.getBean(lens.web.CreateRateLimiter::class.java)
            val now = java.time.Instant.now()
            assertTrue(limiter.tryAcquire("a", now).allowed)
            assertTrue(limiter.tryAcquire("b", now).allowed)
            assertTrue(!limiter.tryAcquire("c", now).allowed)
            assertTrue(limiter.tryAcquire("a", now).allowed, "기존 key는 그대로 쓴다")
            assertTrue(limiter.tryAcquire("c", now.plusSeconds(61)).allowed, "만료 entry가 지워지면 새 key가 들어간다")
        }

        @Test
        @DisplayName("T3 전역 방문자 cap과 겹쳐도 429이고 시도는 소비된다")
        fun globalCap_stillTooMany() {
            val capped = DemoApp.start("fault-injection", properties = listOf("--lens.limits.max-visitors=1", "--lens.housekeeping-interval=PT1H"))
            try {
                JdbcTemplate(capped.getBean(DataSource::class.java)).update("delete from demo_visitor")
                val base = DemoApp.urlOf(capped)
                assertEquals(200, post(Browser(base)).statusCode())
                assertEquals(429, post(Browser(base)).statusCode())
            } finally {
                capped.close()
            }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("SEC-01 key 맵 포화")
    inner class Saturation {
        private lateinit var app: ConfigurableApplicationContext
        private lateinit var url: String
        private lateinit var db: JdbcTemplate

        @BeforeAll
        fun start() {
            app = DemoApp.start(
                "fault-injection",
                properties = listOf("--lens.trusted-proxy-cidrs=127.0.0.1/32", "--lens.create-limit.per-window=5", "--lens.create-limit.max-keys=4", "--lens.housekeeping-interval=PT1H"),
                sources = listOf(ClockOverride::class.java),
            )
            url = DemoApp.urlOf(app)
            db = JdbcTemplate(app.getBean(DataSource::class.java))
        }

        @AfterAll
        fun stop() = app.close()

        @BeforeEach
        fun reset() {
            db.update("delete from demo_visitor")
            app.getBean(lens.web.CreateRateLimiter::class.java).clear()
        }

        @Test
        @DisplayName("SEC-01 서로 다른 /64 4개가 맵을 채우면 새 /64는 429+Retry-After, 기존 key는 한도까지 허용, 창이 지나면 회복한다")
        fun saturated_newKeyRejected_existingKept_recoversAfterWindow() {
            val clock = app.getBean(MovableClock::class.java)
            (1..4).forEach { assertEquals(200, post(visitor(url, "2001:db8:aaaa:$it::1")).statusCode()) }
            val rejected = post(visitor(url, "2001:db8:aaaa:99::1"))
            assertEquals(429, rejected.statusCode())
            assertTrue(rejected.headers().firstValue("Retry-After").orElseThrow().toInt() in 1..60)
            assertEquals(200, post(visitor(url, "2001:db8:aaaa:1::7")).statusCode(), "살아 있는 key는 쫓겨나지 않는다")
            assertEquals(429, post(visitor(url, "203.0.113.50")).statusCode(), "IPv4 새 key도 같은 한도를 본다")
            clock.advance(Duration.ofSeconds(61))
            assertEquals(200, post(visitor(url, "2001:db8:aaaa:99::1")).statusCode(), "창이 지나면 새 key가 들어간다")
        }
    }

    @Test
    @DisplayName("T3 0.0.0.0/0, ::/0, RFC1918 전체 대역은 신뢰 목록으로 받지 않는다")
    fun broadCidr_refused() {
        listOf("0.0.0.0/0", "::/0", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "not-a-cidr").forEach {
            assertFailsWith<Exception>(it) { DemoApp.start("fault-injection", properties = listOf("--lens.trusted-proxy-cidrs=$it")) }
        }
    }
}
