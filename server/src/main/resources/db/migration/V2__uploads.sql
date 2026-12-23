-- 上传任务 ID 与 asset ID 相同，未绑定的文件不会出现在内容接口。
CREATE TABLE uploads (
    asset_id uuid PRIMARY KEY REFERENCES assets(id) ON DELETE CASCADE,
    storage_upload_id text,
    expires_at timestamptz NOT NULL DEFAULT now() + interval '24 hours'
);
CREATE INDEX uploads_expiry ON uploads(expires_at);
CREATE TABLE upload_parts (
    asset_id uuid NOT NULL REFERENCES uploads(asset_id) ON DELETE CASCADE,
    part_no integer NOT NULL CHECK (part_no > 0),
    etag text NOT NULL,
    size_bytes bigint NOT NULL,
    PRIMARY KEY(asset_id,part_no)
);
