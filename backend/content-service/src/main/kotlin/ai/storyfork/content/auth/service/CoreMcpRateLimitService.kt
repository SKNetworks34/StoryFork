package ai.storyfork.content.auth.service

import ai.storyfork.content._common.helper.executeHttpCall
import ai.storyfork.content.auth.client.CoreMcpRateLimitClient
import ai.storyfork.content.auth.client.McpRateLimitAcquirePayload
import ai.storyfork.content.mcp.McpToolFailure
import java.util.UUID
import org.springframework.stereotype.Service
import tools.jackson.databind.json.JsonMapper

/** Core MCP 속도 제한 acquire. 429는 도구 오류로, 연동 실패는 503으로 알린다(성공으로 숨기지 않음). */
@Service
class CoreMcpRateLimitService(
    private val client: CoreMcpRateLimitClient,
    private val mapper: JsonMapper,
) {
    fun acquire(memberId: UUID) {
        executeHttpCall(
            onTimeout = { McpToolFailure(503, "CORE_MCP_RATE_UNAVAILABLE", "요금제 한도 확인에 실패했어요.") },
            onUnavailable = { McpToolFailure(503, "CORE_MCP_RATE_UNAVAILABLE", "요금제 한도 확인에 실패했어요.") },
            onUpstreamError = { error ->
                if (error.statusCode.value() == 429) {
                    val seconds = retryAfterSeconds(error.responseBodyAsString)
                        ?: error.responseHeaders?.getFirst("Retry-After")?.toLongOrNull()
                        ?: 1L
                    McpToolFailure(429, "MCP_RATE_LIMITED", "분당·일당 MCP 호출 한도를 넘었어요. ${seconds}초 뒤에 다시 시도해 주세요.")
                } else {
                    McpToolFailure(503, "CORE_MCP_RATE_UNAVAILABLE", "요금제 한도 확인에 실패했어요.")
                }
            },
            onInvalidResponse = { McpToolFailure(503, "CORE_MCP_RATE_UNAVAILABLE", "요금제 한도 확인에 실패했어요.") },
        ) {
            val body = client.acquire(McpRateLimitAcquirePayload(memberId))
                ?: throw org.springframework.web.client.RestClientException("Empty mcp rate response")
            if (!body.allowed) {
                val seconds = body.retryAfterSeconds ?: 1L
                throw McpToolFailure(429, "MCP_RATE_LIMITED", "분당·일당 MCP 호출 한도를 넘었어요. ${seconds}초 뒤에 다시 시도해 주세요.")
            }
        }
    }

    private fun retryAfterSeconds(body: String): Long? = try {
        mapper.readTree(body)?.get("retryAfterSeconds")?.asLong()
    } catch (_: Exception) {
        null
    }
}
