package lens

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.context.ConfigurableApplicationContext
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val KEY = "deploy-test-key"
private const val ORIGIN = "https://lens.test:8060"
private fun freePort() = ServerSocket(0).use { it.localPort }

private data class Raw(val status: Int, val headers: List<Pair<String, String>>, val body: String) {
    fun all(name: String) = headers.filter { it.first.equals(name, true) }.map { it.second }
    fun one(name: String) = all(name).singleOrNull()
}

private fun send(port: Int, method: String, target: String, vararg headers: Pair<String, String>, body: String = ""): Raw =
    Socket("127.0.0.1", port).use { socket ->
        socket.soTimeout = 5_000
        val head = buildString {
            append("$method $target HTTP/1.1\r\nConnection: close\r\nContent-Length: ${body.length}\r\n")
            headers.forEach { (name, value) -> append("$name: $value\r\n") }
            append("\r\n").append(body)
        }
        socket.getOutputStream().write(head.toByteArray())
        val text = socket.getInputStream().readAllBytes().toString(Charsets.UTF_8)
        val (headPart, bodyPart) = text.split("\r\n\r\n", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val lines = headPart.lines()
        Raw(lines.first().split(" ")[1].toInt(), lines.drop(1).map { it.substringBefore(":") to it.substringAfter(":").trim() }, bodyPart)
    }

/** T5: 고정 public origin, Host 허용 목록, 보안 헤더, cookie 속성. Secure cookie는 HTTP 클라이언트에 전달되지 않으므로 원문 헤더로 본다. */
@DisplayName("T5 공개 설정·Host·헤더")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DeployPolicyTest {
    private lateinit var app: ConfigurableApplicationContext
    private var port = 0
    private var internal = 0

    @BeforeAll
    fun start() {
        internal = freePort()
        app = DemoApp.start("deploy", properties = deployProps(internal))
        port = app.environment.getProperty("local.server.port")!!.toInt()
    }

    @AfterAll
    fun stop() = app.close()

    private fun deployProps(internalPort: Int) = listOf(
        "--lens.public-origin=$ORIGIN", "--lens.internal-port=$internalPort", "--lens.internal-hosts=app:$internalPort",
        "--lens.runner-key=$KEY", "--server.servlet.session.cookie.secure=true", "--lens.housekeeping-interval=PT1H",
    )

    private val host = "Host" to "lens.test:8060"

    @Test
    @DisplayName("T5 배포 profile은 빈·HTTP·경로 포함 origin, Secure 끔, 내부 포트·key 없음으로 시작하지 않는다")
    fun badDeployConfig_startupFails() {
        val ok = deployProps(freePort())
        fun without(prefix: String) = ok.filterNot { it.startsWith(prefix) }
        listOf(
            without("--lens.public-origin"),
            without("--lens.public-origin") + "--lens.public-origin=http://lens.test:8060",
            without("--lens.public-origin") + "--lens.public-origin=$ORIGIN/app",
            without("--lens.public-origin") + "--lens.public-origin=https://user@lens.test",
            without("--lens.public-origin") + "--lens.public-origin=$ORIGIN?x=1",
            without("--server.servlet") + "--server.servlet.session.cookie.secure=false",
            without("--lens.internal-port"),
            without("--lens.runner-key"),
            ok + "--lens.enforce-hosts=false",
            ok + "--lens.security-headers=false",
        ).forEach { props -> assertFailsWith<Exception>(props.toString()) { DemoApp.start("deploy", properties = props) } }
    }

    @Test
    @DisplayName("SEC-05 deploy profile에서 enforce-hosts나 security-headers를 끄면 각각 시작하지 못한다")
    fun disablingProtections_startupFails() {
        listOf("--lens.enforce-hosts=false", "--lens.security-headers=false").forEach { flag ->
            val error = assertFailsWith<Exception>(flag) { DemoApp.start("deploy", properties = deployProps(freePort()) + flag) }
            assertTrue(generateSequence<Throwable>(error) { it.cause }.any { it.message.orEmpty().contains(flag.substringBefore('=').removePrefix("--")) }, "원인 메시지에 설정 이름이 있어야 한다: $flag")
        }
    }

    @Test
    @DisplayName("HSTS는 기본 꺼짐이고 LENS_HSTS=true면 max-age=31536000만 낸다(includeSubDomains·preload 없음). 앱 응답과 거부 응답 모두")
    fun hsts_defaultOff_configurableOn() {
        assertEquals(null, send(port, "GET", "/healthz", host).one("Strict-Transport-Security"))
        val on = DemoApp.start("deploy", properties = deployProps(freePort()) + "--lens.hsts=true")
        try {
            val onPort = on.environment.getProperty("local.server.port")!!.toInt()
            val onInternal = on.environment.getProperty("lens.internal-port")!!.toInt()
            assertEquals("max-age=31536000", send(onPort, "GET", "/healthz", host).one("Strict-Transport-Security"))
            assertEquals("max-age=31536000", send(onPort, "GET", "/nope-route", host).one("Strict-Transport-Security"))
            val rejected = send(onPort, "GET", "/api/internal/claim", host)
            assertEquals(404, rejected.status)
            assertEquals("max-age=31536000", rejected.one("Strict-Transport-Security"))
            assertEquals(null, send(onInternal, "POST", "/api/internal/claim", "Host" to "app:$onInternal", "X-Lens-Runner-Key" to KEY).one("Strict-Transport-Security"), "내부 HTTP에는 HSTS가 필요 없다")
        } finally {
            on.close()
        }
    }

    @Test
    @DisplayName("T5 정상 Host의 응답과 404·4xx에도 보안 헤더가 있다")
    fun securityHeaders_onEveryResponse() {
        val expectedCsp = lens.web.SecurityHeaders.CSP
        listOf("/api/demo/csrf" to 200, "/nope-route" to 404, "/healthz" to 200).forEach { (path, status) ->
            val response = send(port, "GET", path, host)
            assertEquals(status, response.status, path)
            assertEquals(expectedCsp, response.one("Content-Security-Policy"), path)
            assertEquals("no-referrer", response.one("Referrer-Policy"), path)
            assertEquals("nosniff", response.one("X-Content-Type-Options"), path)
            assertEquals("DENY", response.one("X-Frame-Options"), path)
            assertEquals("camera=(), microphone=(), geolocation=()", response.one("Permissions-Policy"), path)
        }
        val rejected = send(port, "GET", "/api/internal/claim", host)
        assertEquals(404, rejected.status)
        assertEquals(expectedCsp, rejected.one("Content-Security-Policy"))
        val tooLarge = send(internal, "POST", "/api/internal/bootstrap", "Host" to "app:$internal", "X-Lens-Runner-Key" to KEY,
            "Content-Type" to "application/json", body = """{"token":"${"x".repeat(3_100_000)}"}""")
        assertEquals(413, tooLarge.status)
        assertEquals(expectedCsp, tooLarge.one("Content-Security-Policy"))
        assertEquals(null, send(port, "GET", "/healthz", host).one("Strict-Transport-Security"), "HSTS는 E2 뒤")
    }

    @Test
    @DisplayName("T5 공개 Host는 public origin의 host만, 내부 Host는 설정한 주소만 허용한다. X-Forwarded-Host로 넓히지 못한다")
    fun hostAllowList() {
        assertEquals(400, send(port, "GET", "/api/demo/csrf", "Host" to "evil.test").status)
        assertEquals(400, send(port, "GET", "/api/demo/csrf", "Host" to "evil.test", "X-Forwarded-Host" to "lens.test:8060").status)
        assertEquals(200, send(port, "GET", "/api/demo/csrf", host, "X-Forwarded-Host" to "evil.test").status)
        assertEquals(400, send(internal, "POST", "/api/internal/claim", "Host" to "lens.test:8060", "X-Lens-Runner-Key" to KEY).status)
        assertEquals(204, send(internal, "POST", "/api/internal/claim", "Host" to "app:$internal", "X-Lens-Runner-Key" to KEY).status)
        // health probe는 Host가 달라도 고정 상태만 본다.
        assertEquals(200, send(port, "GET", "/healthz", "Host" to "healthcheck.railway.app").status)
    }

    @Test
    @DisplayName("T5 XSRF-TOKEN·JSESSIONID cookie 속성이 명시돼 있다. 위조 Origin 변경은 403이다")
    fun cookieAttributes_andCsrf() {
        val csrf = send(port, "GET", "/api/demo/csrf", host)
        val xsrf = csrf.all("Set-Cookie").single { it.startsWith("XSRF-TOKEN=") }
        assertTrue("Secure" in xsrf && "SameSite=Lax" in xsrf && "Path=/" in xsrf && "Domain" !in xsrf && "HttpOnly" !in xsrf, xsrf)
        val token = xsrf.substringAfter("=").substringBefore(";")
        val change = arrayOf(host, "Cookie" to "XSRF-TOKEN=$token", "X-XSRF-TOKEN" to token)
        assertEquals(403, send(port, "POST", "/api/demo/session", *change, "Origin" to "https://evil.test").status)
        val created = send(port, "POST", "/api/demo/session", *change, "Origin" to ORIGIN, "X-Real-IP" to "9.9.9.9")
        assertEquals(200, created.status, created.body)
        val session = created.all("Set-Cookie").single { it.startsWith("JSESSIONID=") }
        assertTrue(listOf("Path=/", "Secure", "HttpOnly", "SameSite=Lax").all { it in session } && "Domain" !in session, session)
    }
}
