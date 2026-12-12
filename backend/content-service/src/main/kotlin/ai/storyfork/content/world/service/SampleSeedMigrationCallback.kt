package ai.storyfork.content.world.service

import java.security.MessageDigest
import java.util.UUID
import org.flywaydb.core.api.callback.Callback
import org.flywaydb.core.api.callback.Context
import org.flywaydb.core.api.callback.Event
import org.springframework.core.io.ClassPathResource
import tools.jackson.databind.json.JsonMapper

internal data class SampleWorldManifest(val inputHash: String, val worlds: List<SampleWorld>)
internal fun loadSampleWorlds(mapper: JsonMapper): SampleWorldManifest {
    val bytes = ClassPathResource("sample-worlds.json").inputStream.use { it.readBytes() }
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    val worlds = mapper.readValue(bytes, Array<SampleWorld>::class.java).toList()
    require(worlds.map { it.workId }.distinct().size == worlds.size && worlds.map { it.worldId }.distinct().size == worlds.size)
    return SampleWorldManifest(hash, worlds)
}

/**
 * V16의 같은 트랜잭션에서 비어 있던 Content의 새 샘플만 예약한다.
 * worldstudio 표에는 쓰지 않고 Content [sample_world_reservation]만 남긴다(세계관 행은 world-service 시더).
 */
internal class SampleSeedMigrationCallback(private val mapper: JsonMapper) : Callback {
    private var empty = false
    override fun getCallbackName() = "fresh-sample-worlds"
    override fun supports(event: Event, context: Context?) = context?.migrationInfo?.script == "V16__sample_content.sql" &&
        (event == Event.BEFORE_EACH_MIGRATE || event == Event.AFTER_EACH_MIGRATE)
    override fun canHandleInTransaction(event: Event, context: Context) = true

    override fun handle(event: Event, context: Context) {
        val connection = context.connection
        check(!connection.autoCommit) { "샘플 예약은 마이그레이션 트랜잭션이 필요합니다." }
        if (event == Event.BEFORE_EACH_MIGRATE) {
            connection.createStatement().use { statement ->
                // P3-3: world 표는 world-service 소유. Content는 work만 잠근다.
                statement.execute("LOCK TABLE work IN SHARE ROW EXCLUSIVE MODE")
                statement.executeQuery("SELECT NOT EXISTS (SELECT 1 FROM work)").use { rows ->
                    check(rows.next());empty = rows.getBoolean(1)
                }
            }
            return
        }
        if (!empty) return
        connection.createStatement().use {
            it.execute("""CREATE TABLE IF NOT EXISTS sample_world_reservation (
                world_id uuid PRIMARY KEY, work_id text NOT NULL, owner_id text NOT NULL)""")
        }
        val manifest = loadSampleWorlds(mapper)
        connection.prepareStatement("""INSERT INTO sample_world_reservation (world_id, work_id, owner_id)
            SELECT ?, ?, ? WHERE EXISTS (SELECT 1 FROM work WHERE id = ? AND owner_id = ? AND revision = 0)
            ON CONFLICT (world_id) DO NOTHING""").use { reserved ->
            for (sample in manifest.worlds) {
                reserved.setObject(1, sample.worldId)
                reserved.setString(2, sample.workId)
                reserved.setString(3, sample.ownerId)
                reserved.setString(4, sample.workId)
                reserved.setString(5, sample.ownerId)
                reserved.executeUpdate()
            }
        }
    }
}
