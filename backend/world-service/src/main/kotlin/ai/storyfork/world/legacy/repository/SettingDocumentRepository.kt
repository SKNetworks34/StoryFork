package ai.storyfork.world.legacy.repository

import ai.storyfork.world.legacy.entity.SettingDocumentEntity
import ai.storyfork.world.storage.dto.StorageItem
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface SettingDocumentRepository : JpaRepository<SettingDocumentEntity, String> {
    fun findAllByWorldId(worldId: String): List<SettingDocumentEntity>
    fun existsByWorldId(worldId: String): Boolean

    @Query(
        """
        select new ai.storyfork.world.storage.dto.StorageItem(concat('document:', doc.id), 'setting', coalesce(d.name, v.name), w.name,
            cast(function('octet_length', coalesce(d.content, v.content)) as Long))
        from SettingDocumentEntity doc
        join WorldEntity w on w.id=doc.worldId
        left join SettingDraftEntity d on d.settingDocumentId=doc.id
        left join SettingVersionEntity v on v.settingDocumentId=doc.id and v.revisionNo=(
            select max(saved.revisionNo) from SettingVersionEntity saved where saved.settingDocumentId=doc.id
        )
        where w.ownerId=:owner and w.id in :worldIds and (d.settingDocumentId is not null or v.lifecycle='active')
        """,
    )
    fun storageItems(@Param("owner") owner: String, @Param("worldIds") worldIds: Collection<String>): List<StorageItem>
}
