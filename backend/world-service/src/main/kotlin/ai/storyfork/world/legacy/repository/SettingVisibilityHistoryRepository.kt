package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingVisibilityHistoryEntity
import org.springframework.data.jpa.repository.*

interface SettingVisibilityHistoryRepository : JpaRepository<SettingVisibilityHistoryEntity, String> {

}
