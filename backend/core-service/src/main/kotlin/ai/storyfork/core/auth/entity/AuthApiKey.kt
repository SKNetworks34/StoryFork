package ai.storyfork.core.auth.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/** MCP 접속용 API Key. 원문은 저장하지 않고 secret_hash만 둔다. */
@Entity
@Table(name = "api_key")
class AuthApiKey(
    @Id val id: UUID,
    @Column(name = "member_id", nullable = false) val memberId: UUID,
    @Column(nullable = false, length = 50) val name: String,
    @Column(nullable = false, length = 8) val prefix: String,
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "secret_hash", nullable = false, length = 64, unique = true) val secretHash: String,
    @Column(name = "created_at", nullable = false, updatable = false) val createdAt: Instant,
    @Column(name = "last_used_at") var lastUsedAt: Instant? = null,
    @Column(name = "revoked_at") var revokedAt: Instant? = null,
)
