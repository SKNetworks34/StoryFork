package ai.storyfork.core.auth.controller

import ai.storyfork.core.auth.service.ApiKeyService
import ai.storyfork.core.auth.service.dto.ApiKeyCreateRequest
import ai.storyfork.core.auth.service.dto.ApiKeyIssuedResponse
import ai.storyfork.core.auth.service.dto.ApiKeyItemResponse
import jakarta.validation.Valid
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

/** 로그인한 회원의 MCP용 API Key 발급·목록·폐기. 키 Bearer로는 호출할 수 없다(세션 JWT만). */
@RestController
class ApiKeyController(private val keys: ApiKeyService) {
    private fun member(jwt: Jwt): UUID = try {
        UUID.fromString(jwt.subject)
    } catch (_: IllegalArgumentException) {
        throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
    }

    /** 이름을 받아 새 키를 발급한다. 원문은 이 응답에만 실린다. 활성 키 5개 초과는 409 API_KEY_LIMIT. */
    @PostMapping("/api/v1/me/api-keys")
    @ResponseStatus(HttpStatus.CREATED)
    fun issue(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody request: ApiKeyCreateRequest): ApiKeyIssuedResponse =
        keys.issue(member(jwt), request)

    /** 폐기되지 않은 키 목록(원문·해시 없음). */
    @GetMapping("/api/v1/me/api-keys")
    fun list(@AuthenticationPrincipal jwt: Jwt): List<ApiKeyItemResponse> = keys.list(member(jwt))

    /** 본인 키를 즉시 폐기한다. 없거나 남의 키면 404. */
    @DeleteMapping("/api/v1/me/api-keys/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(@AuthenticationPrincipal jwt: Jwt, @PathVariable id: UUID) = keys.revoke(member(jwt), id)
}
