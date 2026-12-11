package ai.storyfork.core.plan.service.dto

import java.time.Instant

data class PlanCatalogItemResponse(
    val code: String,
    val name: String,
    val priceKrw: Int,
    val credits: Int,
    val mcpPerMinute: Int,
    val mcpPerDay: Int,
)

data class MemberPlanResponse(
    val plan: String,
    val startedAt: Instant?,
    val expiresAt: Instant?,
    /** 오늘(KST) MCP API Key 호출 수. 구독 응답은 0. */
    val mcpUsedToday: Int = 0,
)

data class PlanSubscribeRequest(val plan: String?, val orderKey: String?)
