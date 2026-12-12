-- World→Content 알림 outbox 멱등 키(D7). 같은 키는 한 번만 저장한다.
ALTER TABLE content_event_outbox ADD COLUMN idempotency_key text;
CREATE UNIQUE INDEX content_event_outbox_idempotency_key ON content_event_outbox (idempotency_key) WHERE idempotency_key IS NOT NULL;
