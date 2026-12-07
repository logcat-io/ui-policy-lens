package lens

import org.springframework.boot.SpringApplication
import org.springframework.context.ConfigurableApplicationContext
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.CookieManager
import java.net.HttpCookie
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/** 실제 PostgreSQL 컨테이너와 실제 서버 포트. mock 없음. */
object DemoApp {
    private val postgres = PostgreSQLContainer("postgres:19-alpine").apply { start() }

    fun start(
        vararg profiles: String,
        properties: List<String> = emptyList(),
        sources: List<Class<*>> = emptyList(),
        publicPort: Int = 0,
    ): ConfigurableApplicationContext =
        SpringApplication(Application::class.java, *sources.toTypedArray()).apply { setAdditionalProfiles(*profiles) }.run(
            "--server.port=$publicPort",
            // 한도 자체를 보는 테스트만 낮춰서 다시 띄운다.
            *(properties + listOfNotNull(
                "--lens.limits.max-visitors=10000".takeIf { properties.none { "max-visitors" in it } },
                // 생성 제한 자체를 보는 테스트만 기본값 5를 쓴다.
                "--lens.create-limit.per-window=100000".takeIf { properties.none { "create-limit.per-window" in it } },
            ))
                .toTypedArray(),
            "--spring.datasource.url=${postgres.jdbcUrl}",
            "--spring.datasource.username=${postgres.username}",
            "--spring.datasource.password=${postgres.password}",
        )

    private val shared by lazy { start() }
    val baseUrl: String get() = urlOf(shared)

    fun urlOf(context: ConfigurableApplicationContext) =
        "http://127.0.0.1:${context.environment.getProperty("local.server.port")}"
}

/** cookie jar 하나가 브라우저 context 하나다. */
class Browser(val baseUrl: String = DemoApp.baseUrl, private val extraHeaders: List<Pair<String, String>> = emptyList()) {
    private val cookies = CookieManager()
    private val http = HttpClient.newBuilder().cookieHandler(cookies).build()
    private val json = JsonMapper.builder().build()

    val sessionId: String? get() = cookie("JSESSIONID")

    private fun cookie(name: String): String? =
        cookies.cookieStore.cookies.firstOrNull { it.name == name }?.let(HttpCookie::getValue)

    fun send(
        method: String,
        path: String,
        vararg headers: Pair<String, String>,
        body: String? = null,
    ): HttpResponse<String> {
        val publisher = body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody()
        val request = HttpRequest.newBuilder(URI.create(baseUrl + path)).method(method, publisher)
        (extraHeaders + headers).forEach { (name, value) -> request.header(name, value) }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    fun get(path: String, vararg headers: Pair<String, String>) = send("GET", path, *headers)

    fun post(path: String): HttpResponse<String> = change("POST", path)

    /** 상태를 바꾸는 요청. origin이 null이면 Origin header를 보내지 않는다. */
    fun change(method: String, path: String, body: String? = null, origin: String? = baseUrl): HttpResponse<String> {
        get("/api/demo/csrf")
        val headers = listOfNotNull(
            "X-XSRF-TOKEN" to checkNotNull(cookie("XSRF-TOKEN")),
            origin?.let { "Origin" to it },
            body?.let { "Content-Type" to "application/json" },
        )
        return send(method, path, *headers.toTypedArray(), body = body)
    }

    fun startDemo(fault: String = "none"): Map<Pair<String, String>, String> {
        val response = post("/api/demo/session?fault=$fault")
        check(response.statusCode() == 200) { "demo session: ${response.statusCode()} ${response.body()}" }
        return parse(response.body())["accounts"].values().associate {
            (it["plan"].asString() to it["status"].asString()) to it["accountId"].asString()
        }
    }

    fun signIn(accountId: String) = post("/api/demo/accounts/$accountId/sign-in")

    fun parse(body: String): JsonNode = json.readTree(body)
}

fun signedIn(plan: String, status: String, baseUrl: String = DemoApp.baseUrl, fault: String = "none") =
    Browser(baseUrl).also {
        val accounts = it.startDemo(fault)
        check(it.signIn(accounts.getValue(plan to status)).statusCode() == 200)
    }
