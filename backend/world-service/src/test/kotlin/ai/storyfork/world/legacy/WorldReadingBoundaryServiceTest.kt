package ai.storyfork.world.legacy

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world._common.helper.settingDocumentId
import ai.storyfork.world._common.helper.settingVersionId
import ai.storyfork.world.legacy.domain.Setting
import ai.storyfork.world.legacy.entity.ReadingProperty
import ai.storyfork.world.legacy.entity.SettingDocumentEntity
import ai.storyfork.world.legacy.entity.SettingDraftEntity
import ai.storyfork.world.legacy.entity.SettingReadingDetailEntity
import ai.storyfork.world.legacy.entity.SettingVersionEntity
import ai.storyfork.world.legacy.entity.SettingVisibilityHistoryEntity
import ai.storyfork.world.legacy.entity.SettingVisibilityRangeEntity
import ai.storyfork.world.legacy.entity.WorldEntity
import ai.storyfork.world.legacy.repository.SettingDocumentRepository
import ai.storyfork.world.legacy.repository.SettingDocumentTagRepository
import ai.storyfork.world.legacy.repository.SettingDraftRepository
import ai.storyfork.world.legacy.repository.SettingKnowledgeScopeRepository
import ai.storyfork.world.legacy.repository.SettingOriginRepository
import ai.storyfork.world.legacy.repository.SettingReadingDetailRepository
import ai.storyfork.world.legacy.repository.SettingTagRepository
import ai.storyfork.world.legacy.repository.SettingVersionRepository
import ai.storyfork.world.legacy.repository.SettingVersionTagRepository
import ai.storyfork.world.legacy.repository.SettingVisibilityHistoryRepository
import ai.storyfork.world.legacy.repository.SettingVisibilityRangeRepository
import ai.storyfork.world.legacy.repository.WorldRepository
import ai.storyfork.world.legacy.service.WorldService
import ai.storyfork.world.legacy.service.dto.EpisodeBound
import ai.storyfork.world.legacy.service.dto.LegacyWorldContext
import ai.storyfork.world.legacy.service.dto.ReadingPropertyResponse
import ai.storyfork.world.legacy.service.dto.SettingRequest
import ai.storyfork.world.legacy.service.dto.toPayload
import jakarta.persistence.EntityManager
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyCollection
import org.mockito.ArgumentMatchers.anyIterable
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyString
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.lenient
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension

@ExtendWith(MockitoExtension::class)
class WorldReadingBoundaryServiceTest {
    @Mock lateinit var worlds: WorldRepository
    @Mock lateinit var documents: SettingDocumentRepository
    @Mock lateinit var versions: SettingVersionRepository
    @Mock lateinit var readingDetails: SettingReadingDetailRepository
    @Mock lateinit var drafts: SettingDraftRepository
    @Mock lateinit var visibility: SettingVisibilityHistoryRepository
    @Mock lateinit var ranges: SettingVisibilityRangeRepository
    @Mock lateinit var tags: SettingTagRepository
    @Mock lateinit var versionTags: SettingVersionTagRepository
    @Mock lateinit var documentTags: SettingDocumentTagRepository
    @Mock lateinit var knowledge: SettingKnowledgeScopeRepository
    @Mock lateinit var origins: SettingOriginRepository
    @Mock lateinit var em: EntityManager
    @InjectMocks lateinit var service: WorldService

    private val own = LegacyWorldContext("w", "owner", "작품", "w", episodeIds = mapOf(1 to "e1"))
    private val doc = SettingDocumentEntity(id = settingDocumentId("w", "s"), worldId = "w", logicalId = "s")
    private val version = SettingVersionEntity(
        id = settingVersionId("w", "s", "v"), settingDocumentId = doc.id, contentVersionId = "v",
        name = "인물", categoryId = "인물", content = "원문", visibilityHistoryId = "visibility",
    )

    private fun history() {
        `when`(documents.findAllByWorldId("w")).thenReturn(listOf(doc))
        `when`(versions.findAllBySettingDocumentIdInOrderByRevisionNo(listOf(doc.id))).thenReturn(listOf(version))
        `when`(documents.findAllById(listOf(doc.id))).thenReturn(listOf(doc))
        `when`(visibility.findAllById(listOf("visibility"))).thenReturn(
            listOf(SettingVisibilityHistoryEntity(id = "visibility", settingDocumentId = doc.id, defaultVisibility = "public")),
        )
    }

    @Test fun `private work and unpublished episode do not expose wiki detail`() {
        val bad = own.copy(readerEpisodeOk = false)
        assertEquals(404, assertThrows(ContentFailure::class.java) { service.publicRead(bad, 1) }.status)
        verifyNoInteractions(readingDetails)
    }

    @Test fun `a restricted episode does not expose wiki detail either`() {
        val bad = own.copy(readerEpisodeOk = false)
        assertEquals(404, assertThrows(ContentFailure::class.java) { service.publicRead(bad, 1) }.status)
        verifyNoInteractions(readingDetails)
    }

    @Test fun `original can draft and confirm a new simple setting without rewriting rich history`() {
        val savedDocs = mutableListOf(doc)
        val savedVersions = mutableListOf(version)
        val savedPolicies = mutableListOf(SettingVisibilityHistoryEntity(id = "visibility", settingDocumentId = doc.id, defaultVisibility = "public"))
        val savedDrafts = mutableMapOf<String, SettingDraftEntity>()
        val world = WorldEntity(id = "w", ownerId = "owner", name = "설정집")
        `when`(worlds.findById("w")).thenReturn(Optional.of(world))
        `when`(documents.findAllByWorldId("w")).thenAnswer { savedDocs.toList() }
        `when`(documents.findAllById(anyList())).thenAnswer { savedDocs.toList() }
        `when`(documents.existsById(anyString())).thenAnswer { inv -> savedDocs.any { it.id == inv.getArgument<String>(0) } }
        `when`(documents.saveAndFlush(any(SettingDocumentEntity::class.java))).thenAnswer { inv ->
            inv.getArgument<SettingDocumentEntity>(0).also { savedDocs.add(it) }
        }
        `when`(versions.findAllBySettingDocumentIdInOrderByRevisionNo(anyList())).thenAnswer { savedVersions.toList() }
        `when`(versions.existsById(anyString())).thenAnswer { inv -> savedVersions.any { it.id == inv.getArgument<String>(0) } }
        `when`(versions.saveAndFlush(any(SettingVersionEntity::class.java))).thenAnswer { inv ->
            inv.getArgument<SettingVersionEntity>(0).also { savedVersions.add(it) }
        }
        `when`(visibility.findAllById(anyList())).thenAnswer { savedPolicies.toList() }
        `when`(visibility.saveAndFlush(any(SettingVisibilityHistoryEntity::class.java))).thenAnswer { inv ->
            inv.getArgument<SettingVisibilityHistoryEntity>(0).also { savedPolicies.add(it) }
        }
        `when`(drafts.findAllBySettingDocumentIdInOrderByEditOrder(anyCollection())).thenAnswer { savedDrafts.values.toList() }
        `when`(drafts.save(any(SettingDraftEntity::class.java))).thenAnswer { inv ->
            inv.getArgument<SettingDraftEntity>(0).also { savedDrafts[it.settingDocumentId] = it }
        }
        doAnswer { inv ->
            inv.getArgument<Iterable<SettingDraftEntity>>(0).forEach { savedDrafts.remove(it.settingDocumentId) }; null
        }.`when`(drafts).deleteAll(anyIterable())
        val detail = SettingReadingDetailEntity(settingVersionId = version.id, properties = mutableListOf(ReadingProperty(0, "관계", "보존", 2)))
        lenient().`when`(readingDetails.findAllById(anyList())).thenAnswer { inv ->
            if (version.id in inv.getArgument<List<String>>(0)) listOf(detail) else emptyList()
        }
        val before = service.read(own)
        val drafted = service.saveDraft(own, "new", SettingRequest(0, Setting(name = "새 설정", content = "새 본문", category = "규칙").toPayload(), before.sourceToken))
        val simple = drafted.response.drafts.single()
        assertEquals(1, drafted.response.revision)
        val confirmed = service.commit(own.copy(forkRevision = drafted.response.revision), simple.id, drafted.response.revision)
        assertTrue(confirmed.response.drafts.isEmpty())
        assertEquals("새 본문", confirmed.response.settings.single { it.id == simple.id }.content)
        assertEquals("원문", version.content)
        assertEquals(listOf(ReadingProperty(0, "관계", "보존", 2)), detail.properties)
        verify(versions, never()).saveAndFlush(version)
    }

    @Test fun `readers of a following Fork whose source was deleted see no source settings`() {
        val fork = own.copy(workId = "f", mode = "following", sourceWorldId = null, sourceEpisode = 1, readerEpisodeOk = true)
        assertEquals(emptyList<Any>(), service.publicRead(fork, 1).documents)
        verifyNoInteractions(readingDetails)
    }

    @Test fun `context hides following Fork settings after the source is deleted`() {
        history()
        val following = own.copy(
            workId = "f", mode = "following", sourceWorldId = "w", sourceWorkId = "w", sourceEpisode = 1,
            episodes = mapOf("e1" to EpisodeBound("w", 1)),
        )
        assertEquals(1, service.history(following).items.size)
        // 원작 soft-delete: sourceWorldId는 남아도 sourceDeleted면 숨긴다.
        val deleted = following.copy(sourceDeleted = true)
        assertEquals(emptyList<Any>(), service.history(deleted).items)
        assertEquals(emptyList<Any>(), service.publicRead(deleted.copy(readerEpisodeOk = true), 1).documents)
        assertEquals(emptyList<Any>(), service.followingSettings(deleted))
    }

    @Test fun `following Fork cannot detach rich source through a new simple draft`() {
        history()
        val fork = own.copy(
            workId = "f", mode = "following", forkRevision = 0, sourceWorldId = "w", sourceWorkId = "w", sourceEpisode = 1,
            episodes = mapOf("e1" to EpisodeBound("w", 1)), episodeIds = mapOf(1 to "e1"),
        )
        `when`(readingDetails.findAllById(listOf(version.id))).thenReturn(listOf(SettingReadingDetailEntity(settingVersionId = version.id)))
        val before = service.read(fork)
        assertEquals(
            409,
            assertThrows(ContentFailure::class.java) {
                service.saveDraft(fork, "new", SettingRequest(0, Setting(name = "새 설정", content = "새 본문", category = "규칙").toPayload(), before.sourceToken))
            }.status,
        )
        verifyNoInteractions(drafts)
        verify(worlds, never()).saveAndFlush(any(WorldEntity::class.java))
    }

    @Test fun `rich reading metadata cannot be discarded by legacy setting writes`() {
        history()
        `when`(worlds.findById("w")).thenReturn(Optional.of(WorldEntity(id = "w", ownerId = "owner", name = "설정집")))
        val setting = Setting(id = "s", versionId = "v", name = "인물", content = "변경", category = "인물")
        `when`(readingDetails.findAllById(listOf(version.id))).thenReturn(listOf(SettingReadingDetailEntity(settingVersionId = version.id)))
        val before = service.read(own)
        val failure = assertThrows(ContentFailure::class.java) {
            service.saveDraft(own, "s", SettingRequest(0, setting.toPayload(), before.sourceToken))
        }
        assertEquals(409, failure.status)
        assertTrue(failure.message.contains("읽기 전용"))
        verify(drafts, never()).save(any(SettingDraftEntity::class.java))
        verify(worlds, never()).saveAndFlush(any(WorldEntity::class.java))
    }

    @Test fun `a following Fork's copy source is the settings its original made public with the wiki details readers see at the basis episode`() {
        history()
        val fork = own.copy(
            workId = "f", mode = "following", sourceWorldId = "w", sourceWorkId = "w", sourceEpisode = 1,
            episodes = mapOf("e1" to EpisodeBound("w", 1)),
        )
        val detail = SettingReadingDetailEntity(
            settingVersionId = version.id, aliases = mutableListOf("별칭"), participants = mutableListOf("하린"),
            properties = mutableListOf(ReadingProperty(0, "나이", "20", 1), ReadingProperty(0, "성별", "남", null), ReadingProperty(2, "상태", "화남", 2)),
        )
        `when`(readingDetails.findAllById(listOf(version.id))).thenReturn(listOf(detail))

        val (setting, wiki) = service.followingSettings(fork).single()

        assertEquals(listOf<Any>("s", "인물", "원문", "인물", "public", 1), listOf(setting.id, setting.name, setting.content, setting.category, setting.visibility, setting.fromEpisode))
        assertEquals(listOf("별칭"), wiki.aliases)
        assertEquals(listOf(ReadingPropertyResponse("나이", "20")), wiki.properties)
        assertEquals(listOf("하린"), wiki.participants)
    }

    @Test fun `settings the original made private are not copy sources`() {
        history()
        `when`(visibility.findAllById(listOf("visibility"))).thenReturn(
            listOf(SettingVisibilityHistoryEntity(id = "visibility", settingDocumentId = doc.id, defaultVisibility = "private")),
        )
        val fork = own.copy(workId = "f", mode = "following", sourceWorldId = "w", sourceWorkId = "w", sourceEpisode = 1)
        assertEquals(emptyList<Any>(), service.followingSettings(fork))
    }

    @Test fun `a work that follows no original has no copy source and reads no wiki detail`() {
        history()
        assertEquals(emptyList<Any>(), service.followingSettings(own))
        verifyNoInteractions(readingDetails)
    }

    @Test fun `only the latest version of a setting can be a copy source, so one the original later made private is not copied even if an older version was public`() {
        val v1 = SettingVersionEntity(
            id = settingVersionId("w", "s", "v1"), settingDocumentId = doc.id, contentVersionId = "v1", revisionNo = 0,
            name = "인물", categoryId = "인물", content = "공개했던 내용", visibilityHistoryId = "open",
        )
        val v2 = SettingVersionEntity(
            id = settingVersionId("w", "s", "v2"), settingDocumentId = doc.id, contentVersionId = "v2", revisionNo = 1,
            name = "인물", categoryId = "인물", content = "비공개로 바꾼 내용", visibilityHistoryId = "closed",
        )
        `when`(documents.findAllByWorldId("w")).thenReturn(listOf(doc))
        `when`(versions.findAllBySettingDocumentIdInOrderByRevisionNo(listOf(doc.id))).thenReturn(listOf(v1, v2))
        `when`(documents.findAllById(anyList())).thenReturn(listOf(doc))
        `when`(visibility.findAllById(anyList())).thenReturn(
            listOf(
                SettingVisibilityHistoryEntity(id = "open", settingDocumentId = doc.id, defaultVisibility = "public"),
                SettingVisibilityHistoryEntity(id = "closed", settingDocumentId = doc.id, defaultVisibility = "private"),
            ),
        )
        `when`(ranges.findAllByVisibilityHistoryIdIn(anyCollection())).thenReturn(
            listOf(
                SettingVisibilityRangeEntity(id = "r1", visibilityHistoryId = "open", startEpisodeId = "e1", endEpisodeId = "e2", visibility = "public"),
                SettingVisibilityRangeEntity(id = "r2", visibilityHistoryId = "closed", startEpisodeId = "e3", endEpisodeId = null, visibility = "private"),
            ),
        )
        val fork = own.copy(
            workId = "f", mode = "following", sourceWorldId = "w", sourceWorkId = "w", sourceEpisode = 4,
            episodes = mapOf("e1" to EpisodeBound("w", 1), "e2" to EpisodeBound("w", 2), "e3" to EpisodeBound("w", 3)),
        )
        assertEquals(emptyList<Any>(), service.followingSettings(fork))
    }

    /** 다른 작품 회차에서 시작하는 범위는 이 작품 문맥에 쓰지 않는다(이관 전 ContentPostgresTest foreign-only range 두 건). */
    private fun foreignOnlyRange(defaultVisibility: String, rangeVisibility: String): LegacyWorldContext {
        history()
        `when`(visibility.findAllById(listOf("visibility"))).thenReturn(
            listOf(SettingVisibilityHistoryEntity(id = "visibility", settingDocumentId = doc.id, defaultVisibility = defaultVisibility)),
        )
        `when`(ranges.findAllByVisibilityHistoryIdIn(anyCollection())).thenReturn(
            listOf(SettingVisibilityRangeEntity(id = "r", visibilityHistoryId = "visibility", startEpisodeId = "other-e1", endEpisodeId = null, visibility = rangeVisibility)),
        )
        lenient().`when`(readingDetails.findAllById(anyList())).thenReturn(emptyList())
        return own.copy(
            workId = "f", mode = "following", sourceWorldId = "w", sourceWorkId = "w", sourceEpisode = 1,
            episodes = mapOf("e1" to EpisodeBound("w", 1), "other-e1" to EpisodeBound("other", 1)),
        )
    }

    @Test fun `a public range from another work cannot revive a setting the original keeps private`() {
        assertEquals(emptyList<Any>(), service.followingSettings(foreignOnlyRange("private", "public")))
    }

    @Test fun `a private range from another work does not hide a setting the original keeps public`() {
        val (setting, _) = service.followingSettings(foreignOnlyRange("public", "private")).single()
        assertEquals(listOf<Any?>("public", 1, null), listOf(setting.visibility, setting.fromEpisode, setting.toEpisode))
    }
}
