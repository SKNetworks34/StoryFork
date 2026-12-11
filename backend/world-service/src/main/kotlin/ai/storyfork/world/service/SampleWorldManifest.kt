package ai.storyfork.world.service

import java.security.MessageDigest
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
