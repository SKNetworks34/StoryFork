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

    /** Content → World 내부 API(D9): CONTENT_WORLD_SERVICE_TOKEN. */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 2)
    fun contentInternalSecurityFilterChain(
        http: HttpSecurity,
        @Value("\${CONTENT_WORLD_SERVICE_TOKEN:}") token: String,
    ): SecurityFilterChain {
        http.securityMatcher(
            "/internal/v1/world-studios",
            "/internal/v1/world-studios/**",
            "/internal/v1/genre-world-counts",
            "/internal/v1/public-worlds",
            "/internal/v1/public-worlds/**",
            "/internal/v1/works/*/reader-cards",
            "/internal/v1/works/*/reader-card-list",
            "/internal/v1/works/*/inherited-world",
            "/internal/v1/works/*/inherited-source",
            "/internal/v1/manuscript-build",
            "/internal/v1/manuscript-build/**",
        ).csrf { it.disable() }.cors { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().hasAuthority("CONTENT_SERVICE") }
            .addFilterBefore(
                OperationsServiceTokenFilter(token, "X-Content-Service-Token", "CONTENT_SERVICE"),
                AnonymousAuthenticationFilter::class.java,
            )
            .httpBasic { it.disable() }.formLogin { it.disable() }.logout { it.disable() }
        return http.build()
    }

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 3)
    fun operationsInternalSecurityFilterChain(
        http: HttpSecurity,
        @Value("\${OPERATIONS_SERVICE_TOKEN:}") token: String,
    ): SecurityFilterChain {
        http.securityMatcher("/internal/v1/**").csrf { it.disable() }.cors { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().hasAuthority("OPERATIONS_SERVICE") }
            .addFilterBefore(OperationsServiceTokenFilter(token), AnonymousAuthenticationFilter::class.java)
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
