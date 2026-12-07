-- Bildirişlər: dispetçerə (hamıya birlikdə), müştəriyə və sürücüyə.
-- Oxunma: hər istifadəçidə "son görülən bildiriş id-si" saxlanır (staff üçün ortaq bildiriş də hər işçidə ayrı oxunur).
CREATE TABLE notification (
    id             BIGSERIAL    PRIMARY KEY,
    recipient_type VARCHAR(10)  NOT NULL CHECK (recipient_type IN ('STAFF', 'CUSTOMER', 'DRIVER')),
    recipient_id   BIGINT,                       -- STAFF üçün NULL (bütün dispetçerlər)
    order_id       BIGINT       REFERENCES orders (id) ON DELETE CASCADE,
    kind           VARCHAR(30)  NOT NULL,        -- OrderEventType
    title          VARCHAR(200) NOT NULL,
    body           VARCHAR(1000),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CHECK ((recipient_type = 'STAFF') = (recipient_id IS NULL))
);
CREATE INDEX notification_recipient_idx ON notification (recipient_type, recipient_id, id DESC);

ALTER TABLE staff_user ADD COLUMN notifications_seen_id BIGINT NOT NULL DEFAULT 0;
ALTER TABLE customer   ADD COLUMN notifications_seen_id BIGINT NOT NULL DEFAULT 0;
ALTER TABLE driver     ADD COLUMN notifications_seen_id BIGINT NOT NULL DEFAULT 0;

-- Bu baza hansı mühitdədir (tətbiq hər başlayanda yazır). Demo data skripti "prod" bazada işləməkdən imtina edir.
CREATE TABLE app_env (
    id         SMALLINT    PRIMARY KEY CHECK (id = 1),
    env        VARCHAR(50) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
