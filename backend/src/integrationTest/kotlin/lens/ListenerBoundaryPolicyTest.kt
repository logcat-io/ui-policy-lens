package lens

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.JsonNode
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val KEY = "boundary-test-key"

private fun freePort() = ServerSocket(0).use { it.localPort }

/** T1(SEC-02): 같은 앱의 공개·내부 listener는 수신 포트로만 구분한다. 실제 TCP 포트 두 개와 실제 PostgreSQL을 쓴다. */
@DisplayName("T1 공개·내부 listener 경계")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListenerBoundaryPolicyTest {

    private lateinit var app: ConfigurableApplicationContext
    private lateinit var db: JdbcTemplate
    private var internalPort = 0
    private lateinit var publicUrl: String
    private lateinit var internalUrl: String

    @BeforeAll
    fun start() {
        internalPort = freePort()
        app = DemoApp.start(
            "fault-injection",
            properties = listOf("--lens.runner-key=$KEY", "--lens.internal-port=$internalPort", "--lens.housekeeping-interval=PT1H"),
        )
        db = JdbcTemplate(app.getBean(DataSource::class.java))
        publicUrl = DemoApp.urlOf(app)
        internalUrl = "http://127.0.0.1:$internalPort"
    }

    @AfterAll
    fun stop() = app.close()

    @BeforeEach
    fun emptyQueue() {
        db.update("delete from demo_visitor")
    }

    private fun queuedRun(): String {
        val visitor = Browser(publicUrl).also { it.startDemo() }
        val response = visitor.change("POST", "/api/runs", """{"fault":"none","fixtureRevision":1,"idempotencyKey":"${java.util.UUID.randomUUID()}"}""")
        assertEquals(202, response.statusCode(), response.body())
        return visitor.parse(response.body())["runId"].asString()
    }

    private fun statusOf(runId: String) =
        db.queryForObject("select status from demo_run where run_id = ?::uuid", String::class.java, runId)

    private fun post(base: String, path: String, body: String? = null, key: String? = KEY, vararg extra: Pair<String, String>): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create(base + path))
            .POST(body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
            .header("Content-Type", "application/json")
        key?.let { request.header("X-Lens-Runner-Key", it) }
        extra.forEach { (name, value) -> if (name.lowercase() !in setOf("host")) request.header(name, value) }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    /** 클라이언트가 경로를 고치지 못하게 그대로 보낸다. */
    private fun raw(port: Int, requestTarget: String, key: String? = KEY, method: String = "POST"): Pair<Int, String> =
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            val head = buildString {
                append("$method $requestTarget HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\nContent-Length: 0\r\n")
                key?.let { append("X-Lens-Runner-Key: $it\r\n") }
                append("\r\n")
            }
            socket.getOutputStream().write(head.toByteArray())
            val text = socket.getInputStream().readAllBytes().toString(Charsets.ISO_8859_1)
            text.lineSequence().first().split(" ")[1].toInt() to text
        }

    private fun claimOnInternal(): JsonNode? {
        val response = post(internalUrl, "/api/internal/claim")
        return if (response.statusCode() == 204) null else Browser(internalUrl).parse(response.body())
    }

    private val internalPaths = listOf(
        "/api/internal/claim",
        "/api/internal/bootstrap",
        "/api/internal/runs/${java.util.UUID.randomUUID()}/cells/basic-active",
        "/api/internal/runs/${java.util.UUID.randomUUID()}/finish",
    )

    @Test
    @DisplayName("T1 공개 포트는 key가 없거나 틀리거나 유효해도 내부 경로가 404이고 run·세션에 변화가 없다")
    fun publicPort_internalPaths_notFound() {
        val runId = queuedRun()
        internalPaths.forEach { path ->
            listOf(null, "wrong", KEY).forEach { key ->
                val response = post(publicUrl, path, """{"token":"x","attemptId":"${java.util.UUID.randomUUID()}"}""", key)
                assertEquals(404, response.statusCode(), "$path key=$key")
                assertTrue(response.headers().allValues("set-cookie").none { it.startsWith("JSESSIONID") }, "$path 세션 생성")
            }
        }
        assertEquals("QUEUED", statusOf(runId))
    }

    @Test
    @DisplayName("T1 공개 포트에서 모호하게 인코딩한 내부 경로는 유효 key로도 4xx이고 run은 대기 그대로다")
    fun publicPort_ambiguousPaths_rejected() {
        val runId = queuedRun()
        listOf(
            "/api/internal/claim;x=1",
            "/api/internal%2fclaim",
            "/api/internal%2Fclaim",
            "/api/internal\\claim",
            "/api/%2e%2e/api/internal/claim",
            "/api/internal/../internal/claim",
            "/api/./internal/claim",
            "/api//internal/claim",
            "/api/internal/claim%00",
            "/API/INTERNAL/claim",
            "/api/%69nternal/claim",
        ).forEach { target ->
            val (status, text) = raw(publicUrl.substringAfterLast(":").toInt(), target)
            assertTrue(status in 400..499, "$target -> $status")
            assertTrue(!text.contains("200 OK") && !text.contains("<html", ignoreCase = true) || status in 400..499, target)
        }
        assertEquals("QUEUED", statusOf(runId))
        assertEquals(runId, claimOnInternal()!!["runId"].asString(), "공개 경로 시험 뒤에도 private claim이 된다")
    }

    @Test
    @DisplayName("T1 Host·Origin·forwarded 헤더를 내부 값으로 위조해도 공개 포트는 404, 내부 포트는 헤더와 무관하게 동작한다")
    fun forgedHeaders_doNotChangeBoundary() {
        val runId = queuedRun()
        val forged = arrayOf(
            "X-Forwarded-Port" to "$internalPort",
            "X-Forwarded-Host" to "127.0.0.1:$internalPort",
            "X-Real-IP" to "127.0.0.1",
            "Origin" to internalUrl,
            "Forwarded" to "host=127.0.0.1:$internalPort",
        )
        assertEquals(404, post(publicUrl, "/api/internal/claim", null, KEY, *forged).statusCode())
        assertEquals("QUEUED", statusOf(runId))
        // 내부 포트에 공개 값을 붙여도 내부로 취급한다.
        val claimed = post(internalUrl, "/api/internal/claim", null, KEY, "X-Forwarded-Port" to "8060", "X-Forwarded-Host" to "lens.example")
        assertEquals(200, claimed.statusCode())
        assertEquals("RUNNING", statusOf(runId))
    }

    @Test
    @DisplayName("T1 내부 포트: 유효 key는 성공, 잘못된 key는 404, 초과 chunked 본문은 413")
    fun internalPort_keyAndBody() {
        queuedRun()
        assertEquals(404, post(internalUrl, "/api/internal/claim", null, "wrong").statusCode())
        assertEquals(404, post(internalUrl, "/api/internal/claim", null, null).statusCode())
        assertEquals(200, post(internalUrl, "/api/internal/claim").statusCode())
        val huge = """{"token":"${"x".repeat(3_500_000)}"}"""
        val chunked = HttpRequest.newBuilder(URI.create("$internalUrl/api/internal/bootstrap"))
            .header("X-Lens-Runner-Key", KEY).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofInputStream { huge.byteInputStream() }).build()
        assertEquals(413, HttpClient.newHttpClient().send(chunked, HttpResponse.BodyHandlers.ofString()).statusCode())
    }

    @Test
    @DisplayName("T1 내부 포트는 /api/internal만 받는다. 서비스·정적·방문자·run API는 404다")
    fun internalPort_otherPaths_notFound() {
        listOf("/service", "/index.html", "/", "/api/service", "/api/demo/csrf", "/api/runs/x", "/healthz", "/cell").forEach {
            val (status, _) = raw(internalPort, it, method = "GET")
            assertEquals(404, status, it)
        }
    }

    @Test
    @DisplayName("T1 공개 /healthz는 고정 상태만 낸다")
    fun healthz_fixedBody() {
        val response = HttpClient.newHttpClient()
            .send(HttpRequest.newBuilder(URI.create("$publicUrl/healthz")).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        assertEquals("""{"status":"ok"}""", response.body())
    }

    @Test
    @DisplayName("T1 내부 포트가 잘못된 값이면 실제 시작이 실패하고, 올바른 값이면 시작한다")
    fun invalidInternalPort_startupFails() {
        listOf("0", "70000", "abc", "-1").forEach { value ->
            assertFailsWith<Exception>(value) {
                DemoApp.start("fault-injection", properties = listOf("--lens.internal-port=$value", "--lens.runner-key=$KEY"))
            }
        }
        DemoApp.start("fault-injection", properties = listOf("--lens.internal-port=${freePort()}", "--lens.runner-key=$KEY")).close()
    }

    @Test
    @DisplayName("T1 내부 포트가 공개 포트와 같으면 시작에 실패한다")
    fun samePort_startupFails() {
        val same = freePort()
        assertFailsWith<Exception> {
            lens.DemoApp.start("fault-injection", properties = listOf("--lens.internal-port=$same", "--lens.runner-key=$KEY"), publicPort = same)
        }
    }
}
