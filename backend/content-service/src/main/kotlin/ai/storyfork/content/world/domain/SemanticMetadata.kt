package ai.storyfork.content.world.domain

/**
 * 초안 편집 요청의 카드·관계 semanticMetadata가 허용 키·형식을 어긴 입력 오류다(#541, 422 WORLD_INPUT_INVALID).
 * 다른 입력 오류와 달리 메시지를 응답에 그대로 싣는다. 그래서 카드/관계 id·키 이름(호출자가 보낸 글이라 50자로 자름)·고정 이유만 담고 값은 담지 않는다.
 */
class WorldMetadataInvalid(detail: String) : IllegalArgumentException(detail)

/** 카드 semanticMetadata의 최상위 허용 키다. 계약은 docs/design/worldstudio-independent-schema.md의 '초안 semanticMetadata 계약'이고 MCP 도구 설명이 같은 목록을 싣는다. */
val CARD_METADATA_KEYS = listOf("studio", "preprocessing", "manuscriptBuild", "characterDocs", "revealFromEpisode", "importedFrom", "imageId")

/** 관계 semanticMetadata의 최상위 허용 키다. */
val RELATION_METADATA_KEYS = listOf("studio", "preprocessing", "manuscriptBuild", "evidence")
