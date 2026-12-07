-- Avtopilot: sifarişlərin avtomatik təyinatı (və ya dispetçerə təklif).

-- Ayarlar: tək sətir
CREATE TABLE autopilot_settings (
    id              SMALLINT     PRIMARY KEY CHECK (id = 1),
    mode            VARCHAR(10)  NOT NULL DEFAULT 'OFF' CHECK (mode IN ('OFF', 'SUGGEST', 'AUTO')),
    max_pickup_km   DOUBLE PRECISION NOT NULL DEFAULT 50  CHECK (max_pickup_km > 0),
    confirm_minutes INT          NOT NULL DEFAULT 10  CHECK (confirm_minutes BETWEEN 1 AND 240),
    max_attempts    INT          NOT NULL DEFAULT 3   CHECK (max_attempts BETWEEN 1 AND 20),
    max_tons        DOUBLE PRECISION NOT NULL DEFAULT 30  CHECK (max_tons > 0),
    skip_hazardous  BOOLEAN      NOT NULL DEFAULT TRUE,
    urgent_auto     BOOLEAN      NOT NULL DEFAULT TRUE,
    work_from       TIME         NOT NULL DEFAULT '08:00',
    work_to         TIME         NOT NULL DEFAULT '20:00',
    lead_hours      INT          NOT NULL DEFAULT 4   CHECK (lead_hours BETWEEN 0 AND 168),
    -- Avtopilot yandırılanda: bundan əvvəl yaranmış sifarişlərə toxunulmur (NULL = hamısı)
    active_since    TIMESTAMPTZ,
    updated_by      VARCHAR(200),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
INSERT INTO autopilot_settings (id) VALUES (1);

-- Sifariş: dispetçer "əl ilə idarə" etdikdə avtopilot toxunmur; son qeyd (niyə təyin olunmadı / tövsiyə)
ALTER TABLE orders ADD COLUMN manual_only    BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE orders ADD COLUMN autopilot_note VARCHAR(300);

-- Təyinat: sürücünün təsdiq müddəti (yalnız avtopilot təyinatlarında doldurulur)
ALTER TABLE assignment ADD COLUMN confirm_deadline TIMESTAMPTZ;
ALTER TABLE assignment ADD COLUMN confirmed_at     TIMESTAMPTZ;

CREATE INDEX assignment_confirm_pending_idx ON assignment (confirm_deadline)
    WHERE confirm_deadline IS NOT NULL AND confirmed_at IS NULL;

-- Hər qərar: niyə təyin etdi, niyə etmədi (izah və gələcək analiz üçün)
CREATE TABLE autopilot_decision (
    id         BIGSERIAL    PRIMARY KEY,
    order_id   BIGINT       NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    action     VARCHAR(20)  NOT NULL CHECK (action IN
               ('ASSIGNED', 'SUGGESTED', 'SKIPPED', 'TIMEOUT', 'DECLINED', 'HANDED_BACK', 'WARNED', 'OVERDUE')),
    truck_id   BIGINT,
    score      DOUBLE PRECISION,
    reason     VARCHAR(500),
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX autopilot_decision_order_idx ON autopilot_decision (order_id, id DESC);
CREATE INDEX autopilot_decision_time_idx  ON autopilot_decision (created_at);
