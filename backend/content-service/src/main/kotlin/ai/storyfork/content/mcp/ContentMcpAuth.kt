package ai.storyfork.content.mcp

import ai.storyfork.content.auth.config.OPERATOR_AUTHORITY
import ai.storyfork.content.auth.service.CoreMcpRateLimitService
import io.modelcontextprotocol.common.McpTransportContext
import io.modelcontextprotocol.spec.McpSchema
import java.util.UUID
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder

/**
 * MCP 도구 호출자. 값은 기존 `ContentAuthenticationFilter`가 검증한 Bearer에서만 오며 도구 인자로는 받지 않는다.
 * [apiKey]가 true면 외부 API Key 호출이라 금지 도구·요금제 속도 제한을 적용한다.
 */
data class McpCaller(val memberId: String, val operator: Boolean, val apiKey: Boolean = false)

private const val CALLER_KEY = "storyfork.mcp.caller"

/**
 * API Key로 호출하면 거절하는 도구(삭제·발행·공개 전환·연결 해제·독자 즉시 공개 쓰기·되돌릴 수 없는 쓰기).
 * `*McpTools.kt`는 건드리지 않고 [guardApiKeyToolCall]·[apiKeyToolListVisible]에서만 거른다.
 * `world_studio_edit_draft` 등 세계관 초안 편집은 열어 둔다.
 */
val API_KEY_FORBIDDEN_TOOLS: Set<String> = setOf(
    "work_delete",
    "work_stop_fork_publication",
    "work_link_world_studio",
    "work_notice_create",
    "work_notice_update",
    "work_notice_delete",
    "work_fork_world_change",
    "work_update_policy",
    "story_plan_delete",
    "episode_delete_draft",
    "episode_delete",
    "episode_publish",
    "episode_update_visibility",
    "episode_publish_current",
    "episode_schedule_create",
    "episode_schedule_update",
    "episode_schedule_cancel",
    "world_studio_update_publication",
    "world_studio_save_revision",
    "work_setting_commit",
    "work_setting_revert",
)

/**
 * 요청 스레드에서 호출해 인증 결과를 transport context로 옮긴다(Transport의 context extractor가 요청마다 부른다).
 * 도구는 요청 스레드가 아닐 수 있어 SecurityContextHolder를 직접 읽지 않는다. 인증이 없거나 익명이면 호출자를 싣지 않는다.
 */
fun mcpCallerContext(): McpTransportContext {
    val authentication = SecurityContextHolder.getContext().authentication
    if (authentication == null || !authentication.isAuthenticated || authentication is AnonymousAuthenticationToken) {
        return McpTransportContext.EMPTY
    }
    val operator = authentication.authorities.any { it.authority == OPERATOR_AUTHORITY }
    val apiKey = authentication.credentials == "api-key"
    return McpTransportContext.create(mapOf(CALLER_KEY to McpCaller(authentication.name, operator, apiKey)))
}

/** 공개 조회가 회원을 선택으로 받을 때(예: `WorkService.publicRead(id, member)`)의 호출자다. 익명이면 null이다. */
fun McpTransportContext.callerOrNull(): McpCaller? = get(CALLER_KEY) as? McpCaller

/** 사용자 도구의 호출자다. 인증이 없으면 401 도구 오류를 던진다. */
fun McpTransportContext.requireCaller(): McpCaller =
    callerOrNull() ?: throw McpToolFailure(401, "AUTHENTICATION_REQUIRED", "인증이 필요해요. 사용자 Bearer 토큰과 함께 호출해 주세요.")

/**
 * API Key 호출자의 `tools/list`에서 금지 도구를 숨긴다. 세션 Bearer·익명은 전부 보인다.
 * 숨겨도 [guardApiKeyToolCall]이 직접 호출은 403으로 막는다.
 */
fun apiKeyToolListVisible(context: McpTransportContext, tool: McpSchema.Tool): Boolean {
    val caller = context.callerOrNull() ?: return true
    if (!caller.apiKey) return true
    return tool.name() !in API_KEY_FORBIDDEN_TOOLS
}

/**
 * API Key 호출이면 금지 도구·속도 한도를 먼저 검사한다. 세션 Bearer면 아무 것도 하지 않는다.
 * 실패는 [McpToolFailure]로 던지며 호출하는 쪽이 CallToolResult 오류로 바꾼다.
 */
fun guardApiKeyToolCall(
    context: McpTransportContext,
    toolName: String,
    rateLimits: CoreMcpRateLimitService?,
) {
    val caller = context.callerOrNull() ?: return
    if (!caller.apiKey) return
    if (toolName in API_KEY_FORBIDDEN_TOOLS) {
        throw McpToolFailure(403, "API_KEY_TOOL_FORBIDDEN", "API Key로는 이 도구를 쓸 수 없어요.")
    }
    val limits = rateLimits
        ?: throw McpToolFailure(503, "CORE_MCP_RATE_UNAVAILABLE", "요금제 한도 확인에 실패했어요.")
    limits.acquire(UUID.fromString(caller.memberId))
}

/** 도구 오류 메시지를 MCP CallToolResult 형식으로 만든다(첫 줄 HTTP 상태·코드, 둘째 줄 detail). */
fun mcpToolFailureResult(error: McpToolFailure): McpSchema.CallToolResult {
    val detail = error.cause?.message.orEmpty()
    val text = if (detail.isEmpty()) error.message.orEmpty() else "${error.message}\n$detail"
    return McpSchema.CallToolResult.builder().isError(true).addTextContent(text).build()
}
