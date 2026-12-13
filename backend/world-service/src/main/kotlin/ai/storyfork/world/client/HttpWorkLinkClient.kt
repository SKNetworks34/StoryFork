package ai.storyfork.world.client

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.client.dto.WorkWorldLinkResponse
import java.util.UUID
import org.springframework.core.ParameterizedTypeReference
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.json.JsonMapper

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

/**
 * Content HTTP 상태 매핑. 401·403(서비스 토큰)은 502.
 * 그 밖은 상태 유지하고 body의 detail·code를 살린다(평문 body는 detail만).
 */
internal fun mapStatus(status: Int, body: String?): Nothing {
    val mapped = when (status) {
        401, 403 -> 502
        else -> status
    }
    if (mapped == 502) throw ContentFailure(502, "Content 연동에 실패했습니다.")
    val parsed = parseContentError(body)
    val detail = parsed?.detail?.takeIf { it.isNotBlank() } ?: when (mapped) {
        404 -> "찾을 수 없습니다."
        409 -> "충돌이 발생했습니다."
        422 -> "입력을 확인해 주세요."
        else -> "Content 연동에 실패했습니다."
    }
    throw ContentFailure(mapped, detail, parsed?.code)
}

private data class ContentErrorBody(val detail: String? = null, val code: String? = null)

private val contentErrorMapper = JsonMapper.builder().build()

private fun parseContentError(body: String?): ContentErrorBody? {
    if (body.isNullOrBlank()) return null
    return try {
        contentErrorMapper.readValue(body, ContentErrorBody::class.java)
    } catch (_: Exception) {
        ContentErrorBody(detail = body.takeIf { !it.trimStart().startsWith("{") })
    }
}
