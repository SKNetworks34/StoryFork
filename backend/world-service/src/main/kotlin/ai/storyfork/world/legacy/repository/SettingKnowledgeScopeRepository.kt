package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingKnowledgeScopeEntity
import org.springframework.data.jpa.repository.*

interface SettingKnowledgeScopeRepository : JpaRepository<SettingKnowledgeScopeEntity, SettingKnowledgeScopeEntity.Key> {
    fun findAllBySettingVersionIdInOrderByPositionAscCharacterNameAsc(settingVersionIds: Collection<String>): List<SettingKnowledgeScopeEntity>
}
