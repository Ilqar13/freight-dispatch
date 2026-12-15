-- Müştərinin özünə parol bərpası: e-poçtla birdəfəlik link. Bazada token yox, SHA-256 hash-i saxlanır.
CREATE TABLE customer_password_reset (
    token_hash  VARCHAR(64) PRIMARY KEY,
    customer_id BIGINT      NOT NULL REFERENCES customer (id) ON DELETE CASCADE,
    expires_at  TIMESTAMPTZ NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX customer_password_reset_customer_idx ON customer_password_reset (customer_id);
