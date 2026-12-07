package lens

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

@DisplayName("MatrixAuthorization: 13조합의 HTTP 전달")
class MatrixAuthorizationPolicyTest {

    /** 조립서 D18·D10을 손으로 옮긴 표. 열: 유료 아티클, 영상, 자료, 광고, 안내. */
    private data class Row(val paid: Boolean, val video: Boolean, val download: Boolean, val advert: Boolean, val notice: String)

    private fun locked(notice: String) = Row(false, false, false, true, notice)

    private val table: Map<Pair<String, String>, Row> = mapOf(
        ("Free" to "active") to Row(false, false, false, true, "none"),
        ("Basic" to "active") to Row(true, false, false, false, "none"),
        ("Basic" to "past_due") to locked("payment-method"),
        ("Basic" to "cancel_scheduled") to Row(true, false, false, false, "ends-at"),
        ("Basic" to "expired") to locked("resubscribe"),
        ("Pro" to "active") to Row(true, true, false, false, "none"),
        ("Pro" to "past_due") to locked("payment-method"),
        ("Pro" to "cancel_scheduled") to Row(true, true, false, false, "ends-at"),
        ("Pro" to "expired") to locked("resubscribe"),
        ("Ultimate" to "active") to Row(true, true, true, false, "none"),
        ("Ultimate" to "past_due") to locked("payment-method"),
        ("Ultimate" to "cancel_scheduled") to Row(true, true, true, false, "ends-at"),
        ("Ultimate" to "expired") to locked("resubscribe"),
    )

    @Nested
    @DisplayName("정책: P1.3 도달 가능한 13조합의 전달이 권한 표를 따른다")
    inner class ThirteenCellsPolicy {

        @Test
        @DisplayName("P1.3 13조합의 서비스 응답에는 허용된 콘텐츠만 있고 안내 종류가 표와 같다")
        fun service_thirteenCells_matchTable() {
            val browser = Browser()
            val accounts = browser.startDemo()
            assertEquals(table.keys, accounts.keys)

            table.forEach { (cell, row) ->
                browser.signIn(accounts.getValue(cell))
                val body = browser.get("/api/service").body()
                val actual = Row(
                    paid = "트랜잭션 밖으로 빼고" in body,
                    video = "락 대기 추적하기" in body || "/api/files/lecture-video" in body,
                    download = "격리 수준 점검표" in body || "/api/files/material" in body,
                    advert = "기계식 키보드" in body,
                    notice = browser.parse(body)["notice"]["kind"].asString(),
                )
                assertEquals(row, actual, "$cell")
                assertEquals(true, "인덱스를 타지 않는 쿼리" in body, "$cell free")
            }
        }

        @Test
        @DisplayName("P1.3 13조합의 영상·자료 직접 접근은 GET·HEAD·Range 모두 표대로 허용 또는 403이다")
        fun files_thirteenCells_matchTable() {
            val browser = Browser()
            val accounts = browser.startDemo()

            table.forEach { (cell, row) ->
                browser.signIn(accounts.getValue(cell))
                listOf("/api/files/lecture-video" to row.video, "/api/files/material" to row.download)
                    .forEach { (path, allowed) ->
                        val statuses = listOf(
                            browser.get(path),
                            browser.send("HEAD", path),
                            browser.get(path, "Range" to "bytes=0-9"),
                        ).map { it.statusCode() }
                        assertEquals(if (allowed) listOf(200, 200, 206) else listOf(403, 403, 403), statuses, "$cell $path")
                    }
            }
        }
    }
}
