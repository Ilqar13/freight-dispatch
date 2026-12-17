-- İşçilər üçün iki mərhələli giriş (TOTP: Google Authenticator, Microsoft Authenticator...)
ALTER TABLE staff_user
    ADD COLUMN totp_enabled        BOOLEAN      NOT NULL DEFAULT false,
    ADD COLUMN totp_secret         VARCHAR(255),          -- şifrələnmiş (APP_SECRET_KEY verilibsə)
    ADD COLUMN totp_pending_secret VARCHAR(255),          -- quraşdırma zamanı, təsdiqlənənə qədər
    ADD COLUMN totp_last_step      BIGINT;                -- eyni kod ikinci dəfə işlənməsin
