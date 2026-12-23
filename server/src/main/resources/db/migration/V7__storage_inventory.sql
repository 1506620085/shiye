CREATE TABLE storage_inventory (
    id boolean PRIMARY KEY DEFAULT true CHECK (id),
    requested_at timestamptz,
    finished_at timestamptz,
    last_error boolean NOT NULL DEFAULT false
);
INSERT INTO storage_inventory(id) VALUES(true);
