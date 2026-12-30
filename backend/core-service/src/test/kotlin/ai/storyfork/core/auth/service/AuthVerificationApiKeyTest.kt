package ai.storyfork.core.auth.service

import ai.storyfork.core.auth.entity.AuthApiKey
import ai.storyfork.core.auth.entity.AuthMember
import ai.storyfork.core.auth.helper.AuthTokenHelper
import ai.storyfork.core.auth.repository.ApiKeyRepository
import ai.storyfork.core.auth.repository.MemberRepository
import java.time.Instant
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException

class AuthVerificationApiKeyTest {
    private val members = mock(MemberRepository::class.java)
    private val apiKeys = mock(ApiKeyRepository::class.java)
    private val tokens = AuthTokenHelper()
    private val jwtDecoder = mock(JwtDecoder::class.java)
    private val service = AuthVerificationService(members, apiKeys, tokens, jwtDecoder, "", "", "", "")

    @Test
    fun `유효한 API Key는 credential api-key와 operator false로 통과하고 last_used_at을 갱신한다`() {
        val member = AuthMember(UUID.randomUUID(), "m@example.test", "hash", "nick", operator = true)
        val raw = "sfk_" + "A".repeat(43)
        val key = AuthApiKey(UUID.randomUUID(), member.id, "mcp", raw.take(8), tokens.hash(raw), Instant.now())
        `when`(apiKeys.findBySecretHashAndRevokedAtIsNull(tokens.hash(raw))).thenReturn(key)
        `when`(members.findById(member.id)).thenReturn(Optional.of(member))

        val verified = service.verifyAuthorization("Bearer $raw")
        assertEquals(member.id, verified.memberId)
        assertFalse(verified.operator)
        assertEquals("api-key", verified.credential)
        assertTrue(key.lastUsedAt != null)
    }

    @Test
    fun `폐기된 키와 제한·탈퇴 회원 키는 401이다`() {
        val member = AuthMember(UUID.randomUUID(), "m@example.test", "hash", "nick")
        val raw = "sfk_" + "B".repeat(43)
        `when`(apiKeys.findBySecretHashAndRevokedAtIsNull(tokens.hash(raw))).thenReturn(null)
        assertEquals(AuthException.Reason.UNAUTHENTICATED,
            assertThrows(AuthException::class.java) { service.verifyAuthorization("Bearer $raw") }.reason)

        val active = AuthApiKey(UUID.randomUUID(), member.id, "mcp", raw.take(8), tokens.hash(raw), Instant.now())
        `when`(apiKeys.findBySecretHashAndRevokedAtIsNull(tokens.hash(raw))).thenReturn(active)
        member.restricted = true
        `when`(members.findById(member.id)).thenReturn(Optional.of(member))
        assertEquals(AuthException.Reason.UNAUTHENTICATED,
            assertThrows(AuthException::class.java) { service.verifyAuthorization("Bearer $raw") }.reason)
    }

    @Test
    fun `JWT 경로는 credential session을 실어 기존처럼 회원 UUID와 operator를 돌린다`() {
        val member = AuthMember(UUID.randomUUID(), "m@example.test", "hash", "nick", operator = true)
        val jwt = Jwt.withTokenValue("t").header("alg", "none").subject(member.id.toString()).build()
        `when`(jwtDecoder.decode("access-token")).thenReturn(jwt)
        `when`(members.findById(member.id)).thenReturn(Optional.of(member))

        val verified = service.verifyAuthorization("Bearer access-token")
        assertEquals(member.id, verified.memberId)
        assertTrue(verified.operator)
        assertEquals("session", verified.credential)
    }

    @Test
    fun `깨진 JWT는 401이고 sfk가 아닌 Bearer만 디코더로 보낸다`() {
        `when`(jwtDecoder.decode("not-a-jwt")).thenThrow(JwtException("bad"))
        assertEquals(AuthException.Reason.UNAUTHENTICATED,
            assertThrows(AuthException::class.java) { service.verifyAuthorization("Bearer not-a-jwt") }.reason)
    }
}
