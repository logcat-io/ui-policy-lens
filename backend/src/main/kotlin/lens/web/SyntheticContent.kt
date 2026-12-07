package lens.web

/**
 * 공개 데모 전용 합성 콘텐츠. 서버에만 둔다. 프론트 소스·번들에 복사하지 않는다.
 * 검사기는 이 문장들로 누출을 찾는다.
 */
object SyntheticContent {
    val FREE = Article("무료 글", "인덱스를 타지 않는 쿼리 읽는 법")
    val PAID = Article("유료 본문", "결제 API 호출은 트랜잭션 밖으로 빼고, 결과를 상태 컬럼에 남겨 다시 맞춘다.")
    const val ADVERT = "광고 · 기계식 키보드"
    const val VIDEO_TITLE = "락 대기 추적하기"
    const val VIDEO_PATH = "/api/files/lecture-video"
    const val MATERIAL_NAME = "격리 수준 점검표.pdf"
    const val MATERIAL_PATH = "/api/files/material"

    // 재생 가능한 영상·PDF가 아니라 접근 제어를 확인하는 합성 바이트다.
    val VIDEO_BYTES = "LENS-VIDEO-2f6b synthetic lecture video bytes".toByteArray()
    val MATERIAL_BYTES = "LENS-MATERIAL-d35c synthetic course material".toByteArray()

    data class Article(val title: String, val body: String)
}
