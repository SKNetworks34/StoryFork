package ai.storyfork.world.service

import ai.storyfork.world.client.WorkAccessClient
import org.springframework.stereotype.Service

/** Content world-port 한 호출로 저장본을 고정한다. */
@Service
class ManuscriptBuildSnapshot(private val access: WorkAccessClient) {
    fun read(workId: String, owner: String): ManuscriptBuildInput {
        val rows = access.manuscriptBuildSources(workId, owner)
        return ManuscriptBuildInput(rows.map { row ->
            ManuscriptBuildSource(row.number, row.episodeId, row.versionId, row.title, row.body)
        })
    }

    fun readPublished(workId: String, wanted: (Int, String) -> Boolean): ManuscriptBuildInput? {
        val rows = access.publishedBuildEpisodes(workId).filter { wanted(it.number, it.versionId) }
        if (rows.isEmpty()) return null
        return ManuscriptBuildInput(rows.map { row ->
            ManuscriptBuildSource(row.number, row.episodeId, row.versionId, row.title, row.body)
        })
    }

    internal fun publishedVersionIds(workId: String): Map<Int, String> =
        access.publishedBuildEpisodes(workId).associate { it.number to it.versionId }

    internal fun replacements(workId: String, input: ManuscriptBuildInput): Map<Int, String> =
        access.replacementContentVersions(workId, input.episodes.associate { it.number to it.versionId })
}
