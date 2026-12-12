-- D7 경합: 제한 변경 CAS 및 미완료 Content 알림 재개(P3-2b).
ALTER TABLE worldstudio.world ADD COLUMN restriction_change_id uuid;
ALTER TABLE worldstudio.world ADD COLUMN restriction_changed_at timestamptz;
ALTER TABLE worldstudio.world ADD COLUMN restriction_notify_key text;