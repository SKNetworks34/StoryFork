-- Additive public presentation metadata. No sample data or credentials auto-imported.
-- setting_reading_* 표는 P3-3에서 world-service world/V3로 이관했다.
ALTER TABLE work ADD COLUMN slug text UNIQUE;
ALTER TABLE work ADD COLUMN author_name text NOT NULL DEFAULT '작성자';
ALTER TABLE work ADD COLUMN theme text NOT NULL DEFAULT 'star' CHECK(theme IN ('hanji','star','neon'));
ALTER TABLE work ADD COLUMN hook text NOT NULL DEFAULT '';
ALTER TABLE work ADD COLUMN hanja text;
ALTER TABLE work ADD COLUMN hero_line1 text;
ALTER TABLE work ADD COLUMN hero_line2 text;
ALTER TABLE work ADD COLUMN hero_background text;
