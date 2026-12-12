package ai.storyfork.core.auth.service

import ai.storyfork.core.auth.entity.AuthApiKey
import ai.storyfork.core.auth.helper.AuthTokenHelper
import ai.storyfork.core.auth.repository.ApiKeyRepository
import ai.storyfork.core.auth.service.dto.ApiKeyCreateRequest
import java.time.Instant
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class ApiKeyServiceTest {
    private val keys = mock(ApiKeyRepository::class.java)
    private val tokens = AuthTokenHelper()
    private val service = ApiKeyService(keys, tokens)
    private val memberId = UUID.randomUUID()

    @Test
    fun `발급 응답에만 원문이 있고 DB에는 해시·prefix만 저장한다`() {
        `when`(keys.countByMemberIdAndRevokedAtIsNull(memberId)).thenReturn(0)
        `when`(keys.save(org.mockito.ArgumentMatchers.any(AuthApiKey::class.java))).thenAnswer { it.arguments[0] }

        val issued = service.issue(memberId, ApiKeyCreateRequest(" MCP "))
        assertTrue(issued.key.startsWith("sfk_"))
        assertTrue(issued.key.length >= 4 + 43)
        assertEquals(issued.key.take(8), issued.prefix)
        assertEquals("MCP", issued.name)

        val captor = ArgumentCaptor.forClass(AuthApiKey::class.java)
        verify(keys).save(captor.capture())
        val saved = captor.value
        assertEquals(tokens.hash(issued.key), saved.secretHash)
        assertFalse(saved.secretHash.contains(issued.key))
        assertEquals(issued.prefix, saved.prefix)
        assertNull(saved.revokedAt)
        assertNull(saved.lastUsedAt)
    }

    @Test
    fun `활성 키가 5개면 여섯 번째는 API_KEY_LIMIT이다`() {
        `when`(keys.countByMemberIdAndRevokedAtIsNull(memberId)).thenReturn(5)
        val failure = assertThrows(AuthException::class.java) { service.issue(memberId, ApiKeyCreateRequest("over")) }
        assertEquals(AuthException.Reason.API_KEY_LIMIT, failure.reason)
        verify(keys, never()).save(org.mockito.ArgumentMatchers.any())
    }

    @Test
    fun `목록은 원문·해시 없이 활성 키만 돌린다`() {
        val row = AuthApiKey(UUID.randomUUID(), memberId, "a", "sfk_abcd", "hash", Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-02T00:00:00Z"))
        `when`(keys.findByMemberIdAndRevokedAtIsNullOrderByCreatedAtDesc(memberId)).thenReturn(listOf(row))
        val list = service.list(memberId)
        assertEquals(1, list.size)
        assertEquals(row.id, list[0].id)
        assertEquals(row.lastUsedAt, list[0].lastUsedAt)
        assertFalse(list[0].toString().contains("hash"))
    }

    @Test
    fun `본인 활성 키만 폐기하고 남의 키·없는 키는 404다`() {
        val id = UUID.randomUUID()
        val other = UUID.randomUUID()
        val row = AuthApiKey(id, memberId, "a", "sfk_abcd", "hash", Instant.now())
        `when`(keys.findByIdAndMemberId(id, memberId)).thenReturn(row)
        `when`(keys.findByIdAndMemberId(id, other)).thenReturn(null)
        `when`(keys.findByIdAndMemberId(UUID.randomUUID(), memberId)).thenReturn(null)

        service.revoke(memberId, id)
        assertTrue(row.revokedAt != null)

        assertEquals(AuthException.Reason.NOT_FOUND, assertThrows(AuthException::class.java) { service.revoke(other, id) }.reason)
        assertEquals(AuthException.Reason.NOT_FOUND, assertThrows(AuthException::class.java) {
            service.revoke(memberId, UUID.randomUUID())
        }.reason)
    }

    @Test
    fun `이미 폐기된 키를 다시 폐기하면 404다`() {
        val id = UUID.randomUUID()
        val row = AuthApiKey(id, memberId, "a", "sfk_abcd", "hash", Instant.now(), revokedAt = Instant.now())
        `when`(keys.findByIdAndMemberId(id, memberId)).thenReturn(row)
        assertEquals(AuthException.Reason.NOT_FOUND, assertThrows(AuthException::class.java) { service.revoke(memberId, id) }.reason)
    }
}
