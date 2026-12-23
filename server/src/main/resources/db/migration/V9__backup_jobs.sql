CREATE TABLE backup_jobs (
    id uuid PRIMARY KEY,
    operation text NOT NULL CHECK(operation IN ('backup','verify','rebuild')),
    batch_id uuid,
    scheduled_for date UNIQUE,
    requested_at timestamptz NOT NULL DEFAULT now(),
    started_at timestamptz,
    finished_at timestamptz,
    state text NOT NULL CHECK(state IN ('queued','running','success','failed','cancelled')),
    cancel_requested boolean NOT NULL DEFAULT false,
    phase text NOT NULL DEFAULT '等待执行',
    processed integer NOT NULL DEFAULT 0,
    total integer NOT NULL DEFAULT 0,
    copied_bytes bigint NOT NULL DEFAULT 0,
    error_code text
);
CREATE UNIQUE INDEX one_active_backup ON backup_jobs((1)) WHERE state IN ('queued','running');
CREATE INDEX backup_recent ON backup_jobs(requested_at DESC);
