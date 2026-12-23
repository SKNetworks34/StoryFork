package ai.storyfork.world.auth.config

import ai.storyfork.world.auth.service.CoreAuthVerificationService
import jakarta.servlet.DispatcherType
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter
import tools.jackson.databind.json.JsonMapper

@Configuration(proxyBeanMethods = false)
class WorldSecurityConfig {
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun healthSecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http.securityMatcher("/api/v1/health")
            .csrf { it.disable() }.cors { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.requestMatchers(HttpMethod.GET, "/api/v1/health").permitAll() }
            .httpBasic { it.disable() }.formLogin { it.disable() }.logout { it.disable() }
        return http.build()
    }

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    fun aiInternalSecurityFilterChain(http: HttpSecurity, @Value("\${INTERNAL_TOKEN:}") token: String): SecurityFilterChain {
        http.securityMatcher("/internal/v1/ai/**").csrf { it.disable() }.cors { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().hasAuthority("AI_SERVICE") }
            .addFilterBefore(OperationsServiceTokenFilter(token, "X-Internal-Token", "AI_SERVICE"), AnonymousAuthenticationFilter::class.java)
            .httpBasic { it.disable() }.formLogin { it.disable() }.logout { it.disable() }
        return http.build()
    }

    /** Content → World 포트(§9.1, D9): /internal/v1/content-port/ 접두사만. */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 2)
    fun contentInternalSecurityFilterChain(
        http: HttpSecurity,
        @Value("\${CONTENT_WORLD_SERVICE_TOKEN:}") token: String,
    ): SecurityFilterChain {
        http.securityMatcher("/internal/v1/content-port/**").csrf { it.disable() }.cors { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().hasAuthority("CONTENT_SERVICE") }
            .addFilterBefore(
                OperationsServiceTokenFilter(token, "X-Content-Service-Token", "CONTENT_SERVICE"),
                AnonymousAuthenticationFilter::class.java,
            )
            .httpBasic { it.disable() }.formLogin { it.disable() }.logout { it.disable() }
        return http.build()
    }

    /** 운영 → World: 제한·카드 카테고리(기존 경로 유지). Content 포트와 겹치지 않는다. */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 3)
    fun operationsInternalSecurityFilterChain(
        http: HttpSecurity,
        @Value("\${OPERATIONS_SERVICE_TOKEN:}") token: String,
    ): SecurityFilterChain {
        http.securityMatcher(
            "/internal/v1/world-studios",
            "/internal/v1/world-studios/**",
            "/internal/v1/card-categories",
            "/internal/v1/card-categories/**",
        ).csrf { it.disable() }.cors { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().hasAuthority("OPERATIONS_SERVICE") }
            .addFilterBefore(OperationsServiceTokenFilter(token), AnonymousAuthenticationFilter::class.java)
            .httpBasic { it.disable() }.formLogin { it.disable() }.logout { it.disable() }
        return http.build()
    }

    /**
     * 세계관 MCP(DEC-72): 인증은 도구가 판단하므로 익명은 통과시키고, Bearer가 있으면 같은 필터가 확인한다(잘못된 토큰·API Key는 401).
     * spring.ai.mcp.server.streamable-http.mcp-endpoint를 바꾸면 matcher도 맞춘다.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 4)
    fun mcpSecurityFilterChain(
        http: HttpSecurity,
        service: CoreAuthVerificationService,
        mapper: JsonMapper,
    ): SecurityFilterChain {
        http.securityMatcher("/mcp", "/mcp/**").csrf { it.disable() }.cors { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .addFilterBefore(WorldAuthenticationFilter(service, mapper), AnonymousAuthenticationFilter::class.java)
            .httpBasic { it.disable() }.formLogin { it.disable() }.logout { it.disable() }
        return http.build()
    }

    @Bean
    fun worldSecurityFilterChain(
        http: HttpSecurity,
        service: CoreAuthVerificationService,
        mapper: JsonMapper,
    ): SecurityFilterChain {
        http.csrf { it.disable() }.cors { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests {
                it.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                    .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/public/world-studios",
                        "/api/v1/public/world-studios/**",
                        "/api/v1/public/card-categories",
                    ).permitAll()
                    .requestMatchers("/api/v1/world-studios", "/api/v1/world-studios/**").authenticated()
                    .anyRequest().denyAll()
            }
            .exceptionHandling {
                it.authenticationEntryPoint { _, response, _ ->
                    response.setHeader("WWW-Authenticate", "Bearer")
                    response.status = 401
                }
            }
            .addFilterBefore(WorldAuthenticationFilter(service, mapper), AnonymousAuthenticationFilter::class.java)
            .httpBasic { it.disable() }.formLogin { it.disable() }.logout { it.disable() }
        return http.build()
    }
}
