package ai.storyfork.world

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.HttpWorkAccessClient
import ai.storyfork.world.client.WorkAccessClient
import ai.storyfork.world.client.WorkLinkClient
import ai.storyfork.world.service.SampleWorldLinker
import ai.storyfork.world.service.SampleWorldSeeder
import ai.storyfork.world.service.WorldStudioService
import ai.storyfork.world.service.loadSampleWorlds
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule

/**
 * Content world-port 예약 목록 → World SampleWorldSeeder.ensureSampleReservation.
 * 예약 GET 실패는 빈 집합으로 넘어가 ensure를 건너뛴다(다음 기동까지 재시도 없음).
 */
class SampleWorldReservationIntegrationTest {
    private val mapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
    private val token = "world-service-test-token-at-least-32-chars"

    private fun access(baseUrl: String) = HttpWorkAccessClient(
        RestClient.builder().baseUrl(baseUrl).defaultHeader("X-World-Service-Token", token).build(),
    )

    @Test fun `Content reservation list drives ensureSampleReservation for reserved worlds only`() {
        val manifest = loadSampleWorlds(mapper)
        val sample = manifest.worlds.first()
        ContentWorldPortFixture(token = token).use { content ->
            content.sampleReservationsJson =
                """[{"worldId":"${sample.worldId}","workId":"${sample.workId}","ownerId":"${sample.ownerId}"}]"""
            val http = access(content.baseUrl)
            assertEquals(listOf(sample.worldId), http.sampleWorldReservations().map { it.worldId })

            val studio = mock(WorldStudioService::class.java)
            val links = mock(WorkLinkClient::class.java)
            for (world in manifest.worlds) {
                `when`(links.linkedWorldId(world.workId, world.ownerId)).thenThrow(ContentFailure(404, "없음"))
                `when`(studio.resumeSample(world, manifest.inputHash)).thenReturn(null)
            }
            SampleWorldSeeder(studio, links, http, mock(SampleWorldLinker::class.java), mapper, true).seed()
            verify(studio, times(1)).ensureSampleReservation(sample, manifest.inputHash)
            for (other in manifest.worlds.drop(1)) {
                verify(studio, never()).ensureSampleReservation(other, manifest.inputHash)
            }
        }
    }

    @Test fun `reservation fetch failure skips ensure until the next process start`() {
        ContentWorldPortFixture(token = token, sampleReservationsJson = null).use { content ->
            val manifest = loadSampleWorlds(mapper)
            val studio = mock(WorldStudioService::class.java)
            val links = mock(WorkLinkClient::class.java)
            for (world in manifest.worlds) {
                `when`(links.linkedWorldId(world.workId, world.ownerId)).thenThrow(ContentFailure(404, "없음"))
                `when`(studio.resumeSample(world, manifest.inputHash)).thenReturn(null)
            }
            SampleWorldSeeder(studio, links, access(content.baseUrl), mock(SampleWorldLinker::class.java), mapper, true).seed()
            for (world in manifest.worlds) {
                verify(studio, never()).ensureSampleReservation(world, manifest.inputHash)
            }
            assertTrue(manifest.worlds.isNotEmpty())
        }
    }
}
