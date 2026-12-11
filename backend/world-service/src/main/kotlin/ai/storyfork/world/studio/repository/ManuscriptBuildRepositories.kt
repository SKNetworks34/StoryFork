package ai.storyfork.world.studio.repository

import ai.storyfork.world.studio.entity.*
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.*
import org.springframework.data.repository.query.Param
import java.util.UUID

interface ManuscriptBuildJobRepository:JpaRepository<ManuscriptBuildJob,UUID> {
    @Query("select j.worldId from ManuscriptBuildJob j where j.id=:id")
    fun worldId(@Param("id") id:UUID):UUID?
    fun findFirstByWorldIdAndStatusIn(worldId:UUID,status:List<String>):ManuscriptBuildJob?
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from ManuscriptBuildJob j where j.id=:id")
    fun lock(@Param("id") id:UUID):ManuscriptBuildJob?

    @Query("select count(b) from ManuscriptBuildJob b where b.worldId=:world and b.status in ('queued','running','loading','unknown')")
    fun countOpen(@Param("world") world: UUID): Long

    @Query("select b from ManuscriptBuildJob b where b.workId=:work and b.worldId=:world and b.status='completed'")
    fun completedBuilds(@Param("work") work: String, @Param("world") world: UUID): List<ManuscriptBuildJob>

    @Query("select b from ManuscriptBuildJob b where b.workId=:work and b.worldId=:world and b.kind='update' and b.status='failed'")
    fun failedUpdates(@Param("work") work: String, @Param("world") world: UUID): List<ManuscriptBuildJob>

    @Query("select count(b)>0 from ManuscriptBuildJob b where b.workId=:work and b.requestKey=:key")
    fun requestKeyExists(@Param("work") work: String, @Param("key") key: String): Boolean

    @Query("""select b from ManuscriptBuildJob b where b.id=:id and b.workId=:work and b.ownerSubject=:owner""")
    fun snapshot(@Param("id") id: UUID, @Param("work") work: String, @Param("owner") owner: UUID): ManuscriptBuildJob?

    @Modifying
    @Query("""update versioned ManuscriptBuildJob b set b.status='queued', b.executionToken=null,
        b.deadline=null, b.failureCode=null where b.id=:id
        and (b.status='failed' or (b.status='running' and b.deadline<=instant))""")
    fun requeueSnapshot(@Param("id") id: UUID): Int

    @Query("select b.id from ManuscriptBuildJob b")
    fun prepJobIds(pageable: Pageable): Page<UUID>

    @Query("select b.id from ManuscriptBuildJob b where b.status in :statuses")
    fun prepJobIdsByStatus(@Param("statuses") statuses: Collection<String>, pageable: Pageable): Page<UUID>
}

/** world 잠금을 기다리기 전에 versioned job Entity를 읽으면 상태 조회도 optimistic 충돌한다. */
internal fun ManuscriptBuildJobRepository.owned(id:UUID,owner:UUID,worlds:StudioWorldRepository):ManuscriptBuildJob {
    val world=worldId(id) ?: throw ai.storyfork.world.domain.WorldNotFound()
    if(worlds.lockAccessible(world,owner)==null) throw ai.storyfork.world.domain.WorldNotFound()
    return (lock(id) ?: throw ai.storyfork.world.domain.WorldNotFound()).also {
        if(it.ownerSubject!=owner && !ai.storyfork.world.auth.config.operatorReading()) throw ai.storyfork.world.domain.WorldNotFound()
    }
}
interface ManuscriptBuildResultRepository:JpaRepository<ManuscriptBuildResult,UUID> {
    fun findByJobIdAndKindAndEpisode(jobId:UUID,kind:String,episode:Int):ManuscriptBuildResult?
    fun findAllByJobIdOrderByEpisode(jobId:UUID):List<ManuscriptBuildResult>
}
interface ManuscriptBuildLoadStepRepository:JpaRepository<ManuscriptBuildLoadStep,UUID> {
    fun findAllByJobIdOrderBySequence(jobId:UUID):List<ManuscriptBuildLoadStep>
    fun existsByJobId(jobId: UUID): Boolean
}
