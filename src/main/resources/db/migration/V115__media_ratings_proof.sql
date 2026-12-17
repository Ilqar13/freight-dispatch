-- Fayllar (şəkil, video, səs, imza). Məzmun diskdə saxlanılır (media.dir), burada yalnız metadata.
CREATE TABLE media_file (
    id            bigserial PRIMARY KEY,
    kind          varchar(20)  NOT NULL,            -- IMAGE, VIDEO, VOICE, SIGNATURE, PROOF
    content_type  varchar(100) NOT NULL,
    size_bytes    bigint       NOT NULL,
    storage_key   varchar(200) NOT NULL UNIQUE,     -- diskdəki nisbi yol (təsadüfi ad)
    owner         varchar(60),                      -- CUSTOMER:5, STAFF:2, DRIVER:7 (audit üçün)
    created_at    timestamptz  NOT NULL DEFAULT now()
);

-- Müştərinin çatdırılmış sifarişə verdiyi qiymət (1-5 ulduz). Sifariş başına bir rəy, dəyişmək olar.
CREATE TABLE order_rating (
    order_id     bigint PRIMARY KEY REFERENCES orders (id) ON DELETE CASCADE,
    customer_id  bigint NOT NULL,
    driver_id    bigint,                            -- çatdıran sürücü (rəy verilən an)
    stars        smallint NOT NULL CHECK (stars BETWEEN 1 AND 5),
    comment      varchar(1000),
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_order_rating_driver ON order_rating (driver_id);
CREATE INDEX idx_order_rating_stars ON order_rating (stars, updated_at DESC);

-- Təhvil sübutu: yükləmə/boşaltma şəkilləri (GPS ilə) və alıcının imzası.
CREATE TABLE delivery_photo (
    id          bigserial PRIMARY KEY,
    order_id    bigint NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    driver_id   bigint NOT NULL,
    stage       varchar(20) NOT NULL CHECK (stage IN ('LOADING', 'UNLOADING')),
    media_id    bigint NOT NULL REFERENCES media_file (id),
    lat         double precision,
    lon         double precision,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_delivery_photo_order ON delivery_photo (order_id, id);

-- Sifariş başına son imza (yenidən imzalananda əvəz olunur).
CREATE TABLE delivery_signature (
    order_id        bigint PRIMARY KEY REFERENCES orders (id) ON DELETE CASCADE,
    driver_id       bigint NOT NULL,
    receiver_name   varchar(150) NOT NULL,
    media_id        bigint REFERENCES media_file (id),   -- imzalamayıbsa null
    refusal_reason  varchar(500),
    remark          varchar(1000),
    created_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (media_id IS NOT NULL OR refusal_reason IS NOT NULL)
);
