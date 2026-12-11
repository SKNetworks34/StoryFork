package ai.storyfork.core.credit

import ai.storyfork.core.credit.controller.CreditPurchaseController
import ai.storyfork.core.credit.service.CreditPurchaseService
import ai.storyfork.core.credit.service.UnknownCreditProductException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.http.MediaType

/** 구매 API 오류 응답: 빈·긴 orderKey도 400, UNKNOWN_CREDIT_PRODUCT는 없는 상품만. */
class CreditPurchaseControllerTest {
    private val controller = CreditPurchaseController(mock(CreditPurchaseService::class.java))

    @Test
    fun `IllegalArgumentException is 400 and UNKNOWN_CREDIT_PRODUCT is only for unknown products`() {
        val badKey = controller.badRequest(IllegalArgumentException("orderKey가 올바르지 않습니다."))
        assertEquals(400, badKey.statusCode.value())
        assertEquals(MediaType.APPLICATION_PROBLEM_JSON, badKey.headers.contentType)
        assertEquals("orderKey가 올바르지 않습니다.", badKey.body?.detail)
        assertNull(badKey.body?.properties?.get("code"))

        val unknown = controller.badRequest(UnknownCreditProductException("알 수 없는 충전 상품입니다."))
        assertEquals(400, unknown.statusCode.value())
        assertEquals("UNKNOWN_CREDIT_PRODUCT", unknown.body?.properties?.get("code"))
        assertEquals("알 수 없는 충전 상품입니다.", unknown.body?.detail)
    }
}
