package ai.storyfork.world

import ai.storyfork.world.WorldStudioPostgresFixture.rejects
import ai.storyfork.world.WorldStudioPostgresFixture.rows
import ai.storyfork.world.WorldStudioPostgresFixture.sql
import ai.storyfork.world.legacy.service.seedLegacySample
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/** 옛 설정집 마이그레이션(V1~V3)·샘플 시더·이력 불변 트리거가 worldlegacy로 옮겨진 뒤에도 동작하는지(이관 전 Content 마이그레이션 테스트의 단언). */
@EnabledIfEnvironmentVariable(named = "TEST_WORLDSTUDIO_DATABASE_URL", matches = ".+")
class LegacyWorldFlywayPostgresTest {
    private fun flyway(db: WorldStudioPostgresFixture) =
        Flyway.configure().dataSource(db.url, System.getenv("TEST_WORLDSTUDIO_DATABASE_USER"), System.getenv("TEST_WORLDSTUDIO_DATABASE_PASSWORD"))
            .locations("classpath:db/migration/world").schemas("worldlegacy").defaultSchema("worldlegacy")
            .table("world_legacy_schema_history").load()

    private fun source(db: WorldStudioPostgresFixture) = org.springframework.jdbc.datasource.DriverManagerDataSource(
        db.url, System.getenv("TEST_WORLDSTUDIO_DATABASE_USER"), System.getenv("TEST_WORLDSTUDIO_DATABASE_PASSWORD"))

    /**
     * N8: 마이그레이션은 샘플을 넣지 않고 Content 표도 읽지 않는다. 시더 스크립트는 한 번만 넣고, 같은 키의 로컬 행과 작가 수정을 덮지 않는다.
     * N5: 이관 전 Content V16 wiki 샘플 단언(120행, char:카엘 관계 공개 회차, 사건 회차 ≤ 기준 회차).
     */
    @Test fun `the legacy sample seed runs once keeps local rows and holds the wiki sample invariants`() {
        WorldStudioPostgresFixture("legacy").use { db ->
            assertEquals(3, flyway(db).migrate().migrationsExecuted)
            db.connect().use { c ->
                // Content 표가 없는 DB에서도 돈다(시더 스크립트는 worldlegacy만 본다).
                assertEquals(listOf("0", "0"), rows(c, "SELECT count(*) FROM worldlegacy.world UNION ALL SELECT count(*) FROM pg_tables WHERE schemaname='public'"))
                sql(c, "INSERT INTO worldlegacy.setting_tag(id,owner_id,name) VALUES ('d33a36b6-5c8e-3862-9ad2-ca287e55889c','b1b09f26-1c1e-3a11-9bb1-6f0d7927ab44','keep local')")
            }
            seedLegacySample(source(db))
            db.connect().use { c ->
                for ((table, count) in mapOf("world" to 11, "setting_document" to 120, "setting_reading_detail" to 120)) {
                    assertEquals(listOf(count.toString()), rows(c, "SELECT count(*) FROM worldlegacy.$table"), table)
                }
                assertEquals(listOf("keep local"), rows(c, "SELECT name FROM worldlegacy.setting_tag WHERE id='d33a36b6-5c8e-3862-9ad2-ca287e55889c'"))
                assertEquals(listOf("3"), rows(c, "SELECT count(*) FROM worldlegacy.setting_reading_property p JOIN worldlegacy.setting_reading_detail d ON d.setting_version_id=p.setting_version_id WHERE d.source_key='char:카엘' AND p.name='관계' AND p.public_from_episode=2"))
                assertTrue(rows(c, "SELECT count(*) FROM worldlegacy.setting_reading_property WHERE public_from_episode IS NULL").single().toInt() > 0)
                // 시작 회차 쪽 불변식은 회차가 Content라 CSV로 본다(test_import.test_wiki_samples_never_reveal_beyond_their_source_basis).
                assertEquals(listOf("0"), rows(c, "SELECT count(*) FROM worldlegacy.setting_reading_detail d JOIN worldlegacy.setting_version v ON v.id=d.setting_version_id JOIN worldlegacy.setting_visibility_range r ON r.visibility_history_id=v.visibility_history_id WHERE d.source_basis_episode IS NOT NULL AND d.event_episode>d.source_basis_episode"))
                // 작가가 문서 태그를 지운 뒤 다시 기동해도 샘플이 되살리지 않는다.
                sql(c, "DELETE FROM worldlegacy.setting_document_tag WHERE ctid IN (SELECT ctid FROM worldlegacy.setting_document_tag LIMIT 1)")
            }
            val tags = db.connect().use { c -> rows(c, "SELECT count(*) FROM worldlegacy.setting_document_tag") }
            seedLegacySample(source(db))
            db.connect().use { c ->
                assertEquals(tags, rows(c, "SELECT count(*) FROM worldlegacy.setting_document_tag"))
                assertEquals(listOf("11"), rows(c, "SELECT count(*) FROM worldlegacy.world"))
            }
        }
    }

    /** M7·N5: 이력 표 setting_version과 wiki 상세 6개 표(상세·속성·별칭·참여자·링크·지식)는 수정·삭제를 거부한다. */
    @Test fun `legacy setting versions and wiki details stay immutable in the worldlegacy schema`() {
        WorldStudioPostgresFixture("legacy").use { db ->
            assertEquals(3, flyway(db).migrate().migrationsExecuted)
            db.connect().use { c ->
                assertEquals(listOf("0"), rows(c, "SELECT count(*) FROM pg_tables WHERE schemaname='public'"))
                c.autoCommit = false
                sql(c, "SET search_path TO worldlegacy")
                sql(c, "INSERT INTO world(id,owner_id,name) VALUES ('w','owner','세계')")
                sql(c, "INSERT INTO setting_document(id,world_id,logical_id) VALUES ('d','w','s')")
                sql(c, "INSERT INTO setting_visibility_history(id,setting_document_id,revision_no,default_visibility) VALUES ('h','d',0,'public')")
                sql(c, "INSERT INTO setting_version(id,setting_document_id,content_version_id,revision_no,name,category_id,content,evidence,visibility_history_id) VALUES ('v','d','cv',0,'규칙','규칙','원문','','h')")
                sql(c, "INSERT INTO setting_reading_detail(setting_version_id,source_key,wiki_category) VALUES ('v','k','char')")
                sql(c, "INSERT INTO setting_reading_property(setting_version_id,position,episode,name,value) VALUES ('v',0,1,'관계','동료')")
                sql(c, "INSERT INTO setting_reading_alias(setting_version_id,position,alias) VALUES ('v',0,'별칭')")
                sql(c, "INSERT INTO setting_reading_participant(setting_version_id,position,name) VALUES ('v',0,'참여자')")
                sql(c, "INSERT INTO setting_reading_link(setting_version_id,position,target_logical_id,kind) VALUES ('v',0,'s','related')")
                sql(c, "INSERT INTO setting_reading_knowledge(setting_version_id,position,content,known_at) VALUES ('v',0,'지식',1)")
                rejects(c, "23514", "UPDATE setting_version SET content='덮어쓰기' WHERE id='v'")
                rejects(c, "23514", "DELETE FROM setting_version WHERE id='v'")
                rejects(c, "23514", "UPDATE setting_reading_detail SET color='#000000' WHERE setting_version_id='v'")
                for (table in listOf("setting_reading_property", "setting_reading_alias", "setting_reading_participant", "setting_reading_link", "setting_reading_knowledge", "setting_reading_detail")) {
                    val change = if (table == "setting_reading_detail") "source_key='x'" else "position=position"
                    rejects(c, "23514", "UPDATE $table SET $change WHERE setting_version_id='v'")
                    rejects(c, "23514", "DELETE FROM $table WHERE setting_version_id='v'")
                }
                c.rollback()
            }
        }
    }
}
