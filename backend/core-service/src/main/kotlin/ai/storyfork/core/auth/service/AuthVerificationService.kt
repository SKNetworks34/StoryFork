package ai.storyfork.core.auth.service

import ai.storyfork.core.auth.helper.AuthTokenHelper
import ai.storyfork.core.auth.repository.ApiKeyRepository
import ai.storyfork.core.auth.repository.MemberRepository
import ai.storyfork.core.auth.service.dto.VerifiedMemberResponse
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** JWT 서명·만료는 디코더가 확인하고, API Key는 해시 조회로 회원 상태를 확인한다. */
@Service
class AuthVerificationService(
    private val members: MemberRepository,
    private val apiKeys: ApiKeyRepository,
    private val tokens: AuthTokenHelper,
    private val jwtDecoder: JwtDecoder,
    @Value("\${CONTENT_CORE_AUTH_TOKEN:}") private val contentToken: String,
    @Value("\${OPERATIONS_SERVICE_TOKEN:}") private val operationsToken: String,
    @Value("\${WORLD_SERVICE_TOKEN:}") private val worldToken: String,
    @Value("\${AI_SERVICE_TOKEN:}") private val aiToken: String,
) {
    /** verify 호출 자격: Content 또는 운영 서비스 토큰 중 하나. */
    fun isTrusted(content: String?, operations: String?): Boolean = matches(contentToken, content) || isOperations(operations)

    /** 운영 전용 API 호출 자격: 운영 서비스 토큰만. */
    fun isOperations(candidate: String?): Boolean = matches(operationsToken, candidate)

    /** World → Core verify·닉네임 전용 자격. 크레딧·운영 경로에는 쓰지 않는다. */
    fun isWorld(candidate: String?): Boolean = matches(worldToken, candidate)

    /** AI → Core verify와 크레딧 예약·정산·해제 전용 자격(집필 채팅 SSE, DEC-73). */
    fun isAi(candidate: String?): Boolean = matches(aiToken, candidate)

    private fun matches(expected: String, candidate: String?): Boolean = expected.length >= 32 && candidate != null &&
        MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), candidate.toByteArray(Charsets.UTF_8))

    /** Authorization Bearer가 `sfk_`면 API Key, 아니면 JWT 세션이다. */
    @Transactional
    fun verifyAuthorization(authorization: String?): VerifiedMemberResponse {
        val token = bearer(authorization) ?: throw AuthException(AuthException.Reason.UNAUTHENTICATED)
        if (token.startsWith("sfk_")) return verifyApiKey(token)
        return try {
            verify(jwtDecoder.decode(token).subject)
        } catch (_: JwtException) {
            throw AuthException(AuthException.Reason.UNAUTHENTICATED)
        }
    }

    fun verify(subject: String?): VerifiedMemberResponse {
        val id = try { UUID.fromString(subject.orEmpty()) } catch (_: IllegalArgumentException) {
            throw AuthException(AuthException.Reason.UNAUTHENTICATED)
        }
        if (id.toString() != subject) throw AuthException(AuthException.Reason.UNAUTHENTICATED)
        val member = members.findById(id).orElseThrow { AuthException(AuthException.Reason.UNAUTHENTICATED) }
        // 제한 회원(탈퇴 완료·정지 포함)은 유효한 세션이 없는 것으로 본다(401).
        if (member.restricted) throw AuthException(AuthException.Reason.UNAUTHENTICATED)
        return VerifiedMemberResponse(id, member.operator, "session")
    }

    private fun verifyApiKey(raw: String): VerifiedMemberResponse {
        val key = apiKeys.findBySecretHashAndRevokedAtIsNull(tokens.hash(raw))
            ?: throw AuthException(AuthException.Reason.UNAUTHENTICATED)
        val member = members.findById(key.memberId).orElseThrow { AuthException(AuthException.Reason.UNAUTHENTICATED) }
        if (member.restricted) throw AuthException(AuthException.Reason.UNAUTHENTICATED)
        key.lastUsedAt = Instant.now()
        return VerifiedMemberResponse(member.id, false, "api-key")
    }

    private fun bearer(authorization: String?): String? {
        if (authorization == null || !authorization.startsWith("Bearer ", ignoreCase = true)) return null
        return authorization.substring(7).trim().takeIf { it.isNotEmpty() }
    }
}
