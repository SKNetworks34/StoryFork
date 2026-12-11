package ai.storyfork.world.client

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.dto.WorkWorldLinkResponse
import java.util.UUID
import org.springframework.core.ParameterizedTypeReference
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException

class HttpWorkLinkClient(private val client: RestClient) : WorkLinkClient {
    override fun link(workId: String, owner: String, worldId: UUID?): WorkWorldLinkResponse =
        call {
            client.post().uri("/internal/v1/world-port/works/{workId}/world-link?owner={owner}", workId, owner)
                .body(mapOf("worldId" to worldId)).retrieve().body(WorkWorldLinkResponse::class.java)!!
        }

    override fun linkedWorldId(workId: String, owner: String): UUID? =
        call {
            client.get().uri("/internal/v1/world-port/works/{workId}/world-link?owner={owner}", workId, owner)
                .retrieve().body(WorldIdBody::class.java)?.worldId
        }

    override fun linkedWorkIds(worldIds: Collection<UUID>): Map<UUID, String> {
        if (worldIds.isEmpty()) return emptyMap()
        return call {
            client.get().uri { b ->
                b.path("/internal/v1/world-port/world-links")
                worldIds.forEach { b.queryParam("worldIds", it) }
                b.build()
            }.retrieve().body(object : ParameterizedTypeReference<Map<UUID, String>>() {})!!
        }
    }

    private data class WorldIdBody(val worldId: UUID?)

    private fun <T> call(block: () -> T): T = try {
        block()
    } catch (e: ResourceAccessException) {
        throw contentPortFailure(e)
    } catch (e: RestClientResponseException) {
        mapStatus(e.statusCode.value(), e.responseBodyAsString)
    }
}

/** Content 연결 실패·타임아웃은 502. 서비스 토큰 401/403도 사용자에게 넘기지 않고 502. */
internal fun contentPortFailure(error: ResourceAccessException): Nothing =
    throw ContentFailure(502, "Content 연동에 실패했습니다.")

internal fun mapStatus(status: Int, body: String?): Nothing {
    val mapped = when (status) {
        401, 403 -> 502
        else -> status
    }
    val detail = body?.takeIf { it.isNotBlank() && mapped == status } ?: when (mapped) {
        404 -> "찾을 수 없습니다."
        409 -> "충돌이 발생했습니다."
        502 -> "Content 연동에 실패했습니다."
        else -> "Content 연동에 실패했습니다."
    }
    throw ContentFailure(mapped, detail)
}
