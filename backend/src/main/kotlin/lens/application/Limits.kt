package lens.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** D30 생성 한도와 수명. 동시 실행 2·대기 4는 architecture.md Q6의 목표값이다. */
@ConfigurationProperties("lens.limits")
data class Limits(
    val maxVisitors: Int = 200,
    val maxRunning: Int = 2,
    val maxActiveRuns: Int = 6,
    val maxRunsPerVisitor: Int = 20,
    val runTimeout: Duration = Duration.ofSeconds(90),
    val evidenceTtl: Duration = Duration.ofMinutes(15),
    val bootstrapTtl: Duration = Duration.ofSeconds(60),
)

/** 세고 나서 넣는 검사를 직렬화한다. 트랜잭션이 끝나면 풀린다. */
interface Locks {
    enum class Name { VISITORS, RUNS }

    fun holdUntilCommit(name: Name)
}
