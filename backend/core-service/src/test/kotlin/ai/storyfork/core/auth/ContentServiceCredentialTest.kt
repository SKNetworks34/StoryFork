package ai.storyfork.core.auth

import ai.storyfork.core.auth.entity.AuthMember
import ai.storyfork.core.auth.helper.AuthTokenHelper
import ai.storyfork.core.auth.repository.ApiKeyRepository
import ai.storyfork.core.auth.repository.MemberRepository
import ai.storyfork.core.auth.service.AuthException
import ai.storyfork.core.auth.service.AuthVerificationService
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.security.oauth2.jwt.JwtDecoder

class ContentServiceCredentialTest {
    private val members = mock(MemberRepository::class.java)
    private val apiKeys = mock(ApiKeyRepository::class.java)
    private val tokens = AuthTokenHelper()
    private val jwtDecoder = mock(JwtDecoder::class.java)
    private val content = "test-only-service-credential-32-bytes"
    private val operations = "test-only-operations-credential-32-bytes"
    private val world = "test-only-world-service-credential-32b"
    private val ai = "test-only-ai-service-credential-32-byte"
    private fun svc(c: String = "", o: String = "", w: String = "", a: String = "") =
        AuthVerificationService(members, apiKeys, tokens, jwtDecoder, c, o, w, a)

    @Test fun `empty configuration missing header wrong service token and user bearer never authenticate a service`() {
        assertFalse(svc().isTrusted(content, content))
        assertFalse(svc("short", "short", "short").isTrusted("short", "short"))
        assertFalse(svc("short", "short", "short").isWorld("short"))
        val service = svc(content, operations, world)
        for (input in listOf(null, "", "wrong", "Bearer $content")) {
            assertFalse(service.isTrusted(input, null))
            assertFalse(service.isTrusted(null, input))
            assertFalse(service.isOperations(input))
            assertFalse(service.isWorld(input))
        }
        assertTrue(service.isTrusted(content, null))
        assertTrue(service.isTrusted("wrong", operations))
        assertTrue(service.isOperations(operations))
        assertTrue(service.isWorld(world))
        // Content credential is limited to verify; operations-only APIs never accept it.
        assertFalse(service.isOperations(content))
        assertFalse(service.isTrusted(operations, content))
        assertFalse(service.isWorld(content))
        assertFalse(service.isOperations(world))
        // 비어 있거나 32자 미만 WORLD_SERVICE_TOKEN은 거절한다.
        assertFalse(svc(content, operations, "").isWorld(world))
        assertFalse(svc(content, operations, "too-short-world-token").isWorld("too-short-world-token"))
    }

    @Test fun `the AI credential is its own and never passes as another service`() {
        val service = svc(content, operations, world, ai)
        assertTrue(service.isAi(ai))
        for (input in listOf(null, "", "wrong", "Bearer $ai", content, operations, world)) assertFalse(service.isAi(input))
        assertFalse(service.isTrusted(ai, ai))
        assertFalse(service.isOperations(ai))
        assertFalse(service.isWorld(ai))
        // 비어 있거나 32자 미만 AI_SERVICE_TOKEN은 거절한다.
        assertFalse(svc(content, operations, world).isAi(""))
        assertFalse(svc(a = "too-short-ai-token").isAi("too-short-ai-token"))
    }

    @Test fun `only an existing unrestricted member with a canonical UUID subject is verified with its role`() {
        val service = svc()
        val admin = AuthMember(UUID.randomUUID(), "admin@example.test", "hash", "admin", operator = true)
        `when`(members.findById(admin.id)).thenReturn(Optional.of(admin))
        val verified = service.verify(admin.id.toString())
        assertEquals(admin.id, verified.memberId)
        assertTrue(verified.operator)
        assertEquals("session", verified.credential)
        for (value in listOf(null, "forged-owner", "1-1-1-1-1", "", UUID.randomUUID().toString())) {
            assertEquals(AuthException.Reason.UNAUTHENTICATED, assertThrows(AuthException::class.java) { service.verify(value) }.reason)
        }
        admin.restricted = true
        // 제한 회원은 유효한 세션이 없는 것으로 보아 401: Content가 403을 서비스 자격 오류(502)로 바꾸지 않게 한다.
        assertEquals(AuthException.Reason.UNAUTHENTICATED, assertThrows(AuthException::class.java) { service.verify(admin.id.toString()) }.reason)
    }
}
