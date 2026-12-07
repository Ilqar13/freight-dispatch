-- Dispetçer tətbiqinin istifadəçiləri (işçilər) və rolları.
--   SUPER_ADMIN — hər şey + adminləri idarə edir (ilk istifadəçi, StaffBootstrap yaradır)
--   ADMIN       — hər şey + dispetçer/redaktorları idarə edir
--   DISPATCHER  — sifariş, maşın, sürücü, müştəri, nasazlıq
--   EDITOR      — yalnız saytın məzmunu
CREATE TABLE staff_user (
    id              BIGSERIAL    PRIMARY KEY,
    full_name       VARCHAR(200) NOT NULL,
    email           VARCHAR(200) NOT NULL,
    password_hash   VARCHAR(100) NOT NULL,
    role            VARCHAR(20)  NOT NULL CHECK (role IN ('SUPER_ADMIN', 'ADMIN', 'DISPATCHER', 'EDITOR')),
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    failed_attempts INT          NOT NULL DEFAULT 0,
    locked_until    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX staff_user_email_uidx ON staff_user (LOWER(email));

CREATE TABLE staff_session (
    token_hash VARCHAR(64) PRIMARY KEY,
    staff_id   BIGINT      NOT NULL REFERENCES staff_user (id) ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX staff_session_staff_idx ON staff_session (staff_id);

-- Müştəri saytının məzmunu (redaktor dəyişir). Tək sətir, JSON mətn.
CREATE TABLE site_content (
    id         SMALLINT     PRIMARY KEY CHECK (id = 1),
    data       TEXT         NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by VARCHAR(200)
);
