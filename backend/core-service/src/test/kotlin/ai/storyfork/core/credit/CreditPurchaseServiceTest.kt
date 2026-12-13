package ai.storyfork.core.credit

import ai.storyfork.core.credit.domain.CreditKind
import ai.storyfork.core.credit.entity.CreditOrderEntity
import ai.storyfork.core.credit.repository.CreditOrderRepository
import ai.storyfork.core.credit.service.CreditOrderKeyConflictException
import ai.storyfork.core.credit.service.CreditPurchaseService
import ai.storyfork.core.credit.service.CreditService
import ai.storyfork.core.credit.service.UnknownCreditProductException
import ai.storyfork.core.credit.service.dto.CreditPurchaseRequest
import java.math.BigDecimal
import java.time.Instant
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/** 모의 결제 구매: 잔액 반영·orderKey 멱등·없는 상품 거절·교차 상품 409. */
class CreditPurchaseServiceTest {
    private val me = UUID.randomUUID()
    private val now = Instant.parse("2026-12-11T01:00:00Z")
    private val orders = mock(CreditOrderRepository::class.java)
    private val credits = mock(CreditService::class.java)
    private val service = CreditPurchaseService(orders, credits)

    private fun <T : Any> eq(value: T): T = ArgumentMatchers.eq(value) ?: value
    private fun anyTime(): Instant = ArgumentMatchers.any(Instant::class.java) ?: Instant.EPOCH
    private fun anyAmount(): BigDecimal = ArgumentMatchers.any(BigDecimal::class.java) ?: BigDecimal.ZERO

    @Test
    fun `purchase grants PURCHASE credits and stores a paid order`() {
        `when`(orders.findByMemberIdAndOrderKey(me, "ord-1")).thenReturn(Optional.empty())
        `when`(orders.save(ArgumentMatchers.any(CreditOrderEntity::class.java))).thenAnswer { it.arguments[0] }

        val result = service.purchase(me, CreditPurchaseRequest("credit-100", "ord-1"), now)

        assertEquals("credit-100", result.productCode)
        assertEquals(1000, result.priceKrw)
        assertEquals(100, result.credits)
        assertEquals("paid", result.status)
        assertEquals("ord-1", result.orderKey)
        verify(credits).grant(eq(me), eq(CreditKind.PURCHASE), eq(BigDecimal("100")), eq(now))
        verify(orders).save(ArgumentMatchers.any(CreditOrderEntity::class.java))
    }

    @Test
    fun `the same orderKey is not granted twice`() {
        val existing = CreditOrderEntity(UUID.randomUUID(), me, "credit-550", 5000, 550, "paid", "ord-dup", now)
        `when`(orders.findByMemberIdAndOrderKey(me, "ord-dup")).thenReturn(Optional.of(existing))

        val first = service.purchase(me, CreditPurchaseRequest("credit-550", "ord-dup"), now)
        val second = service.purchase(me, CreditPurchaseRequest("credit-550", "ord-dup"), now)

        assertEquals(first, second)
        assertEquals(550, first.credits)
        verify(credits, never()).grant(eq(me), eq(CreditKind.PURCHASE), anyAmount(), anyTime())
        verify(orders, never()).save(ArgumentMatchers.any(CreditOrderEntity::class.java))
    }

    @Test
    fun `unknown product is rejected before any grant`() {
        assertThrows(UnknownCreditProductException::class.java) {
            service.purchase(me, CreditPurchaseRequest("credit-999", "ord-x"), now)
        }
        verify(orders, never()).findByMemberIdAndOrderKey(eq(me), ArgumentMatchers.anyString())
        verify(credits, never()).grant(eq(me), eq(CreditKind.PURCHASE), anyAmount(), anyTime())
    }

    @Test
    fun `products lists the three mock packs`() {
        val products = service.products()
        assertEquals(listOf("credit-100", "credit-550", "credit-1200"), products.map { it.code })
        assertEquals(listOf(1000, 5000, 10000), products.map { it.priceKrw })
        assertEquals(listOf(100, 550, 1200), products.map { it.credits })
    }

    @Test
    fun `list returns my purchases newest first`() {
        val older = CreditOrderEntity(UUID.randomUUID(), me, "credit-100", 1000, 100, "paid", "a", now.minusSeconds(10))
        val newer = CreditOrderEntity(UUID.randomUUID(), me, "credit-1200", 10000, 1200, "paid", "b", now)
        `when`(orders.findByMemberIdOrderByCreatedAtDesc(me)).thenReturn(listOf(newer, older))

        assertEquals(listOf("b", "a"), service.list(me).map { it.orderKey })
        verify(orders, times(1)).findByMemberIdOrderByCreatedAtDesc(me)
    }

    @Test
    fun `same orderKey with a subscription product is rejected`() {
        val existing = CreditOrderEntity(
            UUID.randomUUID(), me, "plan-pro", 9_900, 1_100, "paid", "ord-plan", now.minusSeconds(60),
        )
        `when`(orders.findByMemberIdAndOrderKey(me, "ord-plan")).thenReturn(Optional.of(existing))

        assertThrows(CreditOrderKeyConflictException::class.java) {
            service.purchase(me, CreditPurchaseRequest("credit-100", "ord-plan"), now)
        }
        verify(credits, never()).grant(eq(me), eq(CreditKind.PURCHASE), anyAmount(), anyTime())
        verify(orders, never()).save(ArgumentMatchers.any(CreditOrderEntity::class.java))
    }

    @Test
    fun `same orderKey with a different credit product is rejected`() {
        val existing = CreditOrderEntity(UUID.randomUUID(), me, "credit-550", 5000, 550, "paid", "ord-mix", now)
        `when`(orders.findByMemberIdAndOrderKey(me, "ord-mix")).thenReturn(Optional.of(existing))

        assertThrows(CreditOrderKeyConflictException::class.java) {
            service.purchase(me, CreditPurchaseRequest("credit-100", "ord-mix"), now)
        }
        verify(credits, never()).grant(eq(me), eq(CreditKind.PURCHASE), anyAmount(), anyTime())
    }
}
