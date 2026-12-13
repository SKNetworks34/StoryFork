package ai.storyfork.core.credit

import ai.storyfork.core.credit.controller.CreditPurchaseController
import ai.storyfork.core.credit.service.CreditOrderKeyConflictException
import ai.storyfork.core.credit.service.CreditPurchaseService
import ai.storyfork.core.credit.service.UnknownCreditProductException
import ai.storyfork.core.credit.service.dto.CreditPurchaseRequest
import ai.storyfork.core.credit.service.dto.CreditPurchaseResponse
import java.time.Instant
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.MediaType
import org.springframework.security.oauth2.jwt.Jwt

/** 구매 API: 오류 응답·UNIQUE 위반 시 한 번 재시도. */
class CreditPurchaseControllerTest {
    private val purchases = mock(CreditPurchaseService::class.java)
    private val controller = CreditPurchaseController(purchases)
    private val me = UUID.randomUUID()
    private val jwt = Jwt.withTokenValue("t").header("alg", "none").subject(me.toString()).build()

    private fun anyMember(): UUID = ArgumentMatchers.any(UUID::class.java) ?: me
    private fun anyBody(): CreditPurchaseRequest =
        ArgumentMatchers.any(CreditPurchaseRequest::class.java) ?: CreditPurchaseRequest("credit-100", "x")
    private fun anyTime(): Instant = ArgumentMatchers.any(Instant::class.java) ?: Instant.EPOCH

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

    @Test
    fun `DataIntegrityViolationException retries purchase once`() {
        val body = CreditPurchaseRequest("credit-100", "race")
        val replay = CreditPurchaseResponse(
            UUID.randomUUID(), "credit-100", 1000, 100, "paid", "race", Instant.parse("2026-12-11T01:00:00Z"),
        )
        `when`(purchases.purchase(anyMember(), anyBody(), anyTime()))
            .thenThrow(DataIntegrityViolationException("duplicate order_key"))
            .thenReturn(replay)

        assertEquals(replay, controller.purchase(jwt, body))
        verify(purchases, times(2)).purchase(anyMember(), anyBody(), anyTime())
    }

    @Test
    fun `CreditOrderKeyConflictException is 409 CREDIT_ORDER_KEY_CONFLICT`() {
        val conflict = controller.orderKeyConflict(CreditOrderKeyConflictException("이미 다른 결제에 쓰인 주문 키예요."))
        assertEquals(409, conflict.statusCode.value())
        assertEquals(MediaType.APPLICATION_PROBLEM_JSON, conflict.headers.contentType)
        assertEquals("CREDIT_ORDER_KEY_CONFLICT", conflict.body?.properties?.get("code"))
        assertEquals("이미 다른 결제에 쓰인 주문 키예요.", conflict.body?.detail)
    }
}
