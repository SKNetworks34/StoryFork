package ai.storyfork.world.auth.client

import java.util.UUID
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.service.annotation.HttpExchange
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.service.annotation.PostExchange
import ai.storyfork.world.auth.client.dto.NicknamesPayload
import ai.storyfork.world.auth.client.dto.NicknamesResponse

/** 사용자 Bearer 확인을 Core에 요청한다. 서비스 자격은 HTTP proxy 설정이 주입한다. */
@HttpExchange(accept = [MediaType.APPLICATION_JSON_VALUE])
interface CoreAuthClient {
    @PostExchange("/internal/v1/auth/verify")
    fun verify(@RequestHeader(HttpHeaders.AUTHORIZATION) authorization: String): VerifiedMemberResponse

    @PostExchange("/internal/v1/members/nicknames", contentType = MediaType.APPLICATION_JSON_VALUE)
    fun nicknames(@RequestBody request: NicknamesPayload): NicknamesResponse
}

data class VerifiedMemberResponse(val memberId: UUID, val operator: Boolean = false, val credential: String = "session")
