package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingVisibilityRangeEntity
import org.springframework.data.jpa.repository.*

interface SettingVisibilityRangeRepository : JpaRepository<SettingVisibilityRangeEntity, String> {
    fun findAllByVisibilityHistoryIdIn(visibilityHistoryIds: Collection<String>): List<SettingVisibilityRangeEntity>

    @Query("select distinct r.startEpisodeId from SettingVisibilityRangeEntity r where r.startEpisodeId in :ids")
    fun startsIn(@org.springframework.data.repository.query.Param("ids") ids: Collection<String>): List<String>

    @Query("select distinct r.endEpisodeId from SettingVisibilityRangeEntity r where r.endEpisodeId in :ids")
    fun endsIn(@org.springframework.data.repository.query.Param("ids") ids: Collection<String>): List<String>
}
