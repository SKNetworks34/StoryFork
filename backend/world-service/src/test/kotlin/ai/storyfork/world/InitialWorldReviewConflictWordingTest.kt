package ai.storyfork.world

import ai.storyfork.world.controller.InitialWorldAnalysisController
import ai.storyfork.world.controller.WorldStudioExceptionHandler
import ai.storyfork.world.service.InitialWorldReviewConflict
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock

/** 분석 Controller는 '검토', 공통 핸들러는 '처리' 문구를 쓴다(옛 MCP 단언과 동일). */
class InitialWorldReviewConflictWordingTest {
    private val analysis = InitialWorldAnalysisController(mock())
    private val shared = WorldStudioExceptionHandler()

    @Test fun `review conflicts read as the controller words them`() {
        val stale = analysis.reviewConflict(InitialWorldReviewConflict("ANALYSIS_STALE"))
        assertEquals(409, stale.statusCode.value())
        assertEquals("ANALYSIS_STALE", stale.body!!.code)
        assertEquals("원본이 변경되었습니다. 재분석 후 검토하세요.", stale.body!!.detail)

        assertEquals(
            "완료된 분석 후보만 검토할 수 있습니다.",
            analysis.reviewConflict(InitialWorldReviewConflict("ANALYSIS_NOT_COMPLETED")).body!!.detail,
        )
        assertEquals(
            "완료된 분석 후보만 처리할 수 있습니다.",
            shared.reviewConflict(InitialWorldReviewConflict("ANALYSIS_NOT_COMPLETED")).body!!.detail,
        )
        assertEquals(
            "원본이 변경되었습니다. 재분석 후 검토하세요.",
            shared.reviewConflict(InitialWorldReviewConflict("ANALYSIS_STALE")).body!!.detail,
        )
    }
}
