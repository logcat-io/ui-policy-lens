package lens

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@DisplayName("OracleIndependence: 서버는 기대값 파일을 읽지 않는다")
class OracleIndependencePolicyTest {

    // Gradle test의 작업 위치는 backend/ 다.
    private val serverInputs: List<File> =
        listOf(File("src/main"), File("src/codegen")).flatMap { it.walk().filter(File::isFile) } +
            File("build.gradle.kts") + File("../settings.gradle.kts")

    @Nested
    @DisplayName("정책: D20 서버 코드·리소스·빌드 설정은 contracts/를 참조하지 않는다")
    inner class NoReferencePolicy {

        @Test
        @DisplayName("D20 서버 입력 파일에 oracle 이름이나 contracts 경로가 0건이다")
        fun scan_serverInputs_noOracleReference() {
            assertTrue(serverInputs.size > 5, "검사 대상이 비었다: $serverInputs")
            val forbidden = Regex("policy-oracle|contracts/|\"contracts\"")

            val offenders = serverInputs.filter { forbidden.containsMatchIn(it.readText()) }

            assertEquals(emptyList(), offenders)
        }
    }
}
