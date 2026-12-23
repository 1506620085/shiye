-- 旧任务缺少摘要时，客户端不会直接复用其分片。
ALTER TABLE upload_parts ADD COLUMN sha256 varchar(64);
