-- Allow real GitHub run numbers (including short values such as 1504) and store per-build notices.
CREATE TABLE IF NOT EXISTS app_builds_new (
  build_id TEXT PRIMARY KEY,
  version_code INTEGER NOT NULL DEFAULT 0,
  version_name TEXT NOT NULL DEFAULT '',
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT OR IGNORE INTO app_builds_new(build_id,version_code,version_name,created_at)
SELECT build_id,version_code,version_name,created_at FROM app_builds;
DROP TABLE app_builds;
ALTER TABLE app_builds_new RENAME TO app_builds;
CREATE TABLE IF NOT EXISTS app_build_messages (
  build_id TEXT PRIMARY KEY,
  message TEXT NOT NULL DEFAULT '',
  enabled INTEGER NOT NULL DEFAULT 0,
  skip_mode TEXT NOT NULL DEFAULT 'skip',
  frequency TEXT NOT NULL DEFAULT 'once',
  starts_at TEXT NOT NULL DEFAULT '',
  ends_at TEXT NOT NULL DEFAULT '',
  link_url TEXT NOT NULL DEFAULT '',
  updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
