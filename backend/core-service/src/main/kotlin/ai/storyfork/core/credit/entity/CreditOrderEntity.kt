package ai.storyfork.core.credit.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/** 모의 결제(또는 이후 구독) 주문 한 건. status는 MVP에서 paid만 쓴다. */
@Entity
@Table(name = "credit_order")
class CreditOrderEntity(
    @Id val id: UUID,
    @Column(name = "member_id", nullable = false) val memberId: UUID,
    @Column(name = "product_code", nullable = false, length = 40) val productCode: String,
    @Column(name = "price_krw", nullable = false) val priceKrw: Int,
    @Column(nullable = false) val credits: Int,
    @Column(nullable = false, length = 20) val status: String,
    @Column(name = "order_key", nullable = false, length = 80) val orderKey: String,
    @Column(name = "created_at", nullable = false) val createdAt: Instant,
)
