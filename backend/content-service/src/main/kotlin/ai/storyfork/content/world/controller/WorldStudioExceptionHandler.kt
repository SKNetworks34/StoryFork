package ai.storyfork.content.world.controller

import ai.storyfork.content.imagegeneration.controller.CoverReferenceController
import ai.storyfork.content.imagegeneration.controller.ImageJobController
import ai.storyfork.content.imagegeneration.controller.ImageJobInternalController
import ai.storyfork.content.preprocessing.controller.PreprocessingController
import ai.storyfork.content.world.service.dto.WorldStudioErrorResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.dao.DataAccessException
import org.springframework.http.ResponseEntity
import org.springframework.transaction.TransactionException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

/** 비공개 입력·SQL·Cypher·드라이버 오류를 응답이나 로그에 노출하지 않는다. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = [
    PreprocessingController::class,
    CoverReferenceController::class, ImageJobController::class, ImageJobInternalController::class,
])
class WorldStudioExceptionHandler {
    @ExceptionHandler(IllegalArgumentException::class)
    fun invalid()=ResponseEntity.status(422).body(WorldStudioErrorResponse("WORLD_INPUT_INVALID","이름·내용 길이, 카드·관계 ID와 입력 값을 확인하세요."))
    @ExceptionHandler(DataAccessException::class,TransactionException::class)
    fun persistence()=ResponseEntity.status(503).body(WorldStudioErrorResponse("WORLD_WRITE_UNCONFIRMED","저장 완료를 확인하지 못했습니다. 입력을 보존하고 동일 요청으로 다시 시도하세요."))
}
