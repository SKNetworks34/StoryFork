package ai.storyfork.content.world.controller

import ai.storyfork.content.world.service.dto.WorldCoverImage
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity

/** 카드·표지 이미지 바이트 응답(캐시 없음, nosniff). */
fun coverImage(cover: WorldCoverImage): ResponseEntity<ByteArray> = ResponseEntity.ok()
    .contentType(MediaType.parseMediaType(cover.contentType)).contentLength(cover.bytes.size.toLong())
    .header(HttpHeaders.CACHE_CONTROL, "private, no-store").header("X-Content-Type-Options", "nosniff").body(cover.bytes)