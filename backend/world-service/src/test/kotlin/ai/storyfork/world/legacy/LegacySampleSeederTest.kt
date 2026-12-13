package ai.storyfork.world.legacy

import ai.storyfork.world.client.dto.SampleWorldReservation
import ai.storyfork.world.client.WorkAccessClient
import ai.storyfork.world.legacy.service.LegacySampleSeeder
import javax.sql.DataSource
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`

/** N8: Content가 샘플을 예약했을 때만 옛 설정집 샘플을 넣는다. 예약을 읽지 못하면 다음 기동까지 건너뛴다(적용됨으로 굳지 않는다). */
class LegacySampleSeederTest {
    private val access = mock(WorkAccessClient::class.java)
    private val source = mock(DataSource::class.java)

    @Test fun `no Content reservation means no legacy sample`() {
        `when`(access.sampleWorldReservations()).thenReturn(emptyList())
        LegacySampleSeeder(access, source).seed()
        verifyNoInteractions(source)
    }

    @Test fun `an unreachable Content skips the seed without failing startup`() {
        `when`(access.sampleWorldReservations()).thenThrow(IllegalStateException("content down"))
        LegacySampleSeeder(access, source).seed()
        verifyNoInteractions(source)
    }

    @Test fun `a reserved sample runs the seed script`() {
        `when`(access.sampleWorldReservations()).thenReturn(listOf(SampleWorldReservation(java.util.UUID.randomUUID(), "work", "owner")))
        LegacySampleSeeder(access, source).seed()
        verify(source).connection
    }
}
