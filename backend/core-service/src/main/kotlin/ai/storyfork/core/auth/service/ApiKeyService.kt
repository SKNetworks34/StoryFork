package ai.storyfork.core.auth.service

import ai.storyfork.core.auth.entity.AuthApiKey
import ai.storyfork.core.auth.helper.AuthTokenHelper
import ai.storyfork.core.auth.repository.ApiKeyRepository
import ai.storyfork.core.auth.service.dto.ApiKeyCreateRequest
import ai.storyfork.core.auth.service.dto.ApiKeyIssuedResponse
import ai.storyfork.core.auth.service.dto.ApiKeyItemResponse
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 회원 본인의 MCP용 API Key 발급·목록·폐기. 원문은 발급 응답에만 실는다. */
@Service
class ApiKeyService(
    private val keys: ApiKeyRepository,
    private val tokens: AuthTokenHelper,
) {
    private val random = SecureRandom()

    @Transactional
    fun issue(memberId: UUID, request: ApiKeyCreateRequest): ApiKeyIssuedResponse {
        val name = request.name.trim()
        if (name.isEmpty() || name.length > 50) throw AuthException(AuthException.Reason.INVALID)
        // ponytail: count→insert 경합 가능, 동시 발급이 한도를 넘기면 partial unique index로.
        if (keys.countByMemberIdAndRevokedAtIsNull(memberId) >= ACTIVE_LIMIT) {
            throw AuthException(AuthException.Reason.API_KEY_LIMIT)
        }
        val raw = "sfk_" + base62(32)
        val now = Instant.now()
        val entity = AuthApiKey(
            id = UUID.randomUUID(),
            memberId = memberId,
            name = name,
            prefix = raw.take(8),
            secretHash = tokens.hash(raw),
            createdAt = now,
        )
        keys.save(entity)
        return ApiKeyIssuedResponse(entity.id, entity.name, entity.prefix, entity.createdAt, raw)
    }

    @Transactional(readOnly = true)
    fun list(memberId: UUID): List<ApiKeyItemResponse> =
        keys.findByMemberIdAndRevokedAtIsNullOrderByCreatedAtDesc(memberId).map {
            ApiKeyItemResponse(it.id, it.name, it.prefix, it.createdAt, it.lastUsedAt)
        }

    @Transactional
    fun revoke(memberId: UUID, id: UUID) {
        val key = keys.findByIdAndMemberId(id, memberId)
            ?.takeIf { it.revokedAt == null }
            ?: throw AuthException(AuthException.Reason.NOT_FOUND)
        key.revokedAt = Instant.now()
    }

    // SecureRandom base62 43자 ≈ 256비트라 충분하다.
    private fun base62(byteCount: Int): String {
        val alphabet = BASE62
        // 32바이트 ≈ 43 base62 글자.
        val length = (byteCount * 8 + 5) / 6
        return buildString(length) { repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) } }
    }

    companion object {
        const val ACTIVE_LIMIT = 5
        private const val BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    }
}
