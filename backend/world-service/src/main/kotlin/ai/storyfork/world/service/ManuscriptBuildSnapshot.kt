package ai.storyfork.world.service

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world._common.exception.checkContent
import ai.storyfork.world.client.WorkAccessClient
import org.springframework.stereotype.Service

/** Content world-port로 최신 저장본·발행본을 고정한다(로컬 Tx 없음). */
@Service
class ManuscriptBuildSnapshot(private val access: WorkAccessClient) {
    fun read(workId: String, owner: String): ManuscriptBuildInput {
        val visible = access.list(workId, owner).items.dropLastWhile { it.versions.isEmpty() }
        checkContent(visible.isNotEmpty(), 422, "저장한 회차가 있어야 세계관을 만들 수 있어요.")
        val ids = access.episodeIds(workId)
        return ManuscriptBuildInput(visible.map { episode ->
            checkContent(!episode.inherited, 422, "Fork로 이어받은 회차가 있는 작품은 원고로 세계관을 만들 수 없어요.")
            val saved = episode.versions.lastOrNull()
                ?: throw ContentFailure(422, "${episode.number}화에 저장한 원고가 없어요. 모든 회차의 원고를 저장한 뒤 다시 시작해 주세요.")
            require(saved.episode == episode.number)
            ManuscriptBuildSource(episode.number, requireNotNull(ids[episode.number]), saved.id, saved.title, saved.body)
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
