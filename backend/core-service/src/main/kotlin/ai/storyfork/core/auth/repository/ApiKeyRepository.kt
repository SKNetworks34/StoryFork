package ai.storyfork.core.auth.repository

import ai.storyfork.core.auth.entity.AuthApiKey
import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository

interface ApiKeyRepository : JpaRepository<AuthApiKey, UUID> {
    fun findBySecretHashAndRevokedAtIsNull(secretHash: String): AuthApiKey?
    fun findByMemberIdAndRevokedAtIsNullOrderByCreatedAtDesc(memberId: UUID): List<AuthApiKey>
    fun countByMemberIdAndRevokedAtIsNull(memberId: UUID): Long
    fun findByIdAndMemberId(id: UUID, memberId: UUID): AuthApiKey?
}
