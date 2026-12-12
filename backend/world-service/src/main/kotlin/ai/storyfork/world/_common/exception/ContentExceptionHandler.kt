package ai.storyfork.world._common.exception

import ai.storyfork.world.attachment.domain.AttachmentFailure
import ai.storyfork.world.auth.client.exception.CoreAuthException
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

/** Content 원본과 같이 HIGHEST. WorldStudioExceptionHandler도 HIGHEST라 겹치지 않는 예외만 맡는다. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = ["ai.storyfork.world"])
class ContentExceptionHandler {
    @ExceptionHandler(ContentFailure::class)
    fun failure(error: ContentFailure): ResponseEntity<ContentErrorResponse> =
        ResponseEntity.status(error.status).contentType(MediaType.APPLICATION_JSON).body(ContentErrorResponse(error.message, error.code))

    @ExceptionHandler(AttachmentFailure::class)
    fun storage(error: AttachmentFailure): ResponseEntity<ContentErrorResponse> =
        ResponseEntity.status(error.status).body(ContentErrorResponse(error.message, error.code))

    @ExceptionHandler(CoreAuthException::class)
    fun core(error: CoreAuthException): ResponseEntity<ContentErrorResponse> =
        ResponseEntity.status(error.status).body(ContentErrorResponse(error.message.orEmpty()))

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun invalid(error: MethodArgumentNotValidException): ResponseEntity<ContentErrorResponse> {
        val status = if (error.bindingResult.fieldErrors.any { it.isBindingFailure }) 400 else 422
        return ResponseEntity.status(status).body(ContentErrorResponse("입력 길이·회차·필수 항목을 확인해 주세요."))
    }

    @ExceptionHandler(HandlerMethodValidationException::class)
    fun invalidParameter(): ResponseEntity<ContentErrorResponse> =
        ResponseEntity.unprocessableContent().body(ContentErrorResponse("입력 길이·회차·필수 항목을 확인해 주세요."))

    @ExceptionHandler(
        MethodArgumentTypeMismatchException::class,
        HttpMessageNotReadableException::class,
        MissingServletRequestParameterException::class,
    )
    fun binding(): ResponseEntity<ContentErrorResponse> =
        ResponseEntity.badRequest().body(ContentErrorResponse("요청 형식과 필수 항목을 확인해 주세요."))
}
