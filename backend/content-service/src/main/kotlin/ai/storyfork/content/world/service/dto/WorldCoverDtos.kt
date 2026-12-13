package ai.storyfork.content.world.service.dto

/** 응답 본문으로 그대로 내보내는 표지·카드 이미지 바이트와 형식(image/png·image/jpeg·image/webp)이다. */
class WorldCoverImage(val bytes: ByteArray, val contentType: String)
