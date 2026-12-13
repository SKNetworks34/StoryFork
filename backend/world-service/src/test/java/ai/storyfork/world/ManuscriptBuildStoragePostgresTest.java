package ai.storyfork.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;
import static ai.storyfork.world.WorldStudioPostgresFixture.*;

/** World 전용 DB: Content preprocessing_job 없이 불변·완료 무결성만 검증(#71). */
@EnabledIfEnvironmentVariable(named="TEST_WORLDSTUDIO_DATABASE_URL", matches=".+")
class ManuscriptBuildStoragePostgresTest {
    @Test void inputResultsAndReservedPayloadCannotBeRewritten() throws Exception {
        try (var db = new WorldStudioPostgresFixture("independent")) {
            db.studio().migrate();
            try (var c = db.connect()) {
                c.setAutoCommit(false);
                var world=id(); var job=id(); var step=id(); var result=id();
                var hash="a".repeat(64); var owner=id();
                sql(c,"INSERT INTO worldstudio.world(id,owner_subject) VALUES ('"+world+"','"+owner+"')");
                sql(c,"INSERT INTO worldstudio.manuscript_build_job(id,work_id,world_id,owner_subject,request_key,request_hash,manifest,status) VALUES ('"+job+"','work-qa','"+world+"','"+owner+"','same-key','"+hash+"','{\"episodes\":[{\"number\":1},{\"number\":2}]}','queued')");
                rejects(c,"23514","UPDATE worldstudio.manuscript_build_job SET manifest='{\"episodes\":[1,2,3]}' WHERE id='"+job+"'");
                sql(c,"UPDATE worldstudio.manuscript_build_job SET status='running' WHERE id='"+job+"'");
                sql(c,"INSERT INTO worldstudio.manuscript_build_result(id,job_id,kind,episode,content,content_hash) VALUES ('"+result+"','"+job+"','extraction',1,'{\"quote\":\"원문\"}','"+hash+"')");
                rejects(c,"23505","INSERT INTO worldstudio.manuscript_build_result(id,job_id,kind,episode,content,content_hash) VALUES ('"+id()+"','"+job+"','extraction',1,'{}','"+hash+"')");
                rejects(c,"23514","UPDATE worldstudio.manuscript_build_result SET content='{}' WHERE id='"+result+"'");
                rejects(c,"23514","DELETE FROM worldstudio.manuscript_build_result WHERE id='"+result+"'");
                sql(c,"INSERT INTO worldstudio.manuscript_build_load_step(id,job_id,sequence,request_payload,request_hash,status) VALUES ('"+step+"','"+job+"',1,'{\"replace\":false,\"key\":\"stable\"}','"+hash+"','prepared')");
                rejects(c,"23514","UPDATE worldstudio.manuscript_build_load_step SET request_payload='{\"replace\":false,\"key\":\"different\"}' WHERE id='"+step+"'");
                rejects(c,"23514","UPDATE worldstudio.manuscript_build_load_step SET status='applied' WHERE id='"+step+"'");
                sql(c,"UPDATE worldstudio.manuscript_build_load_step SET status='unknown' WHERE id='"+step+"'");
                sql(c,"UPDATE worldstudio.manuscript_build_load_step SET status='applied',receipt='{\"draftRevision\":1}' WHERE id='"+step+"'");
                rejects(c,"23514","UPDATE worldstudio.manuscript_build_load_step SET receipt='{\"draftRevision\":2}' WHERE id='"+step+"'");
                // Content 표 없이 status 전환·결과 저장이 가능(V21: publish→Content 트리거 제거).
                sql(c,"INSERT INTO worldstudio.manuscript_build_result(id,job_id,kind,episode,content,content_hash) VALUES ('"+id()+"','"+job+"','extraction',2,'{\"quote\":\"2\"}','"+hash+"')");
                sql(c,"UPDATE worldstudio.manuscript_build_job SET status='completed' WHERE id='"+job+"'");
                c.commit();
            }
            try (var c=db.connect()) {
                assertEquals(java.util.List.of("2"),rows(c,"SELECT count(*) FROM worldstudio.manuscript_build_result"));
                assertEquals(java.util.List.of("stable"),rows(c,"SELECT request_payload->>'key' FROM worldstudio.manuscript_build_load_step"));
                assertEquals(java.util.List.of("1"),rows(c,"SELECT receipt->>'draftRevision' FROM worldstudio.manuscript_build_load_step"));
                assertEquals(java.util.List.of("completed"),rows(c,"SELECT status FROM worldstudio.manuscript_build_job"));
            }
        }
    }

    /** 발행 회차 업데이트 작업(V16): 완료된 최초 구축 옆에 접수되고, 기준 초안은 claim 때 쓰며, 불변 입력은 그대로 지킨다. */
    @Test void updateJobsCoexistWithACompletedInitialJobAndFixTheirBasisAtClaim() throws Exception {
        try (var db = new WorldStudioPostgresFixture("independent")) {
            db.studio().migrate();
            try (var c = db.connect()) {
                c.setAutoCommit(false);
                var world=id(); var initial=id(); var update=id(); var owner=id(); var hash="a".repeat(64);
                sql(c,"INSERT INTO worldstudio.world(id,owner_subject) VALUES ('"+world+"','"+owner+"')");
                sql(c,"INSERT INTO worldstudio.manuscript_build_job(id,work_id,world_id,owner_subject,request_key,request_hash,manifest,status,kind) VALUES ('"+initial+"','work-qa','"+world+"','"+owner+"','initial-key','"+hash+"','{\"episodes\":[{\"number\":1},{\"number\":2}]}','queued','initial')");
                sql(c,"INSERT INTO worldstudio.manuscript_build_result(id,job_id,kind,episode,content,content_hash) VALUES ('"+id()+"','"+initial+"','extraction',1,'{}','"+hash+"')");
                sql(c,"INSERT INTO worldstudio.manuscript_build_result(id,job_id,kind,episode,content,content_hash) VALUES ('"+id()+"','"+initial+"','extraction',2,'{}','"+hash+"')");
                sql(c,"INSERT INTO worldstudio.manuscript_build_load_step(id,job_id,sequence,request_payload,request_hash,status,receipt) VALUES ('"+id()+"','"+initial+"',1,'{\"replace\":false}','"+hash+"','applied','{\"ok\":true}')");
                sql(c,"UPDATE worldstudio.manuscript_build_job SET status='completed' WHERE id='"+initial+"'");
                sql(c,"INSERT INTO worldstudio.manuscript_build_job(id,work_id,world_id,owner_subject,request_key,request_hash,manifest,status,kind) VALUES ('"+update+"','work-qa','"+world+"','"+owner+"','publish:ev','"+hash+"','{\"episodes\":[{\"number\":3}]}','queued','update')");
                rejects(c,"23514","INSERT INTO worldstudio.manuscript_build_job(id,work_id,world_id,owner_subject,request_key,request_hash,manifest,status,kind) VALUES ('"+id()+"','work-qa','"+world+"','"+owner+"','other-key','"+hash+"','{\"episodes\":[{\"number\":3}]}','queued','other')");
                rejects(c,"23514","UPDATE worldstudio.manuscript_build_job SET manifest='{\"episodes\":[{\"number\":4}]}' WHERE id='"+update+"'");
                sql(c,"UPDATE worldstudio.manuscript_build_job SET status='running' WHERE id='"+update+"'");
                sql(c,"UPDATE worldstudio.manuscript_build_job SET basis='{\"draftRevision\":5}' WHERE id='"+update+"'");
                rejects(c,"23514","UPDATE worldstudio.manuscript_build_job SET basis='[1]' WHERE id='"+update+"'");
                assertEquals(java.util.List.of("update|running"),rows(c,"SELECT kind||'|'||status FROM worldstudio.manuscript_build_job WHERE id='"+update+"'"));
                assertEquals(java.util.List.of("5"),rows(c,"SELECT basis->>'draftRevision' FROM worldstudio.manuscript_build_job WHERE id='"+update+"'"));
                // 완료 무결성: extraction·applied load_step 없으면 completed 거부.
                rejects(c,"23514","UPDATE worldstudio.manuscript_build_job SET status='completed' WHERE id='"+update+"'");
                c.commit();
            }
        }
    }
}
