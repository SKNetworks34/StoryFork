-- #71: Content preprocessing_job 미러 트리거를 제거한다. 완료 무결성 검사만 World에 남긴다.
-- Content는 prep-snapshot pull-refresh로 상태를 읽는다(World→Content push 없음).
DROP TRIGGER IF EXISTS publish_manuscript_job ON worldstudio.manuscript_build_job;
DROP TRIGGER IF EXISTS publish_manuscript_result ON worldstudio.manuscript_build_result;

CREATE OR REPLACE FUNCTION worldstudio.publish_manuscript_build() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    saved_count integer;
BEGIN
    IF TG_TABLE_NAME <> 'manuscript_build_job' THEN
        RETURN NEW;
    END IF;
    SELECT count(*) INTO saved_count FROM worldstudio.manuscript_build_result
      WHERE job_id=NEW.id AND kind='extraction';
    IF NEW.status='completed' AND (
        saved_count<>jsonb_array_length(NEW.manifest->'episodes')
        OR NOT EXISTS (SELECT 1 FROM worldstudio.manuscript_build_load_step WHERE job_id=NEW.id)
        OR EXISTS (SELECT 1 FROM worldstudio.manuscript_build_load_step WHERE job_id=NEW.id AND (status<>'applied' OR receipt IS NULL))
    ) THEN RAISE EXCEPTION 'Missing build receipt or extraction' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER publish_manuscript_job AFTER INSERT OR UPDATE OF status ON worldstudio.manuscript_build_job
FOR EACH ROW EXECUTE FUNCTION worldstudio.publish_manuscript_build();
