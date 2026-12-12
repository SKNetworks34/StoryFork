package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingDocumentTagEntity
import org.springframework.data.jpa.repository.*

interface SettingDocumentTagRepository : JpaRepository<SettingDocumentTagEntity, SettingDocumentTagEntity.Key> {
    fun findAllBySettingDocumentId(settingDocumentId: String): List<SettingDocumentTagEntity>
}
