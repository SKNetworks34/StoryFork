package ai.storyfork.content.world

import ai.storyfork.content._common.config.ContentPersistenceConfig
import ai.storyfork.content.world.service.SampleSeedMigrationCallback
import org.springframework.beans.factory.annotation.Value
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Statement
import org.flywaydb.core.api.MigrationInfo
import org.flywaydb.core.api.callback.Context
import org.flywaydb.core.api.callback.Callback
import org.flywaydb.core.api.callback.Event
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.contains
import org.mockito.Mockito.*
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule

class SampleSeedMigrationCallbackTest {
    private val mapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
    private val callback = SampleSeedMigrationCallback(mapper)
    private val context = mock(Context::class.java)
    private val info = mock(MigrationInfo::class.java)
    private val connection = mock(Connection::class.java)
    private val statement = mock(Statement::class.java)
    private val results = mock(ResultSet::class.java)
    private val reserved = mock(PreparedStatement::class.java)

    init {
        `when`(context.migrationInfo).thenReturn(info)
        `when`(info.script).thenReturn("V16__sample_content.sql")
        `when`(context.connection).thenReturn(connection)
        `when`(connection.createStatement()).thenReturn(statement)
        `when`(statement.executeQuery(contains("NOT EXISTS"))).thenReturn(results)
        `when`(results.next()).thenReturn(true)
        `when`(connection.prepareStatement(contains("INSERT INTO sample_world_reservation"))).thenReturn(reserved)
        `when`(reserved.executeUpdate()).thenReturn(1)
    }


    @Test fun `sample reservation is enabled by default as well`() {
        val property = ContentPersistenceConfig::class.java.declaredMethods.single { it.name == "contentEntityManagerFactory" }
            .parameterAnnotations.flatMap { it.toList() }.filterIsInstance<Value>().single().value
        assertEquals("\${app.worldstudio.sample-world-link-enabled:true}", property)
    }

    @Test fun `only V16 is handled inside its migration transaction`() {
        assertTrue(callback.supports(Event.BEFORE_EACH_MIGRATE, context))
        assertTrue(callback.supports(Event.AFTER_EACH_MIGRATE, context))
        assertTrue(callback.canHandleInTransaction(Event.BEFORE_EACH_MIGRATE, context))
        assertFalse(callback.supports(Event.BEFORE_MIGRATE, context))
        `when`(info.script).thenReturn("V15__reading_metadata.sql")
        assertFalse(callback.supports(Event.BEFORE_EACH_MIGRATE, context))
    }

    @Test fun `flyway schema callback discovery permits a null context`() {
        val flywayCallback: Callback = callback
        assertFalse(flywayCallback.supports(Event.CREATE_SCHEMA, null))
    }

    @Test fun `fresh content reserves eleven sample worlds in content tables only`() {
        `when`(results.getBoolean(1)).thenReturn(true)
        callback.handle(Event.BEFORE_EACH_MIGRATE, context)
        callback.handle(Event.AFTER_EACH_MIGRATE, context)
        verify(statement).execute("LOCK TABLE work, world IN SHARE ROW EXCLUSIVE MODE")
        verify(statement).execute(contains("sample_world_reservation"))
        verify(reserved, times(11)).executeUpdate()
        verify(connection, never()).prepareStatement(contains("worldstudio"))
    }

    @Test fun `existing content creates no automatic sample markers`() {
        `when`(results.getBoolean(1)).thenReturn(false)
        callback.handle(Event.BEFORE_EACH_MIGRATE, context)
        callback.handle(Event.AFTER_EACH_MIGRATE, context)
        verifyNoInteractions(reserved)
        verify(connection, never()).prepareStatement(contains("INSERT INTO sample_world_reservation"))
    }

    @Test fun `a nontransactional migration fails closed`() {
        `when`(connection.autoCommit).thenReturn(true)
        assertThrows(IllegalStateException::class.java) { callback.handle(Event.BEFORE_EACH_MIGRATE, context) }
        verifyNoInteractions(reserved)
    }
}
