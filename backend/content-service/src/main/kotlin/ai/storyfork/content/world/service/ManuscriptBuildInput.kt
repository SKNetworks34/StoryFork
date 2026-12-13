package ai.storyfork.content.world.service

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.CharBuffer
import java.security.MessageDigest

/** 구형 manifest의 null 버전은 어떤 버전이 처리됐는지 알 수 없는 회차다. */
data class ManuscriptBuildVersion(val number:Int,val versionId:String?)

internal fun Set<ManuscriptBuildVersion>.blocks(number:Int,versionId:String):Boolean =
    ManuscriptBuildVersion(number,versionId) in this || ManuscriptBuildVersion(number,null) in this

/** 저장 버전의 정확한 사본. hash는 필드별 UTF-8 byte 길이(4-byte big endian)+값의 SHA-256이다. */
data class ManuscriptBuildSource(val number:Int,val episodeId:String,val versionId:String,val title:String,val body:String) {
    init { require(number>0 && episodeId.isNotBlank() && versionId.isNotBlank()) }
    val hash:String get() {
        val digest=MessageDigest.getInstance("SHA-256")
        for(value in listOf(number.toString(),episodeId,versionId,title,body)) {
            val bytes=Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(value))
            digest.update(ByteBuffer.allocate(4).putInt(bytes.remaining()).array())
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}

/** 영속 결과의 완전성 경계. worker 완료 숫자나 이번 재시도 회차만으로 성공을 판단하지 않는다. */
data class ManuscriptBuildInput(val episodes:List<ManuscriptBuildSource>) {
    init {
        require(episodes.isNotEmpty())
        require(episodes.map { it.number }.zipWithNext().all { (a,b)->a<b })
        require(episodes.map { it.episodeId }.distinct().size==episodes.size)
        require(episodes.map { it.versionId }.distinct().size==episodes.size)
    }
}
