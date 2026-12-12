package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingTagEntity
import org.springframework.data.jpa.repository.*

interface SettingTagRepository : JpaRepository<SettingTagEntity, String> {

}
