package lens.web

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant

data class Decision(val allowed: Boolean, val retryAfterSeconds: Long = 0)

/**
 * IP당 rolling 창의 신규 방문자 생성 시도 제한. 확인과 소비가 한 락 안에서 일어난다.
 * 단일 replica 메모리 구조라 재시작하면 비워진다. 가득 차도 살아 있는 key를 쫓아내지 않는다.
 */
@Component
class CreateRateLimiter(
    @Value("\${lens.create-limit.per-window:5}") private val perWindow: Int,
    @Value("\${lens.create-limit.window:PT60S}") private val window: Duration,
    @Value("\${lens.create-limit.max-keys:10000}") private val maxKeys: Int,
) {
    private val recent = HashMap<String, ArrayDeque<Instant>>()

    @Synchronized
    fun tryAcquire(key: String, now: Instant): Decision {
        val cutoff = now.minus(window)
        recent[key]?.let { list ->
            while (list.isNotEmpty() && !list.first().isAfter(cutoff)) list.removeFirst()
            if (list.isEmpty()) recent.remove(key)
        }
        if (key !in recent && recent.size >= maxKeys) {
            recent.entries.removeIf { (_, list) -> list.all { !it.isAfter(cutoff) } }
            if (recent.size >= maxKeys) return Decision(false, retryAfter(recent.values.minOf { it.first() }, now))
        }
        val list = recent.getOrPut(key) { ArrayDeque() }
        if (list.size >= perWindow) return Decision(false, retryAfter(list.first(), now))
        list.addLast(now)
        return Decision(true)
    }

    @Synchronized
    fun clear() = recent.clear()

    private fun retryAfter(oldest: Instant, now: Instant): Long {
        val millis = Duration.between(now, oldest.plus(window)).toMillis()
        return maxOf(1L, Math.ceilDiv(millis, 1000L))
    }
}
