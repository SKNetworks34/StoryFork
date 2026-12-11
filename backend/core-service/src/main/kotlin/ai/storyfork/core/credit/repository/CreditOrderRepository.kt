package ai.storyfork.core.credit.repository

import ai.storyfork.core.credit.entity.CreditOrderEntity
import java.util.Optional
import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository

interface CreditOrderRepository : JpaRepository<CreditOrderEntity, UUID> {
    fun findByMemberIdAndOrderKey(memberId: UUID, orderKey: String): Optional<CreditOrderEntity>
    fun findByMemberIdOrderByCreatedAtDesc(memberId: UUID): List<CreditOrderEntity>
}
