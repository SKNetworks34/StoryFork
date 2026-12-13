package ai.storyfork.world.service

import ai.storyfork.world.studio.entity.ManuscriptBuildJob
import ai.storyfork.world.studio.repository.ManuscriptBuildJobRepository
import ai.storyfork.world.studio.repository.ManuscriptBuildLoadStepRepository
import ai.storyfork.world.studio.repository.ManuscriptBuildResultRepository
import ai.storyfork.world.studio.repository.SettingCardRepository
import ai.storyfork.world.studio.repository.StudioWorldRepository
import ai.storyfork.world.studio.repository.WorldRelationshipStateRepository
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/** 구형 manifest(번호만)는 versionId=null로 보존하고 임의 버전을 추측하지 않는다. */
class ManuscriptBuildPrepReflectedVersionsTest {
    private val jobs = mock(ManuscriptBuildJobRepository::class.java)
    private val prep = ManuscriptBuildPrepService(
        jobs,
        mock(ManuscriptBuildLoadStepRepository::class.java),
        mock(StudioWorldRepository::class.java),
        mock(SettingCardRepository::class.java),
        mock(WorldRelationshipStateRepository::class.java),
        mock(ManuscriptBuildResultRepository::class.java),
    )
    private val world = UUID.randomUUID()
    private val owner = UUID.randomUUID()

    @Test fun `completed manifests keep their original version and a legacy number is not guessed`() {
        val initial = ManuscriptBuildJob(
            workId = "work", worldId = world, ownerSubject = owner,
            requestKey = "initial", requestHash = "hash", status = "completed",
            manifest = mapOf(
                "episodes" to listOf(
                    mapOf("number" to 1),
                    mapOf("number" to 2, "versionId" to "v2a"),
                ),
            ),
        )
        `when`(jobs.countOpen(world)).thenReturn(0)
        `when`(jobs.completedBuilds("work", world)).thenReturn(listOf(initial))
        `when`(jobs.failedUpdates("work", world)).thenReturn(emptyList())

        val reflected = prep.worldPrep("work", world).reflectedVersions
        assertEquals(
            listOf(
                ManuscriptBuildPrepService.VersionRef(1, null),
                ManuscriptBuildPrepService.VersionRef(2, "v2a"),
            ),
            reflected,
        )
    }
}
