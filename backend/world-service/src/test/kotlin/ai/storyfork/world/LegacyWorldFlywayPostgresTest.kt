package ai.storyfork.world

import ai.storyfork.world.WorldStudioPostgresFixture.rejects
import ai.storyfork.world.WorldStudioPostgresFixture.rows
import ai.storyfork.world.WorldStudioPostgresFixture.sql
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/** 옛 설정집 이력 불변 트리거가 worldlegacy로 옮겨진 뒤에도 동작하는지(이관 전 Content 마이그레이션 테스트의 단언). */
@EnabledIfEnvironmentVariable(named = "TEST_WORLDSTUDIO_DATABASE_URL", matches = ".+")
class LegacyWorldFlywayPostgresTest {
    private fun flyway(db: WorldStudioPostgresFixture) =
        Flyway.configure().dataSource(db.url, System.getenv("TEST_WORLDSTUDIO_DATABASE_USER"), System.getenv("TEST_WORLDSTUDIO_DATABASE_PASSWORD"))
            .locations("classpath:db/migration/world").schemas("worldlegacy").defaultSchema("worldlegacy")
            .table("world_legacy_schema_history").load()

    /** 시스템 스택처럼 Content 작품이 있는 DB에서는 V4 샘플이 실제로 들어간다(V4 리터럴 타입 회귀). */
    @Test fun `the legacy sample seed applies when Content works exist`() {
        WorldStudioPostgresFixture("legacy").use { db ->
            db.connect().use { c -> sql(c, "CREATE TABLE public.work(id varchar(36) PRIMARY KEY); INSERT INTO public.work VALUES ('w')") }
            assertEquals(4, flyway(db).migrate().migrationsExecuted)
            db.connect().use { c -> assertEquals(listOf("11"), rows(c, "SELECT count(*) FROM worldlegacy.world")) }
        }
    }

    @Test fun `legacy setting versions and wiki details stay immutable in the worldlegacy schema`() {
        WorldStudioPostgresFixture("legacy").use { db ->
            assertEquals(4, flyway(db).migrate().migrationsExecuted)
            db.connect().use { c ->
                assertEquals(listOf("0"), rows(c, "SELECT count(*) FROM pg_tables WHERE schemaname='public'"))
                c.autoCommit = false
                sql(c, "SET search_path TO worldlegacy")
                sql(c, "INSERT INTO world(id,owner_id,name) VALUES ('w','owner','세계')")
                sql(c, "INSERT INTO setting_document(id,world_id,logical_id) VALUES ('d','w','s')")
                sql(c, "INSERT INTO setting_visibility_history(id,setting_document_id,revision_no,default_visibility) VALUES ('h','d',0,'public')")
                sql(c, "INSERT INTO setting_version(id,setting_document_id,content_version_id,revision_no,name,category_id,content,evidence,visibility_history_id) VALUES ('v','d','cv',0,'규칙','규칙','원문','','h')")
                sql(c, "INSERT INTO setting_reading_detail(setting_version_id,source_key,wiki_category) VALUES ('v','k','char')")
                rejects(c, "23514", "UPDATE setting_version SET content='덮어쓰기' WHERE id='v'")
                rejects(c, "23514", "DELETE FROM setting_version WHERE id='v'")
                rejects(c, "23514", "UPDATE setting_reading_detail SET color='#000000' WHERE setting_version_id='v'")
                rejects(c, "23514", "DELETE FROM setting_reading_detail WHERE setting_version_id='v'")
                c.rollback()
            }
        }
    }
}
