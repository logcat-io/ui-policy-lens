package lens.web

import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping

/** 예시 서비스 화면 주소. 보호 콘텐츠가 없는 정적 HTML로 넘긴다. */
@Controller
class PageController {
    @GetMapping("/service", "/cell")
    fun page() = "forward:/index.html"
}
