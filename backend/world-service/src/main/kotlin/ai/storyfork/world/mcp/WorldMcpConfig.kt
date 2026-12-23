package ai.storyfork.world.mcp

import io.modelcontextprotocol.common.McpTransportContext
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper
import java.util.UUID
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import tools.jackson.databind.json.JsonMapper

private const val CALLER = "storyfork.mcp.caller"

/**
 * `spring.ai.mcp.server.enabled=false`이면 Spring AI는 아래 전송 빈이 주입받는 JSON 매퍼·속성 빈을 등록하지 않는다.
 * 같은 조건으로 이 설정도 빠져야 MCP를 끈 채로 서비스가 뜬다(protocol은 application.properties가 STATELESS로 고정한다).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "spring.ai.mcp.server", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class WorldMcpConfig {
    /** Spring AI 기본 Stateless 전송과 같되 요청마다 호출자를 transport context에 싣는다. 이 빈이 있으면 기본 전송은 물러난다. */
    @Bean
    fun worldMcpTransport(@Qualifier("mcpServerJsonMapper") mapper: JsonMapper, properties: McpServerStreamableHttpProperties): WebMvcStatelessServerTransport =
        WebMvcStatelessServerTransport.builder()
            .jsonMapper(JacksonMcpJsonMapper(mapper))
            .messageEndpoint(properties.mcpEndpoint)
            .contextExtractor { mcpCallerContext() }
            .build()
}

/** World 인증 필터가 확인한 회원 UUID만 도구로 넘긴다. 도구는 요청 스레드가 아닐 수 있어 SecurityContextHolder를 읽지 않는다. */
internal fun mcpCallerContext(): McpTransportContext {
    val authentication = SecurityContextHolder.getContext().authentication
    if (authentication == null || !authentication.isAuthenticated || authentication is AnonymousAuthenticationToken) return McpTransportContext.EMPTY
    return McpTransportContext.create(mapOf(CALLER to UUID.fromString(authentication.name)))
}

internal fun McpTransportContext.callerUuid(): UUID =
    get(CALLER) as? UUID ?: throw McpToolFailure(401, "AUTHENTICATION_REQUIRED", "인증이 필요해요. 사용자 Bearer 토큰과 함께 호출해 주세요.")
