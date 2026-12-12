package ai.storyfork.core.plan.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/** 회원 현재 요금제 한 줄. 만료 뒤 조회는 free로 본다. */
@Entity
@Table(name = "member_plan")
class MemberPlanEntity(
    @Id @Column(name = "member_id") val memberId: UUID,
    @Column(nullable = false, length = 20) var plan: String,
    @Column(name = "started_at", nullable = false) var startedAt: Instant,
    @Column(name = "expires_at", nullable = false) var expiresAt: Instant,
)
