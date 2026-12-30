package ai.storyfork.core.auth.config

import ai.storyfork.core.auth.service.AuthVerificationService
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.http.HttpMethod
import org.springframework.security.config.Customizer.withDefaults
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.filter.OncePerRequestFilter

// Content 서비스 토큰을 허용하는 정확한 경로. 나머지 /internal 경로는 운영 서비스 토큰만 받는다.
private const val SCHEDULED_VERIFICATION = "/internal/v1/auth/verify-scheduled-member"
// Content가 AI 작업에 쓰는 크레딧 예약·정산·해제와 속도 제한(사용자 Bearer 없이 서비스 토큰만).
private val RESERVATION_PATHS = arrayOf("/internal/v1/credits/reservations", "/internal/v1/credits/reservations/settle",
    "/internal/v1/credits/reservations/release")
private val CREDIT_PATHS = arrayOf(*RESERVATION_PATHS, "/internal/v1/ai-rate-limit/acquire", "/internal/v1/mcp-rate-limit/acquire")
private val CONTENT_SERVICE_PATHS = setOf("/internal/v1/auth/verify", "/internal/v1/members/nicknames", SCHEDULED_VERIFICATION, *CREDIT_PATHS)
// World는 verify·닉네임과 설정집 AI의 크레딧 예약·정산·해제만. 속도 제한·운영 경로는 받지 않는다.
private val WORLD_SERVICE_PATHS = setOf("/internal/v1/auth/verify", "/internal/v1/members/nicknames", *RESERVATION_PATHS)
// AI는 집필 채팅 SSE(DEC-73)의 회원 확인과 크레딧 예약·정산·해제만.
private val AI_SERVICE_PATHS = setOf("/internal/v1/auth/verify", *RESERVATION_PATHS)

internal fun isTrustedInternalCaller(
    uri: String,
    content: String?,
    operations: String?,
    world: String?,
    ai: String?,
    service: AuthVerificationService,
): Boolean {
    if (uri in WORLD_SERVICE_PATHS && service.isWorld(world)) return true
    if (uri in AI_SERVICE_PATHS && service.isAi(ai)) return true
    return if (uri in CONTENT_SERVICE_PATHS) service.isTrusted(content, operations) else service.isOperations(operations)
}

@Configuration(proxyBeanMethods = false)
class InternalAuthSecurityConfig {
    @Bean
    @Order(1)
    fun internalAuthSecurityFilterChain(http: HttpSecurity, service: AuthVerificationService): SecurityFilterChain {
        val serviceCredential = object : OncePerRequestFilter() {
            override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
                // 운영 전용 회원 API는 운영 서비스 토큰만, 인증·닉네임은 Content·운영·(해당 경로만) World·AI 토큰을 받는다.
                // 정확한 내부 경로만 Content/World/AI 토큰을 허용하고, 인코딩 변형을 포함한 나머지는 운영 토큰만 받는다.
                val trusted = isTrustedInternalCaller(
                    request.requestURI,
                    request.getHeader("X-Content-Service-Token"),
                    request.getHeader("X-Operations-Service-Token"),
                    request.getHeader("X-World-Service-Token"),
                    request.getHeader("X-AI-Service-Token"),
                    service,
                )
                if (!trusted) {
                    response.status = 403
                    return
                }
                chain.doFilter(request, response)
            }
        }
        // Only this internal, service-authenticated chain is CSRF-exempt; public mutations remain protected.
        http.securityMatcher("/internal/**").csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests {
                // 닉네임 조회는 사용자 JWT 없이 위 서비스 자격 필터만 통과하면 된다(필터가 403으로 걸러낸 요청은 여기 오지 않는다).
                // verify는 Bearer가 JWT·sfk_ 둘 다일 수 있어 서비스 자격만 통과시킨 뒤 AuthVerificationService가 판정한다.
                it.requestMatchers(HttpMethod.POST, "/internal/v1/auth/verify", "/internal/v1/members/nicknames", SCHEDULED_VERIFICATION, *CREDIT_PATHS).permitAll()
                    .requestMatchers(HttpMethod.POST, "/internal/v1/members/admins").authenticated()
                    .requestMatchers(HttpMethod.GET, "/internal/v1/members", "/internal/v1/members/stats").authenticated()
                    .requestMatchers(HttpMethod.PUT, "/internal/v1/members/*/restriction").authenticated()
                    .requestMatchers(HttpMethod.DELETE, "/internal/v1/members/*/restriction").authenticated()
                    // 운영 서비스의 회원 크레딧 조회·지급·회수(DEC-57)와 묶음 잔액 조회는 Content 토큰을 받지 않고 운영 토큰과 operator Bearer만 받는다.
                    .requestMatchers(HttpMethod.GET, "/internal/v1/credits/members/*").authenticated()
                    .requestMatchers(HttpMethod.POST, "/internal/v1/credits/members/*/grants", "/internal/v1/credits/members/*/revocations", "/internal/v1/credits/balances").authenticated()
                    .anyRequest().denyAll()
            }
            .oauth2ResourceServer {
                // verify는 Bearer가 JWT·sfk_ 둘 다라 Resource Server가 JWT로 해석하지 않게 둔다.
                it.jwt(withDefaults())
                it.bearerTokenResolver { request ->
                    if (request.requestURI == "/internal/v1/auth/verify") null
                    else DefaultBearerTokenResolver().resolve(request)
                }
            }
            .addFilterBefore(serviceCredential, BearerTokenAuthenticationFilter::class.java)
            .httpBasic { it.disable() }.formLogin { it.disable() }.logout { it.disable() }
        return http.build()
    }
}
