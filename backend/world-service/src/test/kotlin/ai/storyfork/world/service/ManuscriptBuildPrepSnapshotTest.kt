package ai.storyfork.world.service

import ai.storyfork.world.studio.entity.ManuscriptBuildJob
import ai.storyfork.world.studio.entity.ManuscriptBuildResult
import ai.storyfork.world.studio.repository.ManuscriptBuildJobRepository
import ai.storyfork.world.studio.repository.ManuscriptBuildLoadStepRepository
import ai.storyfork.world.studio.repository.ManuscriptBuildResultRepository
import ai.storyfork.world.studio.repository.SettingCardRepository
import ai.storyfork.world.studio.repository.StudioWorldRepository
import ai.storyfork.world.studio.repository.WorldRelationshipStateRepository
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/** prep-snapshot: done·failedEpisodes·failureCode는 World 표 값(만료 보정 없음). */
class ManuscriptBuildPrepSnapshotTest {
    private val jobs = mock(ManuscriptBuildJobRepository::class.java)
    private val results = mock(ManuscriptBuildResultRepository::class.java)
    private val prep = ManuscriptBuildPrepService(
        jobs,
        mock(ManuscriptBuildLoadStepRepository::class.java),
        mock(StudioWorldRepository::class.java),
        mock(SettingCardRepository::class.java),
        mock(WorldRelationshipStateRepository::class.java),
        results,
    )
    private val id = UUID.randomUUID()
    private val world = UUID.randomUUID()
    private val owner = UUID.randomUUID()

    private fun job(status: String, failureCode: String? = null) = ManuscriptBuildJob(
        id = id, workId = "work", worldId = world, ownerSubject = owner,
        requestKey = "k", requestHash = "h", status = status, failureCode = failureCode,
        manifest = mapOf(
            "episodes" to listOf(
                mapOf("number" to 1, "versionId" to "v1"),
                mapOf("number" to 2),
                mapOf("number" to 3),
            ),
        ),
    )

    @Test fun `snapshot exposes done failedEpisodes and failureCode without rewriting status`() {
        `when`(jobs.snapshot(id, "work", owner)).thenReturn(job("failed", "MODEL_TIMEOUT"))
        `when`(results.findAllByJobIdOrderByEpisode(id)).thenReturn(
            listOf(ManuscriptBuildResult(jobId = id, kind = "extraction", episode = 1, content = emptyMap(), contentHash = "a")),
        )

        val snap = prep.snapshot(id.toString(), "work", owner.toString())!!
        assertEquals("failed", snap.status)
        assertEquals(1, snap.done)
        assertEquals(listOf(2, 3), snap.failedEpisodes)
        assertEquals("MODEL_TIMEOUT", snap.failureCode)
        assertEquals(
            listOf(
                ManuscriptBuildPrepService.VersionRef(1, "v1"),
                ManuscriptBuildPrepService.VersionRef(2, null),
                ManuscriptBuildPrepService.VersionRef(3, null),
            ),
            snap.versions,
        )
    }

    @Test fun `non-failed snapshot keeps empty failedEpisodes and null failureCode`() {
        `when`(jobs.snapshot(id, "work", owner)).thenReturn(job("running"))
        `when`(results.findAllByJobIdOrderByEpisode(id)).thenReturn(
            listOf(
                ManuscriptBuildResult(jobId = id, kind = "extraction", episode = 1, content = emptyMap(), contentHash = "a"),
                ManuscriptBuildResult(jobId = id, kind = "payload", episode = 0, content = emptyMap(), contentHash = "b"),
            ),
        )

        val snap = prep.snapshot(id.toString(), "work", owner.toString())!!
        assertEquals("running", snap.status)
        assertEquals(1, snap.done)
        assertEquals(emptyList<Int>(), snap.failedEpisodes)
        assertNull(snap.failureCode)
    }
}
