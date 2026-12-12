package ai.storyfork.content.storage.service

import ai.storyfork.content.attachment.repository.ContentImageRepository
import ai.storyfork.content.episode.repository.EpisodeRepository
import ai.storyfork.content.storage.service.dto.StorageItem
import ai.storyfork.content.storage.service.dto.StorageUsageResponse
import ai.storyfork.content.worldclient.LegacyWorldClient
import ai.storyfork.content.worldclient.WorldStudioClient
import java.util.UUID
import org.springframework.stereotype.Service

@Service
class StorageUsageService(
    private val manuscripts: EpisodeRepository,
    private val legacyWorlds: LegacyWorldClient,
    private val worlds: WorldStudioClient,
    private val images: ContentImageRepository,
) {
    fun read(owner: UUID): StorageUsageResponse {
        val subject = owner.toString()
        val items = manuscripts.storageItems(subject) + legacyWorlds.storageItems(subject) + worlds.storageItems(owner) + images.storageItems(subject)
        return StorageUsageResponse(items.sortedWith(compareByDescending<StorageItem> { it.bytes }.thenBy { it.kind }.thenBy { it.id }))
    }
}
