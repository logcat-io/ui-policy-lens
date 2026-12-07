package lens

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T6 계측: 테스트 전용 설정을 켠 때만 같은 서버 clock으로 단계 시각을 JSONL로 남기고, token·cookie·IP는 남기지 않는다. */
@DisplayName("T6 시간 계측 로그")
class TimingLogPolicyTest {

    @Test
    @DisplayName("T6 create·claim·bootstrap·finish가 runId/attemptId/cellId와 시각만 남기고 비밀은 없다")
    fun events_haveTimesAndNoSecrets() {
        val file = Files.createTempFile("timing", ".jsonl")
        val app = DemoApp.start("fault-injection", properties = listOf("--lens.runner-key=k", "--lens.timing-log=$file"))
        try {
            val url = DemoApp.urlOf(app)
            org.springframework.jdbc.core.JdbcTemplate(app.getBean(javax.sql.DataSource::class.java)).update("delete from demo_visitor")
            val visitor = Browser(url).also { it.startDemo() }
            val created = visitor.change("POST", "/api/runs", """{"fault":"none","fixtureRevision":1,"idempotencyKey":"${UUID.randomUUID()}"}""")
            assertEquals(202, created.statusCode())
            fun internal(path: String, body: String? = null): HttpResponse<String> = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("$url/api/internal$path")).header("X-Lens-Runner-Key", "k")
                    .header("Content-Type", "application/json").POST(body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            val claim = visitor.parse(internal("/claim").body())
            val cell = claim["cells"].values().first()
            val token = cell["token"].asString()
            assertEquals(200, internal("/bootstrap", """{"token":"$token"}""").statusCode())
            assertEquals(404, internal("/bootstrap", """{"token":"$token"}""").statusCode())
            val attempt = claim["attemptId"].asString()
            assertEquals(200, internal("/runs/${claim["runId"].asString()}/finish", """{"attemptId":"$attempt","oracleRevision":"x"}""").statusCode())

            val lines = Files.readAllLines(file).map { visitor.parse(it) }
            assertEquals(listOf("created", "claim", "bootstrap", "bootstrap_miss", "finish"), lines.map { it["event"].asString() })
            lines.forEach { assertTrue(java.time.Instant.parse(it["at"].asString()) != null) }
            assertEquals(cell["cellId"].asString(), lines[2]["cellId"].asString())
            val text = Files.readString(file)
            assertTrue(!text.contains(token) && !text.contains("JSESSIONID") && !text.contains("127.0.0.1"))
        } finally {
            app.close()
        }
    }
}
