package ai.storyfork.core.credit

import ai.storyfork.core.credit.domain.CreditKind
import ai.storyfork.core.credit.domain.InsufficientCreditException
import ai.storyfork.core.credit.entity.CreditDebtEntity
import ai.storyfork.core.credit.entity.CreditGrantEntity
import ai.storyfork.core.credit.entity.CreditLedgerEntryEntity
import ai.storyfork.core.credit.entity.CreditReservationEntity
import ai.storyfork.core.credit.entity.CreditReservationLineEntity
import ai.storyfork.core.credit.repository.CreditDebtRepository
import ai.storyfork.core.credit.repository.CreditGrantRepository
import ai.storyfork.core.credit.repository.CreditLedgerEntryRepository
import ai.storyfork.core.credit.repository.CreditReservationLineRepository
import ai.storyfork.core.credit.repository.CreditReservationRepository
import ai.storyfork.core.credit.service.CreditReservationService
import ai.storyfork.core.credit.service.CreditService
import java.math.BigDecimal
import java.time.Instant
import java.util.Optional
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.ArgumentMatchers.anyIterable
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/**
 * AI 사용 후 차감·회원별 부채(#68). 잔액이 상한보다 적어도 예약은 되고, 실사용이 예약분을 넘으면
 * credit_debt에 쌓이며, 0 이하면 다음 예약을 거절한다. 새 지급은 부채를 먼저 갚는다.
 */
class CreditPostpaidTest {
    private val me = UUID.randomUUID()
    private val now = Instant.parse("2026-11-10T01:00:00Z")
    private val grants = mock(CreditGrantRepository::class.java)
    private val ledger = mock(CreditLedgerEntryRepository::class.java)
    private val reservations = mock(CreditReservationRepository::class.java)
    private val lines = mock(CreditReservationLineRepository::class.java)
    private val debts = mock(CreditDebtRepository::class.java)
    private val credits = CreditService(grants, ledger, lines, reservations, debts, BigDecimal.ZERO)
    private val service = CreditReservationService(grants, ledger, reservations, lines, credits)

    private val ledgerRows = mutableListOf<CreditLedgerEntryEntity>()
    private val lineRows = mutableListOf<CreditReservationLineEntity>()
    private var debtAmount: BigDecimal = BigDecimal.ZERO

    private fun anyId(): UUID = ArgumentMatchers.any(UUID::class.java) ?: me
    private fun anyIds(): Collection<UUID> = ArgumentMatchers.anyCollection() ?: emptyList()
    private fun anyReservation(): CreditReservationEntity =
        ArgumentMatchers.any(CreditReservationEntity::class.java)
            ?: CreditReservationEntity(me, me, "x", BigDecimal.ONE, reservedAt = now)
    private fun anyLedger(): CreditLedgerEntryEntity =
        ArgumentMatchers.any(CreditLedgerEntryEntity::class.java)
            ?: CreditLedgerEntryEntity(me, me, "spend", BigDecimal.ONE, "x", now)
    private fun anyDebt(): CreditDebtEntity =
        ArgumentMatchers.any(CreditDebtEntity::class.java) ?: CreditDebtEntity(me, BigDecimal.ONE)
    private fun anyGrant(): CreditGrantEntity =
        ArgumentMatchers.any(CreditGrantEntity::class.java) ?: grant("1")
    private fun anyAmount(): BigDecimal =
        ArgumentMatchers.any(BigDecimal::class.java) ?: BigDecimal.ZERO

    init {
        `when`(ledger.save(anyLedger())).thenAnswer {
            it.getArgument<CreditLedgerEntryEntity>(0).also { row -> ledgerRows += row }
        }
        `when`(ledger.saveAll(anyIterable<CreditLedgerEntryEntity>())).thenAnswer { call ->
            call.getArgument<Iterable<CreditLedgerEntryEntity>>(0).also { ledgerRows += it.toList() }
        }
        `when`(lines.saveAll(anyIterable<CreditReservationLineEntity>())).thenAnswer { call ->
            call.getArgument<Iterable<CreditReservationLineEntity>>(0).also { lineRows += it.toList() }
        }
        `when`(ledger.usedByGrant(anyIds())).thenAnswer { call ->
            val ids = call.getArgument<Collection<UUID>>(0).toSet()
            ledgerRows.filter { it.grantId in ids }.groupBy { it.grantId }
                .map { (id, rows) -> arrayOf<Any>(id, rows.sumOf { it.amount }) }
        }
        `when`(lines.heldByGrant(anyIds())).thenAnswer { call ->
            val ids = call.getArgument<Collection<UUID>>(0).toSet()
            lineRows.filter { it.grantId in ids }.groupBy { it.grantId }
                .map { (id, rows) -> arrayOf<Any>(id, rows.sumOf { it.amount }) }
        }
        `when`(lines.findByReservationId(anyId())).thenAnswer { call ->
            val id = call.getArgument<UUID>(0)
            lineRows.filter { it.reservationId == id }
        }
        `when`(lines.deleteByReservationId(anyId())).thenAnswer { call ->
            val id = call.getArgument<UUID>(0)
            val before = lineRows.size
            lineRows.removeAll { it.reservationId == id }
            before - lineRows.size
        }
        `when`(debts.findById(me)).thenAnswer {
            if (debtAmount.signum() > 0) Optional.of(CreditDebtEntity(me, debtAmount)) else Optional.empty()
        }
        `when`(debts.lock(me)).thenAnswer {
            if (debtAmount.signum() > 0) CreditDebtEntity(me, debtAmount) else null
        }
        `when`(debts.save(anyDebt())).thenAnswer { call ->
            call.getArgument<CreditDebtEntity>(0).also { debtAmount = it.amount }
        }
        doAnswer { call ->
            debtAmount += call.getArgument<BigDecimal>(1)
            null
        }.`when`(debts).add(anyId(), anyAmount())
        `when`(debts.delete(anyDebt())).thenAnswer {
            debtAmount = BigDecimal.ZERO
            null
        }
        `when`(grants.save(anyGrant())).thenAnswer { it.arguments[0] }
    }

    private fun grant(amount: String, expiresAt: Instant = Instant.parse("2026-12-31T00:00:00Z")) =
        CreditGrantEntity(UUID.randomUUID(), me, "event", BigDecimal(amount), now.minusSeconds(60), expiresAt)

    private fun same(expected: String, actual: BigDecimal) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected but was $actual")

    @Test
    fun `reserve succeeds with less than the cap when some balance remains`() {
        val g = grant("10")
        `when`(grants.lockActive(me, now)).thenReturn(listOf(g))
        `when`(reservations.findByOperationKey("job-partial")).thenReturn(null)
        `when`(ledger.findByOperationKey("job-partial")).thenReturn(emptyList())
        `when`(reservations.save(anyReservation())).thenAnswer { it.arguments[0] }

        val reserved = service.reserve(me, BigDecimal("50"), "job-partial", now)

        assertEquals("RESERVED", reserved.status)
        same("50", reserved.reservedAmount)
        assertEquals(listOf(g.id), lineRows.map { it.grantId })
        same("10", lineRows.single().amount)
    }

    @Test
    fun `settle above held balance adds member debt without negative grant remaining`() {
        val g = grant("10")
        val reservation = CreditReservationEntity(UUID.randomUUID(), me, "job-debt", BigDecimal("50"), reservedAt = now)
        lineRows += CreditReservationLineEntity(UUID.randomUUID(), reservation.id, g.id, BigDecimal("10"))
        `when`(reservations.lockByOperationKey("job-debt")).thenReturn(reservation)
        `when`(grants.lockByIds(anyIds())).thenReturn(listOf(g))
        `when`(grants.findActive(me, now)).thenReturn(listOf(g))

        service.settle(me, "job-debt", BigDecimal("30"), now)

        assertEquals("SETTLED", reservation.status)
        same("30", requireNotNull(reservation.settledAmount))
        same("10", ledgerRows.single().amount)
        same("20", debtAmount)
        same("-20", credits.balance(me, now).total)
        assertTrue(credits.balance(me, now).items.none { it.remaining.signum() < 0 })
        assertTrue(lineRows.isEmpty())
    }

    @Test
    fun `partial reserve settle does not double-charge grant remaining via ledger excess`() {
        // 지급 100·부채 20, 예약 라인 50만 잡힌 뒤 실사용 60 → 잔액 20·지급 잔여 50·내역 60(이중 차감 없음)
        val g = grant("100")
        debtAmount = BigDecimal("20")
        val reservation = CreditReservationEntity(UUID.randomUUID(), me, "job-partial-settle", BigDecimal("100"), reservedAt = now)
        lineRows += CreditReservationLineEntity(UUID.randomUUID(), reservation.id, g.id, BigDecimal("50"))
        `when`(reservations.lockByOperationKey("job-partial-settle")).thenReturn(reservation)
        `when`(reservations.findByOperationKey("job-partial-settle")).thenReturn(reservation)
        `when`(grants.lockByIds(anyIds())).thenReturn(listOf(g))
        `when`(grants.findActive(me, now)).thenReturn(listOf(g))
        `when`(grants.history(me)).thenReturn(listOf(g))
        `when`(ledger.history(me)).thenAnswer { ledgerRows.toList() }

        service.settle(me, "job-partial-settle", BigDecimal("60"), now)

        same("50", ledgerRows.single().amount)
        same("30", debtAmount)
        same("20", credits.balance(me, now).total)
        same("50", credits.balance(me, now).items.single().remaining)
        same("60", credits.history(me).items.single { it.type == "spend" }.amount)
    }

    @Test
    fun `addDebt upserts by member so a missing row is not inserted twice`() {
        credits.addDebt(me, BigDecimal("7"))
        verify(debts).add(me, BigDecimal("7"))
        verify(debts, never()).save(anyDebt())
        same("7", debtAmount)
    }

    @Test
    fun `settle usage history amount is reserved plus excess without double-counting balance`() {
        val g = grant("10")
        val reservation = CreditReservationEntity(UUID.randomUUID(), me, "job-hist", BigDecimal("50"), reservedAt = now)
        lineRows += CreditReservationLineEntity(UUID.randomUUID(), reservation.id, g.id, BigDecimal("10"))
        `when`(reservations.lockByOperationKey("job-hist")).thenReturn(reservation)
        `when`(reservations.findByOperationKey("job-hist")).thenReturn(reservation)
        `when`(grants.lockByIds(anyIds())).thenReturn(listOf(g))
        `when`(grants.findActive(me, now)).thenReturn(listOf(g))
        `when`(grants.history(me)).thenReturn(listOf(g))
        `when`(ledger.history(me)).thenAnswer { ledgerRows.toList() }

        service.settle(me, "job-hist", BigDecimal("40"), now)

        same("10", ledgerRows.single().amount)
        val use = credits.history(me).items.single { it.type == "spend" }
        same("40", use.amount)
        same("30", debtAmount)
        same("-30", credits.balance(me, now).total)
    }

    /**
     * E2E: writing-chat 실사용 > 예약분일 때 history 금액이 settledAmount여야 한다.
     * debts.add는 clearAutomatically=true라, 부채를 쓰기 전에 예약을 SETTLED로 두지 않으면
     * DB의 settledAmount가 null로 남고 history가 원장 take만 보여 예약분만 나온다.
     */
    @Test
    fun `writing-chat excess settle keeps settledAmount before debt clear so history shows full usage`() {
        val key = "writing-chat:${UUID.randomUUID()}"
        val g = CreditGrantEntity(UUID.randomUUID(), me, "purchase", BigDecimal("4.986"), now.minusSeconds(60), Instant.parse("9999-12-31T00:00:00Z"))
        val reservation = CreditReservationEntity(UUID.randomUUID(), me, key, BigDecimal("50"), reservedAt = now)
        lineRows += CreditReservationLineEntity(UUID.randomUUID(), reservation.id, g.id, BigDecimal("4.986"))
        `when`(reservations.lockByOperationKey(key)).thenReturn(reservation)
        `when`(reservations.findByOperationKey(key)).thenAnswer {
            // clear 이후 DB처럼: SETTLED가 아니면 settledAmount 없는 예약만 보인다.
            if (reservation.status == CreditReservationEntity.SETTLED) reservation
            else CreditReservationEntity(reservation.id, me, key, reservation.amount, status = CreditReservationEntity.RESERVED, reservedAt = now)
        }
        `when`(grants.lockByIds(anyIds())).thenReturn(listOf(g))
        `when`(grants.findActive(me, now)).thenReturn(listOf(g))
        `when`(grants.history(me)).thenReturn(listOf(g))
        `when`(ledger.history(me)).thenAnswer { ledgerRows.toList() }
        doAnswer { call ->
            assertEquals(CreditReservationEntity.SETTLED, reservation.status, "addDebt clears PC; settle fields must be set first")
            same("17.84", requireNotNull(reservation.settledAmount))
            debtAmount += call.getArgument<BigDecimal>(1)
            null
        }.`when`(debts).add(anyId(), anyAmount())

        service.settle(me, key, BigDecimal("17.84"), now)

        same("4.986", ledgerRows.single().amount)
        val use = credits.history(me).items.single { it.type == "spend" }
        same("17.84", use.amount)
        assertEquals(listOf("purchase" to "4.986"), use.sources.map { it.kind to it.amount.stripTrailingZeros().toPlainString() })
        same("12.854", debtAmount)
    }

    @Test
    fun `requireOperationKey rejects debt-settle caller keys`() {
        assertThrows(IllegalArgumentException::class.java) {
            CreditService.requireOperationKey("debt-settle:${UUID.randomUUID()}")
        }
    }

    @Test
    fun `reserve is rejected when net balance is zero or negative`() {
        val g = grant("10")
        ledgerRows += CreditLedgerEntryEntity(UUID.randomUUID(), g.id, "spend", BigDecimal("10"), "prior", now.minusSeconds(1))
        `when`(grants.lockActive(me, now)).thenReturn(listOf(g))
        `when`(reservations.findByOperationKey("job-empty")).thenReturn(null)
        `when`(reservations.findByOperationKey("job-neg")).thenReturn(null)

        assertThrows(InsufficientCreditException::class.java) { service.reserve(me, BigDecimal("50"), "job-empty", now) }
        verify(reservations, never()).save(anyReservation())

        debtAmount = BigDecimal("20")
        ledgerRows.clear()
        `when`(grants.lockActive(me, now)).thenReturn(listOf(grant("10")))
        assertThrows(InsufficientCreditException::class.java) { service.reserve(me, BigDecimal("1"), "job-neg", now) }
    }

    @Test
    fun `debt of 20 plus a grant of 10 leaves balance -10 and blocks reserve`() {
        debtAmount = BigDecimal("20")
        var saved: CreditGrantEntity? = null
        `when`(grants.save(anyGrant())).thenAnswer { it.getArgument<CreditGrantEntity>(0).also { g -> saved = g } }
        `when`(grants.findActive(me, now)).thenAnswer { listOfNotNull(saved) }
        `when`(grants.lockActive(me, now)).thenAnswer { listOfNotNull(saved) }
        `when`(reservations.findByOperationKey("job-blocked")).thenReturn(null)

        credits.grant(me, CreditKind.PURCHASE, BigDecimal("10"), now)

        same("10", debtAmount)
        same("-10", credits.balance(me, now).total)
        assertThrows(InsufficientCreditException::class.java) { service.reserve(me, BigDecimal("1"), "job-blocked", now) }
    }

    @Test
    fun `debt of 5 plus a grant of 100 leaves balance 95 and records repayment spend`() {
        debtAmount = BigDecimal("5")
        var saved: CreditGrantEntity? = null
        `when`(grants.save(anyGrant())).thenAnswer { it.getArgument<CreditGrantEntity>(0).also { g -> saved = g } }
        `when`(grants.findActive(me, now)).thenAnswer { listOfNotNull(saved) }

        val grantId = credits.grant(me, CreditKind.PURCHASE, BigDecimal("100"), now)

        same("0", debtAmount)
        val repay = ledgerRows.single { it.operationKey.startsWith("debt-settle:") }
        same("5", repay.amount)
        assertEquals(grantId, repay.grantId)
        same("95", credits.balance(me, now).total)
    }

    @Test
    fun `debt remains after active grants expire`() {
        debtAmount = BigDecimal("20")
        `when`(grants.findActive(me, now)).thenReturn(emptyList())

        same("-20", credits.balance(me, now).total)
        assertTrue(credits.balance(me, now).items.isEmpty())
    }

    @Test
    fun `revoke is rejected when net balance including debt is insufficient`() {
        debtAmount = BigDecimal("5")
        val g = grant("10")
        `when`(grants.lockActive(me, now)).thenReturn(listOf(g))

        assertThrows(InsufficientCreditException::class.java) { credits.revoke(me, BigDecimal("10"), now) }
        assertTrue(ledgerRows.none { it.kind == "revoke" })
    }
}
