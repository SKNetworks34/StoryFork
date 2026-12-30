package ai.storyfork.content.writingai.controller

import ai.storyfork.content.writingai.service.WritingAiService
import ai.storyfork.content.writingai.service.dto.ChatFeedback
import ai.storyfork.content.writingai.service.dto.ChatRename
import ai.storyfork.content.writingai.service.dto.ChatSessionCreated
import ai.storyfork.content.writingai.service.dto.WritingAiRequest
import ai.storyfork.content.writingai.service.dto.WritingAiResponse
import jakarta.validation.Valid
import java.security.Principal
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import tools.jackson.databind.JsonNode

@RestController
internal class WritingAiController(private val service: WritingAiService) {
    /**
     * 작가의 집필 AI 자유 입력(새 턴) 또는 멈춘 실행 이어가기. Writing 결과는 작가가 resume으로 승인할 때만
     * AI가 작가 권한(전달한 Bearer)으로 Content MCP를 통해 회차 초안에 반영한다.
     */
    @PostMapping("/api/v1/works/{id}/writing-ai/orchestrations")
    fun run(@PathVariable id: String, principal: Principal, @RequestHeader(HttpHeaders.AUTHORIZATION) authorization: String,
            @Valid @RequestBody request: WritingAiRequest): WritingAiResponse =
        service.run(id, principal.name, authorization, request)

    /** 새 대화 id를 발급한다. 대화는 첫 메시지를 보낼 때 AI 세이버에 생긴다. */
    @PostMapping("/api/v1/works/{id}/chat/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    fun open(@PathVariable id: String, principal: Principal): ChatSessionCreated = service.open(id, principal.name)

    /** 이 작품에서 내가 나눈 대화 목록(최근 순). */
    @GetMapping("/api/v1/works/{id}/chat/sessions")
    fun sessions(@PathVariable id: String, principal: Principal): JsonNode = service.sessions(id, principal.name)

    /** 대화 제목과 턴별 요청·최종 응답. 승인·입력 대기 중인 턴은 마지막에 waiting으로 있다. */
    @GetMapping("/api/v1/works/{id}/chat/sessions/{threadId}")
    fun history(@PathVariable id: String, @PathVariable threadId: String, principal: Principal): JsonNode =
        service.history(id, principal.name, threadId)

    @PatchMapping("/api/v1/works/{id}/chat/sessions/{threadId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun rename(@PathVariable id: String, @PathVariable threadId: String, principal: Principal, @Valid @RequestBody body: ChatRename) =
        service.rename(id, principal.name, threadId, body.title)

    @DeleteMapping("/api/v1/works/{id}/chat/sessions/{threadId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable id: String, @PathVariable threadId: String, principal: Principal) =
        service.delete(id, principal.name, threadId)

    /**
     * AI가 여는 집필 채팅 SSE(DEC-73)의 실행 본문. 권한·입력을 확인한 결과만 돌려주는 짧은 요청이고 답변은 AI가 화면으로 직접 보낸다.
     * 서비스 토큰과 작가의 Bearer가 모두 있어야 한다. [fromTurn]이 있으면 그 메시지를 고쳐 그 턴부터 다시 실행하는 본문이다.
     */
    @PostMapping("/internal/v1/chat/works/{id}/sessions/{threadId}/messages")
    fun turn(@PathVariable id: String, @PathVariable threadId: String, @RequestParam(required = false) fromTurn: Int?, principal: Principal,
             @Valid @RequestBody request: WritingAiRequest): Map<String, Any?> =
        service.turn(id, principal.name, threadId, request, fromTurn)

    /** index번 메시지와 그 뒤 대화를 지운다. */
    @DeleteMapping("/api/v1/works/{id}/chat/sessions/{threadId}/messages/{index}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun truncate(@PathVariable id: String, @PathVariable threadId: String, @PathVariable index: Int, principal: Principal) =
        service.truncate(id, principal.name, threadId, index)

    /** index번 메시지에 대한 답변의 좋아요·싫어요를 저장한다. feedback이 없으면 취소다. 승인·입력을 기다리는 중이면 409다. */
    @PutMapping("/api/v1/works/{id}/chat/sessions/{threadId}/messages/{index}/feedback")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun feedback(@PathVariable id: String, @PathVariable threadId: String, @PathVariable index: Int, principal: Principal,
                 @Valid @RequestBody body: ChatFeedback) =
        service.feedback(id, principal.name, threadId, index, body.feedback)
}
