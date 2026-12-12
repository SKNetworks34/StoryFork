package ai.storyfork.content.storage.service

import ai.storyfork.content.attachment.repository.ContentImageRepository
import ai.storyfork.content.episode.repository.EpisodeRepository
import ai.storyfork.content.storage.service.dto.StorageItem
import ai.storyfork.content.storage.service.dto.StorageUsageResponse
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.work.repository.WorkWorldHistoryRepository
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
    private val works: WorkRepository,
    private val workWorlds: WorkWorldHistoryRepository,
) {
    fun read(owner: UUID): StorageUsageResponse {
        val subject = owner.toString()
        val activeWorkIds = works.findAllByOwnerIdOrderByCreatedAtDesc(subject).filter { it.deletedAt == null }.map { it.id }
        val worldIds = workWorlds.findAllByWorkIdIn(activeWorkIds)
            .groupBy { it.workId }
            .mapNotNull { (_, rows) -> rows.maxByOrNull { it.revisionNo }?.worldId }
        val items = manuscripts.storageItems(subject) +
            legacyWorlds.storageItems(subject, worldIds) +
            worlds.storageItems(owner) +
            images.storageItems(subject)
        return StorageUsageResponse(items.sortedWith(compareByDescending<StorageItem> { it.bytes }.thenBy { it.kind }.thenBy { it.id }))
    }
}
