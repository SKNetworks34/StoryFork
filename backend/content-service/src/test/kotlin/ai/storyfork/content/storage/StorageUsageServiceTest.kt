package ai.storyfork.content.storage

import ai.storyfork.content.attachment.repository.ContentImageRepository
import ai.storyfork.content.episode.repository.EpisodeRepository
import ai.storyfork.content.storage.service.StorageUsageService
import ai.storyfork.content.storage.service.dto.StorageItem
import ai.storyfork.content.work.repository.WorkRepository
import ai.storyfork.content.work.repository.WorkWorldHistoryRepository
import ai.storyfork.content.worldclient.LegacyWorldClient
import ai.storyfork.content.worldclient.WorldStudioClient
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.mockito.ArgumentMatchers.anyCollection
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq

class StorageUsageServiceTest {
    private val owner = UUID.fromString("00000000-0000-0000-0000-000000000036")
    private val manuscripts = mock(EpisodeRepository::class.java)
    private val legacyWorlds = mock(LegacyWorldClient::class.java)
    private val worlds = mock(WorldStudioClient::class.java)
    private val images = mock(ContentImageRepository::class.java)
    private val works = mock(WorkRepository::class.java)
    private val workWorlds = mock(WorkWorldHistoryRepository::class.java)
    private val service = StorageUsageService(manuscripts, legacyWorlds, worlds, images, works, workWorlds)

    @Test fun `items from every owner scoped source are listed largest first`() {
        val episode = StorageItem("episode", "manuscript", "1화 · 시작", "작품", 3)
        val legacy = StorageItem("setting", "setting", "옛 장소", "세계관", 6)
        val studio = StorageItem("card", "setting", "등장인물", "설정집", 9)
        val image = StorageItem("image", "manuscript_image", "시장.png", "작품 · 1화", 3_000_000_000L)
        val tie = StorageItem("a-episode", "manuscript", "2화", "작품", 3)
        `when`(works.findAllByOwnerIdOrderByCreatedAtDesc(anyString())).thenReturn(emptyList())
        `when`(workWorlds.findAllByWorkIdIn(anyCollection())).thenReturn(emptyList())
        `when`(manuscripts.storageItems(anyString())).thenReturn(listOf(episode, tie))
        `when`(legacyWorlds.storageItems(anyString(), anyCollection())).thenReturn(listOf(legacy))
        `when`(worlds.storageItems(owner)).thenReturn(listOf(studio))
        `when`(images.storageItems(anyString())).thenReturn(listOf(image))

        assertEquals(listOf(image, studio, legacy, tie, episode), service.read(owner).items)
    }

    @Test fun `a member with no qualifying rows has an empty list`() {
        `when`(works.findAllByOwnerIdOrderByCreatedAtDesc(anyString())).thenReturn(emptyList())
        `when`(workWorlds.findAllByWorkIdIn(anyCollection())).thenReturn(emptyList())
        `when`(legacyWorlds.storageItems(anyString(), anyCollection())).thenReturn(emptyList())
        assertEquals(emptyList<StorageItem>(), service.read(owner).items)
    }
}
