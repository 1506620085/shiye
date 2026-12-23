-- 空摘要表示既有原件尚未建立基线。原件复核只能比较，不能覆盖原基线。
ALTER TABLE assets ADD COLUMN integrity_checked_at timestamptz,
    ADD COLUMN integrity_issue text,
    ADD COLUMN integrity_due_at timestamptz DEFAULT now();
CREATE INDEX assets_integrity_due ON assets(integrity_due_at,id)
    WHERE state='attached' AND integrity_due_at IS NOT NULL;

-- 仅记录可疑对象。没有数据库归属的对象不能作为自动删除依据。
CREATE TABLE storage_findings (
    object_key text NOT NULL,
    upload_id text NOT NULL DEFAULT '',
    reason text NOT NULL,
    observed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(object_key,upload_id)
);
