package ai.storyfork.world

import ai.storyfork.world.WorldStudioPostgresFixture.rows
import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.legacy.controller.InternalLegacyWorldPortController
import ai.storyfork.world.legacy.repository.WorldRepository
import ai.storyfork.world.legacy.service.WorldCheckpointService
import ai.storyfork.world.legacy.service.WorldService
import ai.storyfork.world.legacy.service.dto.ChangeRequest
import ai.storyfork.world.legacy.service.dto.EnsureLegacyWorldRequest
import ai.storyfork.world.legacy.service.dto.EpisodeBound
import ai.storyfork.world.legacy.service.dto.LegacyWorldContext
import ai.storyfork.world.legacy.service.dto.SettingPayload
import ai.storyfork.world.legacy.service.dto.SettingRequest
import java.util.concurrent.Executors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Configuration
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.annotation.EnableTransactionManagement
import org.springframework.transaction.support.TransactionTemplate

/**
 * 옛 설정집 Fork 따라가기 → 분리 → 원작 변경 반영을 실제 worldlegacy 스키마로 돈다(DEC-34·37, N3).
 * Content가 넘기는 문맥([LegacyWorldContext])을 테스트가 만든다: Fork 회차 id에 원작 설정 범위의 끝 회차가 없으면 World는 409이고(N2),
 * Content가 그 회차를 확보해 넘기면 분리된다. Content 효과 단계가 실패해 같은 문맥으로 다시 써도 행이 늘지 않는다(N4).
 */
@EnabledIfEnvironmentVariable(named = "TEST_WORLDSTUDIO_DATABASE_URL", matches = ".+")
class LegacyWorldForkPostgresTest {
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    class Tx

    private fun context(db: WorldStudioPostgresFixture) = AnnotationConfigApplicationContext().apply {
        beanFactory.registerSingleton("dataSource", DriverManagerDataSource(db.url, System.getenv("TEST_WORLDSTUDIO_DATABASE_USER"), System.getenv("TEST_WORLDSTUDIO_DATABASE_PASSWORD")))
        register(Tx::class.java, LegacyWorldConfig::class.java, WorldService::class.java)
        refresh()
    }

    private val sourceEpisodes = (1..3).associate { "s$it" to EpisodeBound("src", it) }
    private val source = LegacyWorldContext("src", "author", "원작", "srcw", episodes = sourceEpisodes, episodeIds = (1..3).associateWith { "s$it" })

    /** 1화 기준 Fork. Content는 1·2화를 만들었고, [extra]는 분리 전에 Content가 확보한 회차다. */
    private fun following(revision: Int = 0, extra: Int? = null): LegacyWorldContext {
        val own = (1..2) + listOfNotNull(extra)
        return LegacyWorldContext(
            "fork", "reader", "포크", "srcw", mode = "following", forkRevision = revision,
            sourceWorldId = "srcw", sourceWorkId = "src", sourceEpisode = 1, sourceVersion = 1,
            episodes = sourceEpisodes + own.associate { "f$it" to EpisodeBound("fork", it) },
            episodeIds = own.associateWith { "f$it" },
        )
    }

    private fun WorldService.saved(ctx: LegacyWorldContext, sid: String, setting: SettingPayload): LegacyWorldContext {
        val world = read(ctx)
        val draft = saveDraft(ctx, sid, SettingRequest(world.revision, setting, world.sourceToken))
        val id = draft.response.drafts.single().id
        commit(ctx, id, draft.response.revision)
        return ctx
    }

    private fun count(db: WorldStudioPostgresFixture, sql: String) = db.connect().use { rows(it, sql).single().toInt() }

    @Test fun `following fork detaches with the episodes Content reserved and applies a source correction once`() {
        WorldStudioPostgresFixture("legacy").use { db -> context(db).use { app ->
            val worlds = app.getBean(WorldService::class.java)
            worlds.ensure("srcw", EnsureLegacyWorldRequest("author", "원작 설정집"))
            worlds.saved(source, "new", SettingPayload(name = "규칙", content = "처음", visibility = "public", fromEpisode = 1, toEpisode = 3))
            val rule = worlds.read(source).settings.single().id

            val view = worlds.read(following())
            assertEquals("following" to listOf("처음"), view.mode to view.settings.map { it.content })
            val edit = SettingRequest(view.revision, SettingPayload(name = "내 설정", content = "분기", fromEpisode = 1), view.sourceToken)

            // N2: Fork에 3화가 없으면 원작 범위(1~3화)를 복사할 수 없다. 아무것도 남기지 않는다.
            val missing = assertThrows(ContentFailure::class.java) { worlds.saveDraft(following(), "new", edit) }
            assertEquals(409, missing.status)
            assertEquals(0, count(db, "SELECT count(*) FROM worldlegacy.world WHERE id='fork'"))

            val detached = worlds.saveDraft(following(extra = 3), "new", edit)
            assertEquals("independent", detached.response.mode)
            assertTrue(detached.effects.detached)
            assertEquals(1, detached.effects.sourceSettings.size)
            assertEquals(1, count(db, "SELECT count(*) FROM worldlegacy.setting_visibility_range WHERE end_episode_id='f3'"))
            // Content 회차 삭제·순서 후보가 한 번에 묻는 참조 회차(시작·끝 모두, L-b).
            assertEquals(setOf("f1", "f3"), worlds.referencedEpisodes(listOf("f1", "f2", "f3", "none")))
            val versions = "SELECT count(*) FROM worldlegacy.setting_version v JOIN worldlegacy.setting_document d ON d.id=v.setting_document_id WHERE d.world_id='fork'"
            val documents = "SELECT count(*) FROM worldlegacy.setting_document WHERE world_id='fork'"
            val before = count(db, versions) to count(db, documents)

            // N4: Content 효과 단계가 실패하면 Content는 아직 following·revision 0이다. 같은 요청을 다시 보내도 같은 상태로 수렴한다.
            val retried = worlds.saveDraft(following(extra = 3), "new", edit)
            assertEquals(detached.response.drafts.map { it.id }, retried.response.drafts.map { it.id })
            assertEquals(before, count(db, versions) to count(db, documents))
            assertEquals(1, count(db, "SELECT count(*) FROM worldlegacy.setting_draft d JOIN worldlegacy.setting_document doc ON doc.id=d.setting_document_id WHERE doc.world_id='fork'"))

            val independent = following(extra = 3).copy(mode = "independent", forkRevision = retried.effects.forkRevision,
                sourceSnapshotVersionIds = retried.effects.sourceSettings.map { it.settingVersionId })
            worlds.commit(independent, retried.response.drafts.single().id, retried.response.revision)
            worlds.saved(source, rule, SettingPayload(name = "규칙", content = "정정", visibility = "public", fromEpisode = 1, toEpisode = 3))

            val pending = worlds.read(independent)
            assertEquals(listOf("처음"), pending.settings.filter { it.id == rule }.map { it.content })
            val change = pending.changes.single()
            val applied = worlds.applySourceChange(independent, ChangeRequest(pending.revision, change.id, "apply"))
            assertEquals(listOf("정정"), applied.response.settings.filter { it.id == rule }.map { it.content })
            val afterApply = count(db, versions)
            // Content가 결정을 기록하기 전에 실패해 같은 변경을 다시 반영해도 버전이 늘지 않는다.
            worlds.applySourceChange(independent, ChangeRequest(applied.response.revision, change.id, "apply"))
            assertEquals(afterApply, count(db, versions))
            // Content가 결정을 기록한 뒤에는 World가 다시 반영을 거절한다.
            val decided = independent.copy(decisions = mapOf(change.id to "apply"))
            assertEquals(409, assertThrows(ContentFailure::class.java) {
                worlds.applySourceChange(decided, ChangeRequest(worlds.read(decided).revision, change.id, "apply"))
            }.status)
            // 태그·origin 복사: 분리한 원작 설정은 원작 버전을 origin으로 가진다.
            assertEquals(1, count(db, "SELECT count(*) FROM worldlegacy.setting_origin o JOIN worldlegacy.setting_document d ON d.id=o.setting_document_id WHERE d.world_id='fork'"))
        } }
    }

    @Test fun `a concurrent write to the same world is an optimistic lock conflict answered with 409`() {
        WorldStudioPostgresFixture("legacy").use { db -> context(db).use { app ->
            val worlds = app.getBean(WorldService::class.java)
            val repository = app.getBean(WorldRepository::class.java)
            val tx = app.getBean("legacyWorldTransactions", TransactionTemplate::class.java)
            worlds.ensure("srcw", EnsureLegacyWorldRequest("author", "원작 설정집"))
            val pool = Executors.newSingleThreadExecutor()
            try {
                assertThrows(OptimisticLockingFailureException::class.java) {
                    tx.executeWithoutResult {
                        val stale = repository.findById("srcw").orElseThrow()
                        // 다른 요청이 그 사이 같은 세계관을 저장한다.
                        pool.submit { worlds.saved(source, "new", SettingPayload(name = "규칙", content = "먼저", fromEpisode = 1)) }.get()
                        stale.description = "늦은 쓰기"
                        repository.saveAndFlush(stale)
                    }
                }
            } finally { pool.shutdownNow() }
            assertEquals(listOf("먼저"), worlds.read(source).settings.map { it.content })
            val controller = InternalLegacyWorldPortController(worlds, org.mockito.Mockito.mock(WorldCheckpointService::class.java))
            assertEquals(409, controller.concurrentWrite().statusCode.value())
        } }
    }
}
