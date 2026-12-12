package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingVisibilityRangeEntity
import org.springframework.data.jpa.repository.*

interface SettingVisibilityRangeRepository : JpaRepository<SettingVisibilityRangeEntity, String> {
    fun findAllByVisibilityHistoryIdIn(visibilityHistoryIds: Collection<String>): List<SettingVisibilityRangeEntity>

    @Query(
        """select count(r) from SettingVisibilityRangeEntity r
        where r.startEpisodeId=:episodeId or r.endEpisodeId=:episodeId""",
    )
    fun countByEpisodeId(@org.springframework.data.repository.query.Param("episodeId") episodeId: String): Long
}
