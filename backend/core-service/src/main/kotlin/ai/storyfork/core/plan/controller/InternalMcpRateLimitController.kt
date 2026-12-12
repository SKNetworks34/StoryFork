package ai.storyfork.core.plan.controller

import ai.storyfork.core.plan.service.McpRateLimitDecision
import ai.storyfork.core.plan.service.McpRateLimitService
import ai.storyfork.core.plan.service.dto.McpRateLimitAcquireRequest
import ai.storyfork.core.plan.service.dto.McpRateLimitAcquireResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * Content `/mcp` API Key 호출의 요금제별 속도 제한.
 * Content 서비스 토큰만(사용자 Bearer 없음). 허용이면 200 `{allowed:true}`, 아니면 429 + Retry-After.
 */
@RestController
class InternalMcpRateLimitController(private val rateLimits: McpRateLimitService) {
    @PostMapping("/internal/v1/mcp-rate-limit/acquire")
    fun acquire(@RequestBody body: McpRateLimitAcquireRequest): ResponseEntity<McpRateLimitAcquireResponse> =
        when (val decision = rateLimits.tryAcquire(body.memberId)) {
            McpRateLimitDecision.Allowed -> ResponseEntity.ok(McpRateLimitAcquireResponse(allowed = true))
            is McpRateLimitDecision.Limited -> {
                val seconds = decision.retryAfterSeconds
                ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, seconds.toString())
                    .body(McpRateLimitAcquireResponse(allowed = false, code = "MCP_RATE_LIMITED", retryAfterSeconds = seconds))
            }
        }
}
