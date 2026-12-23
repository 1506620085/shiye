CREATE TABLE categories (
    id uuid PRIMARY KEY,
    name varchar(32) NOT NULL CHECK (btrim(name) <> ''),
    normalized_name text NOT NULL UNIQUE,
    icon_key varchar(48) NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- 分类是空库的基础配置，正式库不插入演示物品。
INSERT INTO categories (id,name,normalized_name,icon_key) VALUES
('00000000-0000-4000-8000-000000000001','厨房电器','厨房电器','CookingPot'),
('00000000-0000-4000-8000-000000000002','生活电器','生活电器','WashingMachine'),
('00000000-0000-4000-8000-000000000003','数码设备','数码设备','Camera'),
('00000000-0000-4000-8000-000000000004','影音娱乐','影音娱乐','Headphones'),
('00000000-0000-4000-8000-000000000005','工具器材','工具器材','Wrench'),
('00000000-0000-4000-8000-000000000006','其他','其他','Box');

CREATE TABLE assets (
    id uuid PRIMARY KEY,
    object_key text NOT NULL UNIQUE,
    original_name varchar(255) NOT NULL,
    kind text NOT NULL CHECK (kind IN ('pdf','photo','video')),
    mime varchar(96) NOT NULL,
    size_bytes bigint NOT NULL CHECK (size_bytes > 0),
    state text NOT NULL CHECK (state IN ('pending','ready','attached','discarding')),
    digest text,
    thumbnail_key text,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE items (
    id uuid PRIMARY KEY,
    category_id uuid NOT NULL REFERENCES categories(id),
    name varchar(64) NOT NULL CHECK (btrim(name) <> ''),
    brand varchar(48) NOT NULL DEFAULT '',
    model varchar(64) NOT NULL DEFAULT '',
    price_fen bigint CHECK (price_fen >= 0),
    purchased_on date,
    warranty_until date,
    retired_on date,
    retire_reason varchar(64),
    cover_asset_id uuid REFERENCES assets(id),
    version bigint NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz,
    CHECK (warranty_until >= purchased_on),
    CHECK (retired_on >= purchased_on),
    CHECK (retired_on IS NOT NULL OR retire_reason IS NULL)
);
CREATE INDEX items_category ON items(category_id);
CREATE INDEX items_newest ON items(created_at DESC,id DESC) WHERE deleted_at IS NULL;
CREATE INDEX items_cover ON items(cover_asset_id) WHERE cover_asset_id IS NOT NULL;

CREATE TABLE item_files (
    item_id uuid NOT NULL REFERENCES items(id) ON DELETE CASCADE,
    asset_id uuid NOT NULL UNIQUE REFERENCES assets(id),
    kind text NOT NULL CHECK (kind IN ('pdf','photo','video')),
    position integer NOT NULL CHECK (position >= 0),
    PRIMARY KEY (item_id,asset_id),
    UNIQUE (item_id,kind,position) DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE item_activity (
    item_id uuid PRIMARY KEY REFERENCES items(id) ON DELETE CASCADE,
    favorite boolean NOT NULL DEFAULT false,
    last_viewed_at timestamptz
);
CREATE INDEX activity_recent ON item_activity(last_viewed_at DESC) WHERE last_viewed_at IS NOT NULL;
