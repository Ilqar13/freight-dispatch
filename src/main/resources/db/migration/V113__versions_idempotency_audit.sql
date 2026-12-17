-- 1) Eyni anda redaktə (optimistic locking): ikinci yazan 409 alır. Maşında (truck.version) artıq var.
ALTER TABLE driver     ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE customer   ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE staff_user ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

-- 2) İkiqat sifarişə qarşı: eyni Idempotency-Key ilə ikinci sorğu yeni sifariş yaratmır.
--    scope — kimin açarıdır (CUSTOMER:5, STAFF:3): başqasının açarı ilə onun sifarişini görmək olmaz.
CREATE TABLE idempotency_key (
    scope       VARCHAR(40)  NOT NULL,
    idem_key    VARCHAR(100) NOT NULL,
    order_id    BIGINT       NOT NULL REFERENCES orders (id),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (scope, idem_key)
);
CREATE INDEX idempotency_key_created_idx ON idempotency_key (created_at);

-- 3) Audit jurnalı: kim, nə vaxt, hansı obyekti, necə dəyişdi.
CREATE TABLE audit_log (
    id           BIGSERIAL    PRIMARY KEY,
    at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    actor        VARCHAR(300) NOT NULL,
    actor_type   VARCHAR(20)  NOT NULL,     -- STAFF | CUSTOMER | DRIVER | SYSTEM
    action       VARCHAR(30)  NOT NULL,     -- CREATE | UPDATE | DELETE | GPS_REJECTED | ...
    entity_type  VARCHAR(40)  NOT NULL,     -- TRUCK | DRIVER | CUSTOMER | STAFF_USER | SITE | AUTOPILOT
    entity_id    BIGINT,
    summary      VARCHAR(500),
    changes      JSONB                      -- {"sahə": {"from": ..., "to": ...}}
);
CREATE INDEX audit_log_at_idx     ON audit_log (at DESC);
CREATE INDEX audit_log_entity_idx ON audit_log (entity_type, entity_id, at DESC);
CREATE INDEX audit_log_actor_idx  ON audit_log (actor, at DESC);
