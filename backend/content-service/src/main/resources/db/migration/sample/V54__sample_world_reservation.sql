-- Content-only sample world reservation (V16 callback). worldstudio rows are created by world-service.
CREATE TABLE IF NOT EXISTS sample_world_reservation (
    world_id uuid PRIMARY KEY,
    work_id text NOT NULL,
    owner_id text NOT NULL
);
