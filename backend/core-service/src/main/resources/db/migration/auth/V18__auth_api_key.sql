-- MCP 접속용 개인 API Key. 원문은 저장하지 않고 SHA-256 hex 해시만 둔다.
CREATE TABLE api_key (
    id uuid PRIMARY KEY,
    member_id uuid NOT NULL REFERENCES auth_member(id),
    name varchar(50) NOT NULL,
    prefix varchar(8) NOT NULL,
    secret_hash char(64) NOT NULL,
    created_at timestamptz NOT NULL,
    last_used_at timestamptz,
    revoked_at timestamptz
);

CREATE UNIQUE INDEX api_key_secret_hash_uidx ON api_key(secret_hash);
CREATE INDEX api_key_member_active_idx ON api_key(member_id) WHERE revoked_at IS NULL;
