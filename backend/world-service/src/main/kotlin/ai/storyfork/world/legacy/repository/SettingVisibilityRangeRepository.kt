package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingVisibilityRangeEntity
import org.springframework.data.jpa.repository.*

interface SettingVisibilityRangeRepository : JpaRepository<SettingVisibilityRangeEntity, String> {
    fun findAllByVisibilityHistoryIdIn(visibilityHistoryIds: Collection<String>): List<SettingVisibilityRangeEntity>
}
