-- P3-3: 옛 설정집(world·setting_*)은 world-service world_legacy_schema_history.
-- Content는 작품↔옛 설정집 연결(work_world_history)만 소유한다. world_id는 soft 참조.
CREATE TABLE work_world_history (
    id varchar(36) PRIMARY KEY, work_id varchar(36) NOT NULL REFERENCES work(id),
    world_id varchar(36) NOT NULL, revision_no integer NOT NULL,
    changed_at timestamptz NOT NULL DEFAULT now(), UNIQUE(work_id,revision_no), UNIQUE(id,work_id)
);
