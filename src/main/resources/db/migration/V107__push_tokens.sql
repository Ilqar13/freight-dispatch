-- Telefon/brauzer push tokenləri (Firebase Cloud Messaging).
-- Bir istifadəçinin bir neçə cihazı ola bilər; bir token isə yalnız bir istifadəçiyə aiddir
-- (eyni telefonda başqa hesabla giriş edilsə, token yeni sahibinə keçir).
CREATE TABLE push_token (
    token          VARCHAR(512) PRIMARY KEY,
    recipient_type VARCHAR(10)  NOT NULL CHECK (recipient_type IN ('STAFF', 'CUSTOMER', 'DRIVER')),
    recipient_id   BIGINT       NOT NULL,
    user_agent     VARCHAR(300),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_seen_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX push_token_recipient_idx ON push_token (recipient_type, recipient_id);
