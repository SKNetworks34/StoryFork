package ai.storyfork.world

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.HttpWorkAccessClient
import ai.storyfork.world.client.WorkLinkClient
import ai.storyfork.world.service.SampleWorldLinker
import ai.storyfork.world.service.SampleWorldSeeder
import ai.storyfork.world.service.WorldStudioService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule

/**
 * Content world-port 예약 목록 → World SampleWorldSeeder.ensureSampleReservation.
 * 예약 GET 실패는 빈 집합으로 넘어가 ensure를 건너뛴다(다음 기동까지 재시도 없음 — 장르·확장 시더와 같은 수준).
 */
class SampleWorldReservationIntegrationTest {
    private val mapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
    private val token = "world-service-test-token-at-least-32-chars"

    private fun access(baseUrl: String) = HttpWorkAccessClient(
        RestClient.builder().baseUrl(baseUrl).defaultHeader("X-World-Service-Token", token).build(),
    )

    @Test fun `Content reservation list drives ensureSampleReservation for reserved worlds only`() {
        ContentWorldPortFixture(token = token).use { content ->
            val sample = SampleWorldSeeder(
                mock(WorldStudioService::class.java), mock(WorkLinkClient::class.java),
                mock(ai.storyfork.world.client.WorkAccessClient::class.java),
                mock(SampleWorldLinker::class.java), mapper, true,
            ).load().first()
            content.sampleReservationsJson =
                """[{"worldId":"${sample.worldId}","workId":"${sample.workId}","ownerId":"${sample.ownerId}"}]"""

            val studio = mock(WorldStudioService::class.java)
            val links = mock(WorkLinkClient::class.java)
            `when`(links.linkedWorldId(anyString(), anyString())).thenThrow(ContentFailure(404, "없음"))
            `when`(studio.resumeSample(any(), anyString())).thenReturn(null)

            SampleWorldSeeder(studio, links, access(content.baseUrl), mock(SampleWorldLinker::class.java), mapper, true).seed()

            verify(studio).ensureSampleReservation(any(), anyString())
            assertEquals(listOf(sample.worldId), access(content.baseUrl).sampleWorldReservations().map { it.worldId })
        }
    }

    @Test fun `reservation fetch failure skips ensure until the next process start`() {
        ContentWorldPortFixture(token = token, sampleReservationsJson = null).use { content ->
            val studio = mock(WorldStudioService::class.java)
            val links = mock(WorkLinkClient::class.java)
            `when`(links.linkedWorldId(anyString(), anyString())).thenThrow(ContentFailure(404, "없음"))
            `when`(studio.resumeSample(any(), anyString())).thenReturn(null)

            SampleWorldSeeder(studio, links, access(content.baseUrl), mock(SampleWorldLinker::class.java), mapper, true).seed()

            verify(studio, never()).ensureSampleReservation(any(), anyString())
        }
    }
}
