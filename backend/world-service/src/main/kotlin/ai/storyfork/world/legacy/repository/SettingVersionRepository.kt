package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingVersionEntity
import org.springframework.data.jpa.repository.*

interface SettingVersionRepository : JpaRepository<SettingVersionEntity, String> {
    fun findAllBySettingDocumentIdInOrderByRevisionNo(settingDocumentIds: Collection<String>): List<SettingVersionEntity>
}
