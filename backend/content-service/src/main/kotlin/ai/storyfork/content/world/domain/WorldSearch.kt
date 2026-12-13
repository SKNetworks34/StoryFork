package ai.storyfork.content.world.domain

/** 공개 세계관·설정 카드 검색(#505)의 검색어다. 앞뒤 공백을 자르고, 없거나 공백뿐이면 null(검색하지 않음)이다. */
fun searchTerm(q: String?): String? = q?.trim()?.takeIf { it.isNotEmpty() }
