package ai.storyfork.world.auth.client

import ai.storyfork.world.auth.client.dto.CreditReleasePayload
import ai.storyfork.world.auth.client.dto.CreditReservationResponse
import ai.storyfork.world.auth.client.dto.CreditReservePayload
import ai.storyfork.world.auth.client.dto.CreditSettlePayload
import ai.storyfork.world.auth.client.dto.NicknamesPayload
import ai.storyfork.world.auth.client.dto.NicknamesResponse
import java.util.UUID
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.service.annotation.HttpExchange
import org.springframework.web.service.annotation.PostExchange

/** 사용자 Bearer 확인을 Core에 요청한다. 서비스 자격은 HTTP proxy 설정이 주입한다. */
@HttpExchange(accept = [MediaType.APPLICATION_JSON_VALUE])
interface CoreAuthClient {
    @PostExchange("/internal/v1/auth/verify")
    fun verify(@RequestHeader(HttpHeaders.AUTHORIZATION) authorization: String): VerifiedMemberResponse

    @PostExchange("/internal/v1/members/nicknames", contentType = MediaType.APPLICATION_JSON_VALUE)
    fun nicknames(@RequestBody request: NicknamesPayload): NicknamesResponse

    /** 크레딧 예약·정산·해제. 사용자 Bearer 없이 서비스 자격만 쓰고, 본문이 비어 돌아오면 null이다. */
    @PostExchange("/internal/v1/credits/reservations", contentType = MediaType.APPLICATION_JSON_VALUE)
    fun reserveCredit(@RequestBody request: CreditReservePayload): CreditReservationResponse?

    @PostExchange("/internal/v1/credits/reservations/settle", contentType = MediaType.APPLICATION_JSON_VALUE)
    fun settleCredit(@RequestBody request: CreditSettlePayload): CreditReservationResponse?

    @PostExchange("/internal/v1/credits/reservations/release", contentType = MediaType.APPLICATION_JSON_VALUE)
    fun releaseCredit(@RequestBody request: CreditReleasePayload): CreditReservationResponse?
}

data class VerifiedMemberResponse(val memberId: UUID, val operator: Boolean = false, val credential: String = "session")
