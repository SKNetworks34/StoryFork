package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingReadingDetailEntity
import org.springframework.data.jpa.repository.JpaRepository

interface SettingReadingDetailRepository : JpaRepository<SettingReadingDetailEntity, String>
