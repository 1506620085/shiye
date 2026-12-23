CREATE INDEX items_trash ON items(deleted_at DESC,id DESC) WHERE deleted_at IS NOT NULL;

-- 关系变更和回收任务同时提交。后台任务只处理已经解除引用的对象。
CREATE TABLE asset_cleanup (
    asset_id uuid PRIMARY KEY REFERENCES assets(id) ON DELETE CASCADE,
    due_at timestamptz NOT NULL DEFAULT now()+interval '30 days',
    attempts integer NOT NULL DEFAULT 0
);
CREATE INDEX asset_cleanup_due ON asset_cleanup(due_at);
