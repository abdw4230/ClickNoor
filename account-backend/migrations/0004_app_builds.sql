CREATE TABLE IF NOT EXISTS app_builds (
  build_id TEXT PRIMARY KEY CHECK(length(build_id)=6),
  version_code INTEGER NOT NULL DEFAULT 0,
  version_name TEXT NOT NULL DEFAULT '',
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
