package lens.domain

/** 검사기가 잡아야 하는 고의 결함. 방문자나 run을 만들 때 정해지고 바뀌지 않는다. */
enum class Fault(val code: String) {
    NONE("none"),

    /** Basic × 만료: 권한은 잠김 그대로 두고 응답에만 유료 본문을 남긴다. */
    HIDDEN_LEAK("hidden-leak"),

    /** Basic × 만료: 본문을 보내고 화면도 열게 한다. */
    VISIBLE_LEAK("visible-leak"),

    /** Basic × 정상: 응답은 정상이고 화면만 유료 본문을 잠근다. */
    FALSE_LOCK("false-lock"),
}
