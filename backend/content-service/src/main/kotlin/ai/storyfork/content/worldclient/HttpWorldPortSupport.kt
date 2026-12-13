package ai.storyfork.content.worldclient

import ai.storyfork.content._common.exception.ContentFailure
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.json.JsonMapper

/** World 연결 실패·타임아웃·디코딩 실패·빈 body는 502. */
internal fun worldPortFailure(error: ResourceAccessException): Nothing =
    throw ContentFailure(502, "World 연동에 실패했습니다.")

/**
 * World HTTP 상태 매핑(HttpWorkLinkClient와 같음).
 * 401·403(서비스 토큰)은 502. 404·409·422는 그대로 두고 body의 code·detail을 살린다.
 */
internal fun mapWorldStatus(status: Int, body: String?): Nothing {
    val mapped = when (status) {
        401, 403 -> 502
        else -> status
    }
    if (mapped == 502) throw ContentFailure(502, "World 연동에 실패했습니다.")
    val parsed = parseWorldError(body)
    val detail = parsed?.detail?.takeIf { it.isNotBlank() } ?: when (mapped) {
        404 -> "찾을 수 없습니다."
        409 -> "충돌이 발생했습니다."
        422 -> "입력을 확인해 주세요."
        else -> "World 연동에 실패했습니다."
    }
    throw ContentFailure(mapped, detail, parsed?.code)
}

internal fun <T> callWorld(block: () -> T): T = try {
    block()
} catch (e: ResourceAccessException) {
    worldPortFailure(e)
} catch (e: RestClientResponseException) {
    mapWorldStatus(e.statusCode.value(), e.responseBodyAsString)
} catch (_: RestClientException) {
    throw ContentFailure(502, "World 연동에 실패했습니다.")
} catch (_: NullPointerException) {
    throw ContentFailure(502, "World 연동에 실패했습니다.")
}

private data class WorldErrorBody(val detail: String? = null, val code: String? = null)

private val errorMapper = JsonMapper.builder().build()

private fun parseWorldError(body: String?): WorldErrorBody? {
    if (body.isNullOrBlank()) return null
    return try {
        errorMapper.readValue(body, WorldErrorBody::class.java)
    } catch (_: Exception) {
        // WorldStudioErrorResponse는 code가 앞이다. detail만 문자열로 쓸 수 있으면 그걸 쓴다.
        WorldErrorBody(detail = body.takeIf { !it.trimStart().startsWith("{") })
    }
}
