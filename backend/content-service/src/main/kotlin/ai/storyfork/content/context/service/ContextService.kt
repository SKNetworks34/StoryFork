package ai.storyfork.content.context.service

import ai.storyfork.content._common.exception.*
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.transaction.support.TransactionTemplate
import ai.storyfork.content.episode.repository.*
import ai.storyfork.content.context.service.dto.*
import ai.storyfork.content.world.service.dto.toDomain
import ai.storyfork.content.world.service.dto.toPayload
import ai.storyfork.content.world.domain.selectSettings
import ai.storyfork.content.context.domain.sourceExcerpts

@Service
@Transactional(transactionManager="contentTransactionManager")
class ContextService(
    private val access: ai.storyfork.content.work.service.WorkAccessService,
    private val world: ai.storyfork.content.world.service.WorldService,
    private val publication: ai.storyfork.content.publication.service.PublicationService,
    private val episodes: EpisodeRepository,
    private val drafts: EpisodeDraftRepository,
    private val mapper: tools.jackson.databind.json.JsonMapper,
    @Qualifier("contentTransactions") private val contentTx: TransactionTemplate,
) {

    /** 잠금 TX에 참여하는 호출부가 미리 읽어 넘기는 World 설정(N1). */
    data class WorldSettings(val following: Boolean, val history: List<ai.storyfork.content.world.domain.Setting>)

    /** World HTTP는 TX·잠금 밖에서만: 이미 TX가 열려 있으면 NEVER가 거절한다. */
    @Transactional(transactionManager="contentTransactionManager", propagation = Propagation.NEVER)
    fun read(id: String,owner: String?,request: ContextRequest): StoryContextResponse = read(id,owner,request,worldSettings(id,request))

    /** 설정을 포함하는 문맥이면 World 설정을 한 번 읽는다. TX·잠금 밖에서 부른다. */
    @Transactional(transactionManager="contentTransactionManager", propagation = Propagation.NEVER)
    fun worldSettings(id: String,request: ContextRequest): WorldSettings? =
        if(!request.includeSettings) null else WorldSettings(world.isFollowingForContext(id),world.historyForContext(id).items.map {it.toDomain()})

    /** World를 부르지 않으므로 호출부 TX에 참여해도 된다. [preRead]는 [worldSettings]로 미리 읽은 값이다. */
    fun read(id: String,owner: String?,request: ContextRequest,preRead: WorldSettings?): StoryContextResponse {
        val basis=request.episode ?: throw ContentFailure(422,"기준 회차를 선택해 주세요.")
        val query=request.query.take(2000)
        val character=request.character.take(80)
        val (w, published, max) = contentTx.execute {
            val w=if(owner==null) access.published(id) else access.own(id,owner)
            val published=publication.publishedEpisodes(id).items.let {if(owner==null) w.readerEpisodes(it) else it}
            val max=publication.nextEpisodeNumber(id)
            checkContent(if(owner==null) published.any {it.number==basis} else basis in 1..max,message="공개 회차 또는 현재 작성 회차를 선택해 주세요.")
            Triple(w, published, max)
        }!!
        val settings=if(!request.includeSettings || preRead==null) emptyList() else
            selectSettings(preRead.history,basis,owner==null || (w.source!=null && preRead.following),character)
        val draft=if(owner!=null && character.isEmpty() && basis==max) {
            episodes.findByWorkIdAndSequence(id,max)?.let {drafts.findById(it.id).orElse(null)?.content} ?: ""
        } else ""
        val budget=48000-draft.length-settings.sumOf {it.content.length+it.name.length+it.evidence.length+it.knownBy.sumOf(String::length)+it.tags.sumOf(String::length)+700}
        checkContent(budget>=0,message="설정과 현재 원고가 문맥 한도를 넘어요. 범위를 좁혀 주세요. 저장본은 보존됩니다.")
        val eligible=published.filter {it.number<=basis}
        val selected=if(character.isEmpty()) eligible.takeLast(3) else emptyList()
        val excerpts=selected.map {e -> ContextEpisodeResponse(e.number,e.version,e.versionId,e.title,e.body.length,
            sourceExcerpts(e.body,minOf(10000,budget/maxOf(1,selected.size)),query).map {ExcerptResponse(it.start,it.end,it.text)})}
        val result=StoryContextResponse(w.title,if(character.isEmpty()) w.summary else "",basis,character,settings.map {it.toPayload()},draft,excerpts,
            SelectionResponse(eligible.sumOf {it.body.length}-excerpts.sumOf {e -> e.excerpts.sumOf {it.text.length}},eligible.size))
        checkContent(mapper.writeValueAsString(result).length<=60000,message="문맥 한도를 넘어요. 회차 또는 인물 범위를 좁혀 주세요.")
        return result
    }

    /** 작성자용 발행 원고. 인가·기준 회차는 [read]와 같고, 초안·기준 회차 뒤 회차는 빼며 번호 순이다. */
    fun manuscripts(id: String, owner: String, episode: Int): List<ManuscriptEpisode> {
        access.own(id, owner)
        val max=publication.nextEpisodeNumber(id)
        checkContent(episode in 1..max, message="공개 회차 또는 현재 작성 회차를 선택해 주세요.")
        return publication.publishedEpisodes(id).items.filter { it.number<=episode }.sortedBy { it.number }
            .map { ManuscriptEpisode(it.number, it.versionId, it.title, it.body) }
    }

}
