package ai.storyfork.world.auth.config

import ai.storyfork.world.auth.client.exception.CoreAuthException
import ai.storyfork.world.auth.service.CoreAuthVerificationService
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.json.JsonMapper

const val OPERATOR_AUTHORITY = "ROLE_OPERATOR"

/** Content→World content-port가 운영자 GET 열람임을 알릴 때 쓰는 헤더. 서비스 토큰 체인에서만 신뢰한다. */
const val OPERATOR_READING_HEADER = "X-Operator-Reading"

/**
 * 처리 중 요청이 운영자의 조회(GET·HEAD)면 true다. 운영자는 소유권 없이 열람만 하고 쓰기는 소유자만 한다.
 * 공개 API는 Bearer의 ROLE_OPERATOR, Content→World 포트는 검증된 `X-Operator-Reading`으로 전달한다.
 */
fun operatorReading(): Boolean {
    val request = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request ?: return false
    val method = request.method
    if (method != "GET" && method != "HEAD") return false
    if (SecurityContextHolder.getContext().authentication?.authorities?.any { it.authority == OPERATOR_AUTHORITY } == true) return true
    val path = request.requestURI?.removePrefix(request.contextPath.orEmpty()) ?: return false
    return path.startsWith("/internal/v1/content-port/") && request.getHeader(OPERATOR_READING_HEADER) == "true"
}

/** 사용자 ID 헤더/쿠키는 신뢰하지 않고 Core가 확인한 UUID만 Principal로 만든다. Bearer 없으면 익명으로 통과(인가에서 401). */
class WorldAuthenticationFilter(
    private val service: CoreAuthVerificationService,
    private val mapper: JsonMapper,
) : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val authorization = request.getHeader(HttpHeaders.AUTHORIZATION)
        if (authorization != null && authorization.startsWith("Bearer", ignoreCase = true)) {
            val member = try {
                service.verify(authorization)
            } catch (error: CoreAuthException) {
                SecurityContextHolder.clearContext()
                response.status = error.status
                response.contentType = "application/json"
                response.characterEncoding = "UTF-8"
                if (error.status == 401) response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                mapper.writeValue(response.writer, VerificationErrorResponse(error.message.orEmpty(), error.code))
                return
            }
            // World는 `/mcp`를 포함해 어디에서도 외부 API Key를 받지 않는다(DEC-72: 내부 JWT만).
            if (member.credential == "api-key") {
                SecurityContextHolder.clearContext()
                response.status = 401
                response.contentType = "application/json"
                response.characterEncoding = "UTF-8"
                response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                mapper.writeValue(response.writer, VerificationErrorResponse("API Key는 MCP 접속에만 쓸 수 있어요.", "API_KEY_NOT_ALLOWED"))
                return
            }
            val context = SecurityContextHolder.createEmptyContext()
            val authorities = if (member.operator) listOf(SimpleGrantedAuthority(OPERATOR_AUTHORITY)) else emptyList()
            context.authentication = UsernamePasswordAuthenticationToken.authenticated(member.memberId.toString(), null, authorities)
            SecurityContextHolder.setContext(context)
        }
        try {
            chain.doFilter(request, response)
        } finally {
            SecurityContextHolder.clearContext()
        }
    }
}

private data class VerificationErrorResponse(val detail: String, val code: String)
