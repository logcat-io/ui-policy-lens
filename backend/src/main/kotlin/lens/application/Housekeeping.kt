package lens.application

import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 멈춘 run을 닫고 만료된 방문자·run·증거를 지운다(D30). */
@Component
class Housekeeping(private val store: RunStore, private val limits: Limits, private val clock: Clock) {

    @Scheduled(fixedDelayString = "\${lens.housekeeping-interval:PT10S}")
    @Transactional
    fun sweep() {
        val now = clock.instant()
        store.stale(now.minus(limits.runTimeout)).forEach { (runId, attemptId) ->
            store.close(runId, attemptId, RunStatus.FAILED, null, "검사 시간이 초과됐어", now)
        }
        store.deleteExpired(now)
    }
}
