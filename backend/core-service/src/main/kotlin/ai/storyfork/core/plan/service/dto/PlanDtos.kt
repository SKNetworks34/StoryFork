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
)

data class PlanSubscribeRequest(val plan: String?, val orderKey: String?)
