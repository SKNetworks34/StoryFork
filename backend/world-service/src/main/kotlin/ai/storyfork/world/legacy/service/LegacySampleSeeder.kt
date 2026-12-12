package ai.storyfork.world.legacy.service

import ai.storyfork.world.client.WorkAccessClient
import javax.sql.DataSource
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.core.annotation.Order
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component

/**
 * 옛 설정집 샘플(`legacy-sample-world.sql`, load.py가 CSV에서 렌더). Flyway 마이그레이션이 아니라서 world-service가
 * Content보다 먼저 떠도 '적용됨'으로 굳지 않는다. Content V16이 샘플 작품을 예약했을 때만(world-port, WorldStudio 샘플과 같은 예약)
 * 기동마다 시도하고, 스크립트는 샘플 세계관이 이미 있으면 아무것도 하지 않는다(N8). Content 표는 읽지 않는다.
 */
@Component
@ConditionalOnProperty(name = ["app.worldstudio.sample-world-link-enabled"], havingValue = "true")
class LegacySampleSeeder(private val access: WorkAccessClient, private val source: DataSource) {
    private val log = LoggerFactory.getLogger(LegacySampleSeeder::class.java)

    // SQL 한 번이라 오래 걸리는 SampleWorldSeeder(@Order(-1))보다 먼저 돈다.
    @EventListener(ApplicationReadyEvent::class)
    @Order(-2)
    fun seed() {
        val reserved = try { access.sampleWorldReservations() }
            catch (e: Exception) { log.error("샘플 예약 목록 읽기 실패, 옛 설정집 샘플은 다음 기동에 다시 시도: {}: {}", e.javaClass.simpleName, e.message); return }
        if (reserved.isEmpty()) return
        try { seedLegacySample(source) }
        catch (e: Exception) { log.error("옛 설정집 샘플 적재 실패: {}: {}", e.javaClass.simpleName, e.message) }
    }
}

/** 한 TX로 worldlegacy에 샘플을 넣는다. 이미 넣었으면 스크립트가 바로 끝난다. */
internal fun seedLegacySample(source: DataSource) {
    val script = ClassPathResource("legacy-sample-world.sql").inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    source.connection.use { c ->
        c.autoCommit = false
        try {
            c.createStatement().use { it.execute("SET LOCAL search_path TO worldlegacy"); it.execute(script) }
            c.commit()
        } catch (e: Exception) {
            c.rollback()
            throw e
        }
    }
}
