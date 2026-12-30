package ai.storyfork.content.auth.config

import ai.storyfork.content.auth.client.exception.CoreAuthException
import ai.storyfork.content.auth.service.CoreAuthVerificationService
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

/** Core가 운영자(`operator=true`)로 확인한 회원의 인증 객체에만 담기는 authority다. */
const val OPERATOR_AUTHORITY = "ROLE_OPERATOR"

/**
 * 처리 중 요청이 운영자의 조회(GET·HEAD)면 true다. 운영자는 소유권 없이 모든 작품을 열람만 하고,
 * 저장·발행·삭제·AI 요청 같은 쓰기는 소유자만 한다(사용자 결정 2026-11-23). 운영 조치는 소유자 확인과 별도 경로다.
 */
fun operatorReading(): Boolean {
    val method = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request?.method
    return (method == "GET" || method == "HEAD") &&
        SecurityContextHolder.getContext().authentication?.authorities?.any { it.authority == OPERATOR_AUTHORITY } == true
}

/**
 * 사용자 ID 헤더/쿠키는 신뢰하지 않고 Core가 확인한 UUID만 Principal로 만든다.
 * [allowApiKey]가 false면(기본) `credential=api-key`는 경로와 상관없이 401이다. MCP 체인만 true로 둔다.
 * [required]면 Bearer가 없는 요청도 401이다. 서비스 토큰이 이미 인증을 채운 내부 체인에서 사용자 확인을 빠뜨리지 않게 한다.
 */
class ContentAuthenticationFilter(
    private val service: CoreAuthVerificationService,
    private val mapper: JsonMapper,
    private val allowApiKey: Boolean = false,
    private val required: Boolean = false,
) : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val authorization = request.getHeader(HttpHeaders.AUTHORIZATION)
        if (authorization != null && authorization.startsWith("Bearer", ignoreCase = true)) {
            val member = try { service.verify(authorization) } catch (error: CoreAuthException) {
                deny(response, error.status, error.message.orEmpty(), error.code)
                return
            }
            // 경로 문자열 검사 없음(인코딩 우회 방지). MCP 체인만 allowApiKey=true.
            if (member.credential == "api-key" && !allowApiKey) {
                deny(response, 401, "API Key는 MCP 접속에만 쓸 수 있어요.", "API_KEY_NOT_ALLOWED")
                return
            }
            val context = SecurityContextHolder.createEmptyContext()
            val authorities = if (member.operator) listOf(SimpleGrantedAuthority(OPERATOR_AUTHORITY)) else emptyList()
            context.authentication = UsernamePasswordAuthenticationToken.authenticated(
                member.memberId.toString(), member.credential, authorities,
            )
            SecurityContextHolder.setContext(context)
        } else if (required) {
            deny(response, 401, "서버 인증이 필요합니다.", "UNAUTHORIZED")
            return
        }
        chain.doFilter(request, response)
    }

    private fun deny(response: HttpServletResponse, status: Int, detail: String, code: String) {
        SecurityContextHolder.clearContext()
        response.status = status
        response.contentType = "application/json"
        response.characterEncoding = "UTF-8"
        if (status == 401) response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        mapper.writeValue(response.writer, VerificationErrorResponse(detail, code))
    }
}

private data class VerificationErrorResponse(val detail: String, val code: String)
