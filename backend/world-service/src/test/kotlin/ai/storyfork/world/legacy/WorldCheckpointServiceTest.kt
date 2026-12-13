package ai.storyfork.world.legacy

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.legacy.entity.WorldCheckpointEntity
import ai.storyfork.world.legacy.repository.WorldCheckpointRepository
import ai.storyfork.world.legacy.service.WorldCheckpointService
import ai.storyfork.world.legacy.service.WorldService
import ai.storyfork.world.legacy.service.dto.LegacyWorldContext
import ai.storyfork.world.legacy.service.dto.SettingPayload
import ai.storyfork.world.legacy.service.dto.WorldCheckpointResponse
import ai.storyfork.world.legacy.service.dto.WorldCheckpointSummary
import ai.storyfork.world.legacy.service.dto.WorldResponse
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.Mockito.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import tools.jackson.module.kotlin.jacksonObjectMapper

class WorldCheckpointServiceTest {
    private val ctx = LegacyWorldContext("work", "owner", "작품", "work")

    @Test fun `manual checkpoint freezes saved settings without drafts or past versions`() {
        val world = mock(WorldService::class.java)
        val checkpoints = mock(WorldCheckpointRepository::class.java)
        val saved = SettingPayload(id = "rule", versionId = "v2", name = "규칙", content = "저장된 설정")
        val draft = saved.copy(content = "작성 중")
        val earlier = saved.copy(versionId = "v1", content = "과거 내용")
        `when`(world.read(ctx)).thenReturn(
            WorldResponse(
                "work", "설정집", 2, "own", null, draft, listOf(draft),
                listOf(saved), listOf(earlier, saved), "token", emptyList(),
            ),
        )
        `when`(checkpoints.save(any(WorldCheckpointEntity::class.java))).thenAnswer { it.getArgument<WorldCheckpointEntity>(0) }
        val service = WorldCheckpointService(world, checkpoints, jacksonObjectMapper())

        val checkpoint = service.create(ctx)

        assertEquals(listOf(saved), checkpoint.settings)
        val stored = mockingDetails(checkpoints).invocations.single().getArgument<WorldCheckpointEntity>(0)
        assertEquals("work", stored.workId)
        assertFalse(stored.snapshot.contains(draft.content))
        assertFalse(stored.snapshot.contains(earlier.content))
    }

    private val checkpoints = mock(WorldCheckpointRepository::class.java)
    private val service = WorldCheckpointService(mock(WorldService::class.java), checkpoints, jacksonObjectMapper())

    private fun row(rowId: String, at: Instant) = object : WorldCheckpointRepository.Summary {
        override val id = rowId
        override val createdAt = at
    }

    @Test fun `list checks ownership then maps repository rows to summaries in repository order`() {
        `when`(checkpoints.findAllByWorkIdOrderByCreatedAtDescIdDesc("work")).thenReturn(
            listOf(
                row("new", Instant.parse("2026-11-10T03:00:00Z")),
                row("old", Instant.parse("2026-11-10T02:00:00.123456Z")),
            ),
        )

        val summaries = service.list("work")

        assertEquals(
            listOf(
                WorldCheckpointSummary("new", "2026-11-10T03:00:00Z"),
                WorldCheckpointSummary("old", "2026-11-10T02:00:00.123456Z"),
            ),
            summaries,
        )
    }

    @Test fun `read restores the stored snapshot as the settings list`() {
        val rule = SettingPayload(id = "rule", versionId = "v2", name = "규칙", content = "저장된 설정", toEpisode = 3)
        val city = SettingPayload(
            id = "city", versionId = "v1", name = "도시", content = "북쪽 도시", category = "장소",
            tags = listOf("북부"), visibility = "public", fromEpisode = 2, knownBy = listOf("hero"), evidence = "2화",
        )
        `when`(checkpoints.findByWorkIdAndId("work", "cp")).thenReturn(
            WorldCheckpointEntity(
                "cp", "work", Instant.parse("2026-11-10T02:00:00.123456Z"),
                jacksonObjectMapper().writeValueAsString(listOf(rule, city)),
            ),
        )

        val checkpoint = service.read("work", "cp")

        assertEquals(WorldCheckpointResponse("cp", "2026-11-10T02:00:00.123456Z", listOf(rule, city)), checkpoint)
    }

    @Test fun `read is 404 when the work scoped lookup finds no checkpoint`() {
        val failure = assertThrows(ContentFailure::class.java) { service.read("work", "foreign") }

        assertEquals(404, failure.status)
        verify(checkpoints).findByWorkIdAndId("work", "foreign")
    }

}
