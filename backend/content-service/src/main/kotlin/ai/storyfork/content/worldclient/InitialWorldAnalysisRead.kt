package ai.storyfork.content.worldclient

import ai.storyfork.content.world.service.dto.InitialWorldAnalysisResponse

/** World content-port 분석 응답 래퍼(공개 API의 본문+실패 헤더와 동일 정보). */
data class InitialWorldAnalysisRead(val body: InitialWorldAnalysisResponse, val failureCode: String?)