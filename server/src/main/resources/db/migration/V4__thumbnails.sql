-- 以原件行记录派生任务，已有附件和新建档附件共用同一队列。
ALTER TABLE assets
    ADD COLUMN thumbnail_due_at timestamptz DEFAULT now(),
    ADD COLUMN thumbnail_attempts integer NOT NULL DEFAULT 0;
CREATE INDEX assets_thumbnail_due ON assets(thumbnail_due_at,id)
    WHERE state='attached' AND kind='photo' AND thumbnail_key IS NULL
      AND thumbnail_due_at IS NOT NULL;
