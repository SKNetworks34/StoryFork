package ai.storyfork.core.plan

import ai.storyfork.core.plan.service.McpRateLimitDecision
import ai.storyfork.core.plan.service.McpRateLimitService
import ai.storyfork.core.plan.service.PlanSubscriptionService
import ai.storyfork.core.plan.service.dto.MemberPlanResponse
import java.time.Duration
import java.time.Instant
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/** 요금제별 MCP 분·일 한도(Free 11번째 분당 429, 일 한도, KST 자정, 만료→Free). */
class McpRateLimitServiceTest {
    private val me = UUID.randomUUID()
    private val plans = mock(PlanSubscriptionService::class.java)
    private val service = McpRateLimitService(plans)

    private fun freeAt(now: Instant) {
        `when`(plans.currentPlan(me, now)).thenReturn(MemberPlanResponse("free", null, null))
    }

    private fun proAt(now: Instant) {
        `when`(plans.currentPlan(me, now)).thenReturn(MemberPlanResponse("pro", now, now.plusSeconds(30 * 24 * 3600L)))
    }

    @Test
    fun `free eleventh call in the same minute is limited`() {
        // 2026-12-11 00:00 KST = 2026-12-10T15:00:00Z
        val t0 = Instant.parse("2026-12-10T15:00:00Z")
        freeAt(t0)
        repeat(10) {
            assertEquals(McpRateLimitDecision.Allowed, service.tryAcquire(me, t0))
        }
        val limited = service.tryAcquire(me, t0)
        assertTrue(limited is McpRateLimitDecision.Limited)
        assertTrue((limited as McpRateLimitDecision.Limited).retryAfterSeconds >= 1)
    }

    @Test
    fun `free daily limit rejects the 301st call`() {
        val t0 = Instant.parse("2026-12-10T15:00:00Z")
        freeAt(t0)
        // 분당 10이므로 1분씩 건너뛰며 300회
        repeat(300) { i ->
            val now = t0.plusSeconds((i / 10) * 60L)
            freeAt(now)
            assertEquals(McpRateLimitDecision.Allowed, service.tryAcquire(me, now), "i=$i")
        }
        val next = t0.plusSeconds(30 * 60L)
        freeAt(next)
        val limited = service.tryAcquire(me, next)
        assertTrue(limited is McpRateLimitDecision.Limited)
        assertEquals(300, service.usedToday(me, next))
    }

    @Test
    fun `KST midnight resets the daily counter`() {
        val beforeMidnight = Instant.parse("2026-12-10T14:59:00Z") // 23:59 KST
        freeAt(beforeMidnight)
        repeat(10) { assertEquals(McpRateLimitDecision.Allowed, service.tryAcquire(me, beforeMidnight)) }
        assertEquals(10, service.usedToday(me, beforeMidnight))

        val afterMidnight = Instant.parse("2026-12-10T15:00:00Z") // 00:00 KST next day
        freeAt(afterMidnight)
        assertEquals(0, service.usedToday(me, afterMidnight))
        assertEquals(McpRateLimitDecision.Allowed, service.tryAcquire(me, afterMidnight))
        assertEquals(1, service.usedToday(me, afterMidnight))
    }

    @Test
    fun `expired plan uses free minute limit`() {
        val t0 = Instant.parse("2026-12-10T15:00:00Z")
        // currentPlan이 이미 free를 돌려줌(만료 반영)
        freeAt(t0)
        repeat(10) { assertEquals(McpRateLimitDecision.Allowed, service.tryAcquire(me, t0)) }
        assertTrue(service.tryAcquire(me, t0) is McpRateLimitDecision.Limited)
    }

    @Test
    fun `pro allows 30 calls per minute`() {
        val t0 = Instant.parse("2026-12-10T15:00:00Z")
        proAt(t0)
        repeat(30) { assertEquals(McpRateLimitDecision.Allowed, service.tryAcquire(me, t0)) }
        assertTrue(service.tryAcquire(me, t0) is McpRateLimitDecision.Limited)
    }

    @Test
    fun `usedToday does not consume quota`() {
        val t0 = Instant.parse("2026-12-10T15:00:00Z")
        freeAt(t0)
        assertEquals(0, service.usedToday(me, t0))
        assertEquals(McpRateLimitDecision.Allowed, service.tryAcquire(me, t0))
        assertEquals(1, service.usedToday(me, t0))
        assertEquals(1, service.usedToday(me, t0))
    }

    @Test
    fun `retry after is at least one second`() {
        val t0 = Instant.parse("2026-12-10T15:00:00Z")
        freeAt(t0)
        repeat(10) { service.tryAcquire(me, t0) }
        val limited = service.tryAcquire(me, t0) as McpRateLimitDecision.Limited
        assertTrue(limited.retryAfterSeconds >= 1)
        assertTrue(limited.retryAfter > Duration.ZERO)
    }

    @Test
    fun `stale day counters are purged past threshold`() {
        val oldDay = Instant.parse("2026-12-09T15:00:00Z")
        val newDay = Instant.parse("2026-12-10T15:00:00Z")
        val members = List(10_001) { UUID.randomUUID() }
        members.forEach { id ->
            `when`(plans.currentPlan(id, oldDay)).thenReturn(MemberPlanResponse("free", null, null))
            assertEquals(McpRateLimitDecision.Allowed, service.tryAcquire(id, oldDay))
        }
        `when`(plans.currentPlan(members[0], newDay)).thenReturn(MemberPlanResponse("free", null, null))
        assertEquals(McpRateLimitDecision.Allowed, service.tryAcquire(members[0], newDay))

        val daysField = McpRateLimitService::class.java.getDeclaredField("days")
        daysField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val days = daysField.get(service) as Map<UUID, *>
        assertEquals(1, days.size)
        assertTrue(days.containsKey(members[0]))
    }
}
