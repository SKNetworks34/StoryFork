package ai.storyfork.core.credit.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.util.UUID

/** 회원의 미납 크레딧(DEC-70). 지급분과 달리 만료되지 않으며, 새 지급으로만 갚는다. */
@Entity
@Table(name = "credit_debt")
class CreditDebtEntity(
    @Id @Column(name = "member_id") val memberId: UUID,
    @Column(nullable = false) var amount: BigDecimal,
)
