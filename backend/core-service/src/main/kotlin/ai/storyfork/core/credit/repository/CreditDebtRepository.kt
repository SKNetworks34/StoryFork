package ai.storyfork.core.credit.repository

import ai.storyfork.core.credit.entity.CreditDebtEntity
import jakarta.persistence.LockModeType
import java.math.BigDecimal
import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface CreditDebtRepository : JpaRepository<CreditDebtEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from CreditDebtEntity d where d.memberId = :memberId")
    fun lock(memberId: UUID): CreditDebtEntity?

    /** 부채 행이 없으면 넣고, 있으면 금액만 더한다(동시 첫 INSERT PK 충돌 방지). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        value = "insert into credit_debt(member_id, amount) values (:memberId, :amount) on conflict (member_id) do update set amount = credit_debt.amount + excluded.amount",
        nativeQuery = true,
    )
    fun add(memberId: UUID, amount: BigDecimal)
}
