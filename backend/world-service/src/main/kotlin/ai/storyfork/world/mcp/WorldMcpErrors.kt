package ai.storyfork.world.mcp

import ai.storyfork.world._common.exception.ContentFailure
import ai.storyfork.world.auth.client.exception.CoreAuthException
import ai.storyfork.world.controller.WorldStudioExceptionHandler
import ai.storyfork.world.domain.WorldConflict
import ai.storyfork.world.domain.WorldMetadataInvalid
import ai.storyfork.world.domain.WorldNotFound
import ai.storyfork.world.domain.WorldRestoreBlocked
import ai.storyfork.world.domain.WorldStudioFailure
import ai.storyfork.world.service.AnalysisStorageUnconfirmed
import ai.storyfork.world.service.InitialWorldReviewConflict
import ai.storyfork.world.service.dto.WorldStudioErrorResponse
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.http.ResponseEntity
import org.springframework.transaction.TransactionException

private val log = LoggerFactory.getLogger("ai.storyfork.world.mcp.WorldMcpErrors")
private val rest = WorldStudioExceptionHandler()

/** 도구 오류. Spring AI가 `메시지 + 줄바꿈 + 최하위 원인 메시지`로 만들므로 첫 줄은 상태(와 코드), 둘째 줄은 detail이다(Content MCP와 같은 모양). */
class McpToolFailure(val status: Int, val code: String?, detail: String) :
    RuntimeException("HTTP $status" + (code?.let { " $it" } ?: ""), RuntimeException(detail))

private fun ResponseEntity<WorldStudioErrorResponse>.toFailure() = McpToolFailure(statusCode.value(), body!!.code, body!!.detail)

/**
 * 도구 안의 호출을 감싼다. Service 예외가 HTTP를 거치지 않고 올라오므로 REST의 [WorldStudioExceptionHandler]를 그대로 써서 상태·코드·detail을 맞춘다.
 * 그 밖의 예외는 메시지에 입력·원고 본문이 섞일 수 있어 내용 없는 500으로만 알린다.
 */
internal fun <T> worldTool(call: () -> T): T = try {
    call()
} catch (e: McpToolFailure) {
    throw e
} catch (e: WorldStudioFailure) {
    throw rest.failure(e).toFailure()
} catch (e: WorldNotFound) {
    throw rest.missing().toFailure()
} catch (e: WorldConflict) {
    throw rest.conflict().toFailure()
} catch (e: WorldRestoreBlocked) {
    throw rest.restoreBlocked(e).toFailure()
} catch (e: WorldMetadataInvalid) { // IllegalArgumentException의 하위 타입이라 먼저 잡는다.
    throw rest.metadataInvalid(e).toFailure()
} catch (e: InitialWorldReviewConflict) {
    throw rest.reviewConflict(e).toFailure()
} catch (e: AnalysisStorageUnconfirmed) { // REST는 InitialWorldAnalysisController가 답한다.
    throw McpToolFailure(503, "ANALYSIS_STORAGE_UNCONFIRMED", "저장 결과를 확인하지 못했습니다. 동일 키로 조회하고 새 키로 자동 실행하지 마세요.")
} catch (e: IllegalArgumentException) {
    throw rest.invalid().toFailure()
} catch (e: DataAccessException) {
    throw rest.persistence().toFailure()
} catch (e: TransactionException) {
    throw rest.persistence().toFailure()
} catch (e: ContentFailure) {
    throw McpToolFailure(e.status, e.code, e.message)
} catch (e: CoreAuthException) {
    throw McpToolFailure(e.status, e.code, e.message.orEmpty())
} catch (e: Exception) {
    // 메시지·스택 전체에는 입력이 담길 수 있어 예외 종류와 첫 위치만 남긴다.
    log.error("MCP 도구 호출 실패: {} at {}", e.javaClass.name, e.stackTrace.firstOrNull())
    throw McpToolFailure(500, null, "요청을 처리하지 못했어요.")
}
