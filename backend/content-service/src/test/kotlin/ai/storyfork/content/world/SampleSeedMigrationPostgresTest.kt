package ai.storyfork.content.world

import ai.storyfork.content._common.config.ContentPersistenceConfig
import ai.storyfork.content.world.service.SampleSeedMigrationCallback
import ai.storyfork.content.world.service.loadSampleWorlds
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.util.UUID

/** CI only: V16이 worldstudio 없이 성공하고 Content 예약만 남기는지 확인한다. */
@EnabledIfEnvironmentVariable(named = "TEST_CONTENT_DATABASE_URL", matches = ".+")
class SampleSeedMigrationPostgresTest {
    private val mapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()

    private fun isolated(test: (schema: String, scoped: DriverManagerDataSource, jdbc: JdbcTemplate) -> Unit) {
        val schema = "fresh_sample_" + UUID.randomUUID().toString().replace("-", "")
        val url = System.getenv("TEST_CONTENT_DATABASE_URL")
        val admin = JdbcTemplate(DriverManagerDataSource(url, "content_test", ""))
        val scoped = DriverManagerDataSource(url + (if ('?' in url) "&" else "?") + "currentSchema=" + schema, "content_test", "")
        admin.execute("CREATE SCHEMA $schema")
        try {
            test(schema, scoped, JdbcTemplate(scoped))
        } finally {
            admin.execute("DROP SCHEMA $schema CASCADE")
        }
    }

    private fun flyway(scoped: DriverManagerDataSource, schema: String, target: String? = null, callback: Boolean = true): Flyway {
        val config = Flyway.configure().dataSource(scoped).schemas(schema).defaultSchema(schema)
            .locations(*ContentPersistenceConfig.MIGRATION_LOCATIONS).table("content_schema_history")
            .baselineOnMigrate(true).baselineVersion("0")
        if (callback) config.callbacks(SampleSeedMigrationCallback(mapper))
        if (target != null) config.target(target)
        return config.load()
    }

    @Test fun `fresh V16 reserves only new sample worlds in its own transaction`() = isolated { schema, scoped, jdbc ->
        val migrate = flyway(scoped, schema)
        val worldstudioBefore = jdbc.queryForObject("SELECT to_regclass('worldstudio.world')::text", String::class.java)
        migrate.migrate()
        assertEquals(11, jdbc.queryForObject("SELECT count(*) FROM sample_world_reservation", Int::class.java))
        assertEquals(worldstudioBefore, jdbc.queryForObject("SELECT to_regclass('worldstudio.world')::text", String::class.java))
        val sample = loadSampleWorlds(mapper).worlds.first()
        assertEquals(sample.workId, jdbc.queryForObject("SELECT work_id FROM sample_world_reservation WHERE world_id=?", String::class.java, sample.worldId))
        assertEquals(0, migrate.migrate().migrationsExecuted)
    }

    @Test fun `existing content is never reserved or changed by the callback`() = isolated { schema, scoped, jdbc ->
        flyway(scoped, schema, target = "15", callback = false).migrate()
        jdbc.update("INSERT INTO member(id) VALUES ('owner')")
        jdbc.update("INSERT INTO work(id,owner_id,title,description,origin_kind,revision) VALUES ('existing','owner','사용자 작품','','original',0)")
        flyway(scoped, schema).migrate()
        assertEquals("사용자 작품", jdbc.queryForObject("SELECT title FROM work WHERE id='existing'", String::class.java))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM sample_world_reservation", Int::class.java))
    }

    @Test fun `a failed reservation rolls back the sample migration too`() = isolated { schema, scoped, jdbc ->
        flyway(scoped, schema, target = "15", callback = false).migrate()
        jdbc.execute("CREATE TABLE sample_world_reservation (world_id uuid PRIMARY KEY, work_id text NOT NULL, owner_id text NOT NULL, CHECK (false))")
        assertThrows(FlywayException::class.java) { flyway(scoped, schema).migrate() }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM work", Int::class.java))
    }
}
