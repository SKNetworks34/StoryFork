package ai.storyfork.content.world

import ai.storyfork.content._common.exception.ContentFailure
import ai.storyfork.content.episode.entity.EpisodeCurrentEntity
import ai.storyfork.content.episode.entity.EpisodeEntity
import ai.storyfork.content.episode.repository.EpisodeCurrentRepository
import ai.storyfork.content.episode.repository.EpisodeRepository
import ai.storyfork.content.episode_version.repository.CheckpointSettingRepository
import ai.storyfork.content.fixture.FakeLegacyWorldClient
import ai.storyfork.content.fixture.immediateTransactions
import ai.storyfork.content.fork.entity.ForkEntity
import ai.storyfork.content.fork.entity.ForkWorldReferenceEntity
import ai.storyfork.content.fork.repository.ForkChangeDecisionRepository
import ai.storyfork.content.fork.repository.ForkRepository
import ai.storyfork.content.fork.repository.ForkSourceChangeRepository
import ai.storyfork.content.fork.repository.ForkSourceSettingRepository
import ai.storyfork.content.fork.repository.ForkWorldReferenceRepository
import ai.storyfork.content.fork.service.dto.SourceResponse
import ai.storyfork.content.work.repository.WorkWorldHistoryRepository
import ai.storyfork.content.work.service.WorkAccessService
import ai.storyfork.content.work.service.dto.WorkAccessResult
import ai.storyfork.content.world.service.WorldService
import ai.storyfork.content.world.service.dto.LegacyWorldContext
import ai.storyfork.content.world.service.dto.SettingPayload
import ai.storyfork.content.world.service.dto.SettingRequest
import ai.storyfork.content.worldclient.LegacyWorldClient
import java.lang.reflect.Proxy
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/** Content 옛 설정집 조율: World 문맥 매핑과 쓰기 전후 Content 단계(N2·N4·H3·N5 publicRead). */
class LegacyWorldServiceTest {
    private val rows = mutableListOf<EpisodeEntity>()
    private val episodes = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EpisodeRepository::class.java)) { _, m, args ->
        when (m.name) {
            "findAllByWorkIdOrderBySequence" -> rows.filter { it.workId == args[0] }.sortedBy { it.sequence }
            "findByWorkIdAndSequence" -> rows.find { it.workId == args[0] && it.sequence == args[1] }
            "saveAndFlush" -> (args[0] as EpisodeEntity).also { rows += it }
            "deleteById" -> { rows.removeIf { it.id == args[0] }; null }
            else -> error("unexpected ${m.name}")
        }
    } as EpisodeRepository
    private val access = mock(WorkAccessService::class.java)
    private val forks = mock(ForkRepository::class.java)
    private val references = mock(ForkWorldReferenceRepository::class.java)
    private val current = mock(EpisodeCurrentRepository::class.java)
    private val fake = FakeLegacyWorldClient()

    private fun service(legacy: LegacyWorldClient = fake) = WorldService(
        access, legacy, mock(WorkWorldHistoryRepository::class.java), current, episodes, forks, references,
        mock(ForkSourceSettingRepository::class.java), mock(CheckpointSettingRepository::class.java),
        mock(ForkSourceChangeRepository::class.java), mock(ForkChangeDecisionRepository::class.java), immediateTransactions(),
    )

    private val source = WorkAccessResult("src", "author", "원작", "", 0, "src", "public", true, false, null)
    private fun forkWork(deleted: Boolean = false) =
        WorkAccessResult("fork", "reader", "포크", "", 0, "fork", "private", false, false, SourceResponse("src", "원작", 1, 1, "", deleted = deleted))

    /** 원작에 1~3화 범위의 공개 설정, Fork는 1화 기준이라 1·2화만 있다(샘플 CSV의 끝 회차 범위와 같은 조건). */
    private fun followingFork(deleted: Boolean = false) {
        (1..3).forEach { rows += EpisodeEntity("s$it", "src", it) }
        (1..2).forEach { rows += EpisodeEntity("f$it", "fork", it) }
        val ctx = LegacyWorldContext("src", "author", "원작", "src", episodeIds = (1..3).associateWith { "s$it" })
        val draft = fake.saveDraft(ctx, "new", SettingRequest(0, SettingPayload(name = "규칙", content = "처음", visibility = "public", fromEpisode = 1, toEpisode = 3), fake.read(ctx).sourceToken))
        fake.commit(ctx, draft.response.draft!!.id, draft.response.revision)
        `when`(access.get("src")).thenReturn(source)
        `when`(access.get("fork")).thenReturn(forkWork(deleted))
        `when`(access.own("fork", "reader")).thenReturn(forkWork(deleted))
        `when`(forks.findById("fork")).thenReturn(Optional.of(ForkEntity(workId = "fork", sourceWorkId = "src", ownerId = "reader", sourceCheckpointId = "cp")))
        `when`(references.findById("fork")).thenReturn(Optional.of(ForkWorldReferenceEntity(forkWorkId = "fork", sourceWorldId = "src", referenceStatus = "following")))
    }

    @Test fun `first edit of a following fork reserves the source range episodes it copies`() {
        followingFork()
        val world = service().read("fork", "reader")
        val saved = service().saveDraft("fork", "new", "reader", SettingRequest(world.revision, SettingPayload(name = "내 설정", content = "새로", fromEpisode = 1), world.sourceToken))
        assertEquals("independent", saved.mode)
        assertEquals(listOf(1, 2, 3), rows.filter { it.workId == "fork" }.map { it.sequence })
        assertEquals("처음", saved.settings.single { it.name == "규칙" }.content)
    }

    @Test fun `a reserved episode gets the same id again after a failed write is retried`() {
        followingFork()
        val world = service().read("fork", "reader")
        service().saveDraft("fork", "new", "reader", SettingRequest(world.revision, SettingPayload(name = "내 설정", content = "새로", fromEpisode = 1), world.sourceToken))
        // World 버전 id가 결정적이라 재시도 뒤에도 같은 회차를 가리켜야 한다(보상 삭제 후 무작위 id면 범위가 끊긴다).
        assertEquals(ai.storyfork.content._common.helper.episodeId("fork", 3), rows.single { it.workId == "fork" && it.sequence == 3 }.id)
    }

    @Test fun `a failed World write removes only the episodes reserved for it`() {
        followingFork()
        val failing = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(LegacyWorldClient::class.java)) { _, m, args ->
            if (m.name == "saveDraft") throw ContentFailure(409, "설정집이 변경됐어요.") else call(fake, m, args)
        } as LegacyWorldClient
        val world = service().read("fork", "reader")
        assertEquals(409, assertThrows(ContentFailure::class.java) {
            service(failing).saveDraft("fork", "new", "reader", SettingRequest(world.revision, SettingPayload(name = "내 설정", content = "새로", fromEpisode = 1), world.sourceToken))
        }.status)
        assertEquals(listOf("f1", "f2"), rows.filter { it.workId == "fork" }.map { it.id })
    }

    @Test fun `episodes stay when World succeeded but the Content effect step failed`() {
        followingFork()
        val world = service().read("fork", "reader")
        val effectsFail = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(LegacyWorldClient::class.java)) { _, m, args ->
            val result = call(fake, m, args)
            // World는 성공했지만 Content 효과 단계에서 fork 행을 다시 읽다 실패한다.
            if (m.name == "saveDraft") `when`(forks.findById("fork")).thenThrow(IllegalStateException("db down"))
            result
        } as LegacyWorldClient
        assertThrows(IllegalStateException::class.java) {
            service(effectsFail).saveDraft("fork", "new", "reader", SettingRequest(world.revision, SettingPayload(name = "내 설정", content = "새로", fromEpisode = 1), world.sourceToken))
        }
        assertTrue(rows.any { it.workId == "fork" && it.sequence == 3 })
    }

    @Test fun `a really deleted original is mapped into the World context`() {
        followingFork(deleted = true)
        assertTrue(service().historyForContext("fork").items.isEmpty())
        `when`(access.get("fork")).thenReturn(forkWork(deleted = false))
        assertFalse(service().historyForContext("fork").items.isEmpty())
    }

    @Test fun `public read asks World only with the Content reader decision for the episode`() {
        val seen = mutableListOf<Boolean>()
        val recording = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(LegacyWorldClient::class.java)) { _, m, args ->
            if (m.name == "publicRead") seen += (args[0] as LegacyWorldContext).readerEpisodeOk
            call(fake, m, args)
        } as LegacyWorldClient
        `when`(access.published("src")).thenReturn(source)
        `when`(current.findByWorkIdAndSequence("src", 1)).thenReturn(EpisodeCurrentEntity(id = "s1", workId = "src", sequence = 1, publishedVersionId = "v1"))
        `when`(current.findByWorkIdAndSequence("src", 2)).thenReturn(EpisodeCurrentEntity(id = "s2", workId = "src", sequence = 2))
        assertEquals(0, service(recording).publicRead("src", 1).documents.size)
        assertEquals(404, assertThrows(ContentFailure::class.java) { service(recording).publicRead("src", 2) }.status)
        assertEquals(404, assertThrows(ContentFailure::class.java) { service(recording).publicRead("src", 0) }.status)
        assertEquals(listOf(true, false, false), seen)
        `when`(access.published("private")).thenThrow(ContentFailure(404, "작품을 찾을 수 없어요."))
        assertThrows(ContentFailure::class.java) { service(recording).publicRead("private", 1) }
        assertEquals(3, seen.size)
    }

    private fun call(target: Any, m: java.lang.reflect.Method, args: Array<Any?>): Any? =
        try { m.invoke(target, *args) } catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
}
