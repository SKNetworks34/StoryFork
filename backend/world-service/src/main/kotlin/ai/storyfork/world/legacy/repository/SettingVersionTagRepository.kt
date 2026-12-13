package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingVersionTagEntity
import org.springframework.data.jpa.repository.*

interface SettingVersionTagRepository : JpaRepository<SettingVersionTagEntity, SettingVersionTagEntity.Key> {
    fun findAllBySettingVersionIdInOrderByPosition(settingVersionIds: Collection<String>): List<SettingVersionTagEntity>
}
