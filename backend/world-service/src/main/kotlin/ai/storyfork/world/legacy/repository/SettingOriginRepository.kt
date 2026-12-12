package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingOriginEntity
import org.springframework.data.jpa.repository.*

interface SettingOriginRepository : JpaRepository<SettingOriginEntity, String> {

}
