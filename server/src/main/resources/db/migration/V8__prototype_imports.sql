-- 批次与原件分离。即使回收站清理了某件物品，迁移报告仍可追溯来源。
CREATE TABLE import_batches (
    id uuid PRIMARY KEY,
    source_id uuid NOT NULL,
    source_name varchar(60) NOT NULL,
    manifest_hash char(64) NOT NULL,
    skipped_samples integer NOT NULL,
    started_at timestamptz NOT NULL DEFAULT now(),
    rolled_back_at timestamptz
);
CREATE TABLE import_rows (
    batch_id uuid NOT NULL REFERENCES import_batches(id),
    seq integer NOT NULL,
    source_id uuid NOT NULL,
    source_key varchar(80) NOT NULL,
    fingerprint char(64) NOT NULL,
    plan text NOT NULL,
    state text NOT NULL CHECK(state IN
      ('pending','failed','skipped','created','merged','category','reverted','protected','cancelled')),
    item_id uuid,
    message text NOT NULL DEFAULT '',
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(batch_id,seq)
);
-- 对并发批次同一来源实行唯一约束。已回退的物品可从回收站恢复。
CREATE UNIQUE INDEX import_source_once ON import_rows(source_id,source_key)
  WHERE state IN ('created','merged','category','protected','reverted');
CREATE INDEX import_target ON import_rows(item_id) WHERE item_id IS NOT NULL;
CREATE TABLE import_categories (
    batch_id uuid NOT NULL REFERENCES import_batches(id),
    category_id uuid NOT NULL,
    name varchar(32) NOT NULL,
    result text NOT NULL DEFAULT 'created',
    PRIMARY KEY(batch_id,category_id)
);
