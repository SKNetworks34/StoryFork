package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingDraftEntity
import org.springframework.data.jpa.repository.*

interface SettingDraftRepository : JpaRepository<SettingDraftEntity, String> {
    fun findAllBySettingDocumentIdInOrderByEditOrder(settingDocumentIds: Collection<String>): List<SettingDraftEntity>
}
