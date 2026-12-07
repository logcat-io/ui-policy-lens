package lens.application

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.UUID

/**
 * 시험 전용. `lens.timing-log`가 비어 있으면 아무것도 하지 않는다.
 * 같은 서버 clock의 시각과 run/attempt/cell 식별자만 JSON 한 줄로 남긴다. token·hash·세션·IP는 받지 않는다.
 */
@Component
class TimingLog(@Value("\${lens.timing-log:}") path: String) {
    private val file: Path? = path.takeIf { it.isNotBlank() }?.let(Path::of)

    @Synchronized
    fun record(event: String, runId: UUID?, attemptId: UUID?, cellId: String?, at: Instant) {
        val target = file ?: return
        val fields = listOfNotNull(
            "\"event\":\"$event\"", "\"at\":\"$at\"",
            runId?.let { "\"runId\":\"$it\"" }, attemptId?.let { "\"attemptId\":\"$it\"" }, cellId?.let { "\"cellId\":\"$it\"" },
        )
        Files.writeString(target, "{${fields.joinToString(",")}}\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND)
    }
}
