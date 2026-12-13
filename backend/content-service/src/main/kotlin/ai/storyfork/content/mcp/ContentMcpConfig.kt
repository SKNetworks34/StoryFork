package ai.storyfork.content.mcp

import ai.storyfork.content.auth.service.CoreMcpRateLimitService
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper
import io.modelcontextprotocol.server.McpStatelessServerFeatures
import io.modelcontextprotocol.server.McpStatelessSyncServer
import org.springframework.ai.mcp.customizer.McpStatelessSyncServerCustomizer
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.json.JsonMapper

/**
 * `spring.ai.mcp.server.enabled=false`이면 Spring AI는 아래 전송 빈이 주입받는 JSON 매퍼·속성 빈을 등록하지 않는다.
 * 같은 조건으로 이 설정도 빠져야 MCP를 끈 채로 서비스가 뜬다(protocol은 application.properties가 STATELESS로 고정한다).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "spring.ai.mcp.server", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class ContentMcpConfig {
    /**
     * Spring AI 기본 Stateless 전송과 같되 요청마다 호출자(검증된 회원)를 transport context에 싣는다.
     * 기본 전송은 `@ConditionalOnMissingBean`이라 이 빈이 있으면 물러나고, 라우터 함수는 이 빈으로 만들어진다.
     */
    @Bean
    fun contentMcpTransport(@Qualifier("mcpServerJsonMapper") mapper: JsonMapper, properties: McpServerStreamableHttpProperties): WebMvcStatelessServerTransport =
        WebMvcStatelessServerTransport.builder()
            .jsonMapper(JacksonMcpJsonMapper(mapper))
            .messageEndpoint(properties.mcpEndpoint)
            .contextExtractor { mcpCallerContext() }
            .build()

    /** API Key `tools/list`에서 금지 도구를 숨긴다(세션 Bearer는 전부 노출). */
    @Bean
    fun apiKeyToolListCustomizer(): McpStatelessSyncServerCustomizer =
        McpStatelessSyncServerCustomizer { spec -> spec.addToolFilter(::apiKeyToolListVisible) }

    /**
     * 자동 구성 `toolSpecs` 목록의 callHandler를 감싸 API Key 금지 도구·속도 한도를 도구 파일 수정 없이 거른다.
     * MCP 서버가 도구를 제공하는데 beanName이 어긋나 한 번도 적용되지 않으면 시작 시 실패한다(서버가 없는 컨텍스트는 검사하지 않는다).
     */
    @Bean
    fun apiKeyToolGuardPostProcessor(
        rateLimits: ObjectProvider<CoreMcpRateLimitService>,
        servers: ObjectProvider<McpStatelessSyncServer>,
    ): BeanPostProcessor =
        object : BeanPostProcessor, SmartInitializingSingleton {
            @Volatile private var applied = false
            override fun postProcessAfterInitialization(bean: Any, beanName: String): Any {
                if (beanName != "toolSpecs" || bean !is List<*>) return bean
                if (bean.isEmpty() || bean.first() !is McpStatelessServerFeatures.SyncToolSpecification) return bean
                @Suppress("UNCHECKED_CAST")
                val specs = bean as List<McpStatelessServerFeatures.SyncToolSpecification>
                val limits = rateLimits.ifAvailable
                applied = true
                return specs.map { spec ->
                    val toolName = spec.tool().name()
                    val original = spec.callHandler()
                    McpStatelessServerFeatures.SyncToolSpecification(spec.tool()) { ctx, req ->
                        try {
                            guardApiKeyToolCall(ctx, toolName, limits)
                            original.apply(ctx, req)
                        } catch (error: McpToolFailure) {
                            mcpToolFailureResult(error)
                        }
                    }
                }
            }
            override fun afterSingletonsInstantiated() {
                if (servers.ifAvailable != null) check(applied) { "MCP toolSpecs API Key guard was not applied (beanName mismatch?)" }
            }
        }
}
