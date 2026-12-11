package ai.storyfork.core.plan

import ai.storyfork.core.plan.controller.PlanController
import ai.storyfork.core.plan.service.McpRateLimitService
import ai.storyfork.core.plan.service.PlanSubscriptionService
import ai.storyfork.core.plan.service.UnknownPlanException
import ai.storyfork.core.plan.service.dto.MemberPlanResponse
import ai.storyfork.core.plan.service.dto.PlanSubscribeRequest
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

/** 구독 API: 빈·긴 orderKey 400, UNIQUE 위반 시 한 번 재시도. */
class PlanControllerTest {
    private val subscriptions = mock(PlanSubscriptionService::class.java)
    private val mcpRateLimits = mock(McpRateLimitService::class.java)
    private val controller = PlanController(subscriptions, mcpRateLimits)
    private val me = UUID.randomUUID()
    private val jwt = Jwt.withTokenValue("t").header("alg", "none").subject(me.toString()).build()

    private fun anyMember(): UUID = ArgumentMatchers.any(UUID::class.java) ?: me
    private fun anyBody(): PlanSubscribeRequest =
        ArgumentMatchers.any(PlanSubscribeRequest::class.java) ?: PlanSubscribeRequest("pro", "x")
    private fun anyTime(): Instant = ArgumentMatchers.any(Instant::class.java) ?: Instant.EPOCH

    @Test
    fun `IllegalArgumentException is 400 and UNKNOWN_PLAN is only for unknown plans`() {
        val badKey = controller.badRequest(IllegalArgumentException("orderKey가 올바르지 않습니다."))
        assertEquals(400, badKey.statusCode.value())
        assertEquals(MediaType.APPLICATION_PROBLEM_JSON, badKey.headers.contentType)
        assertEquals("orderKey가 올바르지 않습니다.", badKey.body?.detail)
        assertNull(badKey.body?.properties?.get("code"))

        val unknown = controller.badRequest(UnknownPlanException("알 수 없는 요금제입니다."))
        assertEquals(400, unknown.statusCode.value())
        assertEquals("UNKNOWN_PLAN", unknown.body?.properties?.get("code"))
        assertEquals("알 수 없는 요금제입니다.", unknown.body?.detail)
    }

    @Test
    fun `DataIntegrityViolationException retries subscribe once`() {
        val body = PlanSubscribeRequest("pro", "race")
        val replay = MemberPlanResponse("pro", Instant.parse("2026-12-11T01:00:00Z"), Instant.parse("2027-01-10T01:00:00Z"))
        `when`(subscriptions.subscribe(anyMember(), anyBody(), anyTime()))
            .thenThrow(DataIntegrityViolationException("duplicate order_key"))
            .thenReturn(replay)
        `when`(mcpRateLimits.usedToday(anyMember(), anyTime())).thenReturn(0)

        assertEquals(replay, controller.subscribe(jwt, body))
        verify(subscriptions, times(2)).subscribe(anyMember(), anyBody(), anyTime())
    }

    @Test
    fun `subscribe response fills mcpUsedToday from usedToday`() {
        val body = PlanSubscribeRequest("pro", "ord")
        val subscribed = MemberPlanResponse("pro", Instant.parse("2026-12-11T01:00:00Z"), Instant.parse("2027-01-10T01:00:00Z"), mcpUsedToday = 0)
        `when`(subscriptions.subscribe(anyMember(), anyBody(), anyTime())).thenReturn(subscribed)
        `when`(mcpRateLimits.usedToday(anyMember(), anyTime())).thenReturn(17)

        assertEquals(17, controller.subscribe(jwt, body).mcpUsedToday)
        verify(mcpRateLimits).usedToday(anyMember(), anyTime())
    }
}
