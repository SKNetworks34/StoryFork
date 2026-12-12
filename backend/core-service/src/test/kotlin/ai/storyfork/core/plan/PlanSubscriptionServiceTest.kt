package ai.storyfork.core.plan

import ai.storyfork.core.auth.entity.AuthMember
import ai.storyfork.core.auth.repository.MemberRepository
import ai.storyfork.core.credit.domain.CreditKind
import ai.storyfork.core.credit.entity.CreditOrderEntity
import ai.storyfork.core.credit.repository.CreditOrderRepository
import ai.storyfork.core.credit.service.CreditService
import ai.storyfork.core.plan.domain.PlanCatalog
import ai.storyfork.core.plan.entity.MemberPlanEntity
import ai.storyfork.core.plan.repository.MemberPlanRepository
import ai.storyfork.core.plan.service.PlanChangeNotAllowedException
import ai.storyfork.core.plan.service.PlanOrderKeyConflictException
import ai.storyfork.core.plan.service.PlanSubscriptionService
import ai.storyfork.core.plan.service.UnknownPlanException
import ai.storyfork.core.plan.service.dto.PlanSubscribeRequest
import java.math.BigDecimal
import java.time.Instant
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/** 요금제: 만료→free, 상위만 변경, orderKey 멱등, 구독 크레딧 지급. */
class PlanSubscriptionServiceTest {
    private val me = UUID.randomUUID()
    private val now = Instant.parse("2026-12-11T01:00:00Z")
    private val plans = mock(MemberPlanRepository::class.java)
    private val orders = mock(CreditOrderRepository::class.java)
    private val credits = mock(CreditService::class.java)
    private val members = mock(MemberRepository::class.java)
    private val service = PlanSubscriptionService(plans, orders, credits, members)

    private fun <T : Any> eq(value: T): T = ArgumentMatchers.eq(value) ?: value
    private fun anyTime(): Instant = ArgumentMatchers.any(Instant::class.java) ?: Instant.EPOCH
    private fun anyAmount(): BigDecimal = ArgumentMatchers.any(BigDecimal::class.java) ?: BigDecimal.ZERO

    @Test
    fun `no row means free with null dates`() {
        `when`(plans.findById(me)).thenReturn(Optional.empty())
        val current = service.currentPlan(me, now)
        assertEquals("free", current.plan)
        assertNull(current.startedAt)
        assertNull(current.expiresAt)
        assertEquals(10, PlanCatalog.require("free").mcpPerMinute)
        assertEquals(300, PlanCatalog.require("free").mcpPerDay)
    }

    @Test
    fun `expired plan is free`() {
        val started = now.minusSeconds(40 * 24 * 3600L)
        val expired = now.minusSeconds(3600)
        `when`(plans.findById(me)).thenReturn(Optional.of(MemberPlanEntity(me, "pro", started, expired)))
        val current = service.currentPlan(me, now)
        assertEquals("free", current.plan)
        assertNull(current.startedAt)
        assertNull(current.expiresAt)
    }

    @Test
    fun `active pro is returned with dates and mcp limits`() {
        val expires = now.plusSeconds(20 * 24 * 3600L)
        `when`(plans.findById(me)).thenReturn(Optional.of(MemberPlanEntity(me, "pro", now, expires)))
        val current = service.currentPlan(me, now)
        assertEquals("pro", current.plan)
        assertEquals(now, current.startedAt)
        assertEquals(expires, current.expiresAt)
        assertEquals(30, PlanCatalog.require(current.plan).mcpPerMinute)
        assertEquals(3_000, PlanCatalog.require(current.plan).mcpPerDay)
    }

    @Test
    fun `upgrade from free to pro grants credits and stores order`() {
        `when`(members.lockById(me)).thenReturn(mock(AuthMember::class.java))
        `when`(plans.findById(me)).thenReturn(Optional.empty())
        `when`(orders.findByMemberIdAndOrderKey(me, "ord-pro")).thenReturn(Optional.empty())
        `when`(orders.save(ArgumentMatchers.any(CreditOrderEntity::class.java))).thenAnswer { it.arguments[0] }
        `when`(plans.save(ArgumentMatchers.any(MemberPlanEntity::class.java))).thenAnswer { it.arguments[0] }

        val result = service.subscribe(me, PlanSubscribeRequest("pro", "ord-pro"), now)

        assertEquals("pro", result.plan)
        assertEquals(now, result.startedAt)
        assertEquals(now.plusSeconds(30 * 24 * 3600L), result.expiresAt)
        verify(credits).grant(eq(me), eq(CreditKind.PURCHASE), eq(BigDecimal("1100")), eq(now))
        verify(orders).save(ArgumentMatchers.any(CreditOrderEntity::class.java))
        verify(plans).save(ArgumentMatchers.any(MemberPlanEntity::class.java))
    }

    @Test
    fun `upgrade from pro to max is allowed`() {
        val expires = now.plusSeconds(10 * 24 * 3600L)
        `when`(members.lockById(me)).thenReturn(mock(AuthMember::class.java))
        `when`(plans.findById(me)).thenReturn(Optional.of(MemberPlanEntity(me, "pro", now.minusSeconds(1000), expires)))
        `when`(orders.findByMemberIdAndOrderKey(me, "ord-max")).thenReturn(Optional.empty())
        `when`(orders.save(ArgumentMatchers.any(CreditOrderEntity::class.java))).thenAnswer { it.arguments[0] }
        `when`(plans.save(ArgumentMatchers.any(MemberPlanEntity::class.java))).thenAnswer { it.arguments[0] }

        val result = service.subscribe(me, PlanSubscribeRequest("max", "ord-max"), now)

        assertEquals("max", result.plan)
        assertEquals(now, result.startedAt)
        assertEquals(now.plusSeconds(30 * 24 * 3600L), result.expiresAt)
        verify(credits).grant(eq(me), eq(CreditKind.PURCHASE), eq(BigDecimal("3600")), eq(now))
    }

    @Test
    fun `same or lower plan is rejected with 409 semantics`() {
        val expires = now.plusSeconds(10 * 24 * 3600L)
        `when`(members.lockById(me)).thenReturn(mock(AuthMember::class.java))
        `when`(plans.findById(me)).thenReturn(Optional.of(MemberPlanEntity(me, "pro", now, expires)))
        `when`(orders.findByMemberIdAndOrderKey(me, "ord-same")).thenReturn(Optional.empty())

        assertThrows(PlanChangeNotAllowedException::class.java) {
            service.subscribe(me, PlanSubscribeRequest("pro", "ord-same"), now)
        }
        assertThrows(PlanChangeNotAllowedException::class.java) {
            service.subscribe(me, PlanSubscribeRequest("free", "ord-down"), now)
        }
        verify(credits, never()).grant(eq(me), eq(CreditKind.PURCHASE), anyAmount(), anyTime())
        verify(orders, never()).save(ArgumentMatchers.any(CreditOrderEntity::class.java))
    }

    @Test
    fun `same orderKey is granted once`() {
        val existing = CreditOrderEntity(
            UUID.randomUUID(), me, "plan-pro", 9_900, 1_100, "paid", "ord-dup", now.minusSeconds(60),
        )
        val expires = now.plusSeconds(20 * 24 * 3600L)
        `when`(members.lockById(me)).thenReturn(mock(AuthMember::class.java))
        `when`(orders.findByMemberIdAndOrderKey(me, "ord-dup")).thenReturn(Optional.of(existing))
        `when`(plans.findById(me)).thenReturn(Optional.of(MemberPlanEntity(me, "pro", now.minusSeconds(60), expires)))

        val first = service.subscribe(me, PlanSubscribeRequest("pro", "ord-dup"), now)
        val second = service.subscribe(me, PlanSubscribeRequest("pro", "ord-dup"), now)

        assertEquals(first, second)
        assertEquals("pro", first.plan)
        verify(credits, never()).grant(eq(me), eq(CreditKind.PURCHASE), anyAmount(), anyTime())
        verify(orders, never()).save(ArgumentMatchers.any(CreditOrderEntity::class.java))
        verify(plans, never()).save(ArgumentMatchers.any(MemberPlanEntity::class.java))
    }

    @Test
    fun `same orderKey with a different product is rejected`() {
        val existing = CreditOrderEntity(
            UUID.randomUUID(), me, "credit-100", 1_000, 100, "paid", "ord-reuse", now.minusSeconds(60),
        )
        `when`(members.lockById(me)).thenReturn(mock(AuthMember::class.java))
        `when`(orders.findByMemberIdAndOrderKey(me, "ord-reuse")).thenReturn(Optional.of(existing))

        assertThrows(PlanOrderKeyConflictException::class.java) {
            service.subscribe(me, PlanSubscribeRequest("pro", "ord-reuse"), now)
        }
        verify(credits, never()).grant(eq(me), eq(CreditKind.PURCHASE), anyAmount(), anyTime())
        verify(plans, never()).save(ArgumentMatchers.any(MemberPlanEntity::class.java))
    }

    @Test
    fun `unknown plan is rejected`() {
        assertThrows(UnknownPlanException::class.java) {
            service.subscribe(me, PlanSubscribeRequest("ultra", "ord-x"), now)
        }
        verify(orders, never()).findByMemberIdAndOrderKey(eq(me), ArgumentMatchers.anyString())
        verify(credits, never()).grant(eq(me), eq(CreditKind.PURCHASE), anyAmount(), anyTime())
    }

    @Test
    fun `catalog lists three plans with mcp limits`() {
        val listed = service.listPlans()
        assertEquals(listOf("free", "pro", "max"), listed.map { it.code })
        assertEquals(listOf(0, 9_900, 29_900), listed.map { it.priceKrw })
        assertEquals(listOf(0, 1_100, 3_600), listed.map { it.credits })
        assertEquals(listOf(10, 30, 60), listed.map { it.mcpPerMinute })
        assertEquals(listOf(300, 3_000, 10_000), listed.map { it.mcpPerDay })
        verify(plans, times(0)).findById(me)
    }
}
