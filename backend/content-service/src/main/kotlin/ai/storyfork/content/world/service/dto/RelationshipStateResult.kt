package ai.storyfork.content.world.service.dto

/** 관계 한 건의 한 회차 값이다(DEC-54): [episode]화부터 [label]·[body]로 바뀌었다. 저장소 응답의 이력과 공개 응답의 `history`가 같이 쓴다. */
data class RelationshipChange(val episode:Int,val label:String,val body:String)
