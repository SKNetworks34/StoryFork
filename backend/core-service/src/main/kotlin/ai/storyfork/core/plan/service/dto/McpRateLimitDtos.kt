package ai.storyfork.core.plan.service.dto

import java.util.UUID

data class McpRateLimitAcquireRequest(val memberId: UUID)

data class McpRateLimitAcquireResponse(
    val allowed: Boolean,
    val code: String? = null,
    val retryAfterSeconds: Long? = null,
)
