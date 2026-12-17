-- Canlı dəstək: köməkçi həll edə bilmədikdə müştəri operatorla yazışır (qiymət, çatdırılma, zərər).

-- Operator olan işçilər. available — "Boşam" düyməsi; last_seen_at — tətbiq açıqdır (hər 20 saniyə siqnal).
CREATE TABLE support_operator (
    staff_id      bigint PRIMARY KEY REFERENCES staff_user (id) ON DELETE CASCADE,
    available     boolean NOT NULL DEFAULT false,
    last_seen_at  timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE support_ticket (
    id                 bigserial PRIMARY KEY,
    customer_id        bigint NOT NULL REFERENCES customer (id),
    order_id           bigint REFERENCES orders (id),
    topic              varchar(20) NOT NULL CHECK (topic IN ('PRICE', 'DELIVERY', 'DAMAGE')),
    stage              varchar(20) CHECK (stage IN ('LOADING', 'TRANSPORT', 'UNLOADING', 'EVACUATION')),
    summary            varchar(1000),
    status             varchar(20) NOT NULL CHECK (status IN ('WAITING', 'ACTIVE', 'CLOSED')),
    assigned_staff_id  bigint REFERENCES staff_user (id),
    assigned_at        timestamptz,
    auto_close         boolean NOT NULL DEFAULT true,
    created_at         timestamptz NOT NULL DEFAULT now(),
    closed_at          timestamptz,
    closed_by          varchar(20),                     -- CUSTOMER, STAFF, SYSTEM
    closer_name        varchar(150),
    resolution         varchar(500),
    customer_seen_id   bigint NOT NULL DEFAULT 0,       -- müştərinin oxuduğu son mesaj
    staff_seen_id      bigint NOT NULL DEFAULT 0,       -- operatorun oxuduğu son mesaj
    customer_active_at timestamptz,                     -- müştəri söhbətdədir / yazır (push lazım deyil, avtomatik bağlanmasın)
    -- Qiymət müraciəti bağlandıqdan sonra yazışmadakı razılaşmanın yoxlanışı
    price_check        varchar(20),                     -- PENDING, APPLIED, REVIEW, REVERTED, DISMISSED
    price_before       double precision,
    price_after        double precision,
    price_note         varchar(500),
    version            bigint NOT NULL DEFAULT 0
);
CREATE INDEX idx_support_ticket_open ON support_ticket (status, created_at) WHERE status <> 'CLOSED';
CREATE INDEX idx_support_ticket_customer ON support_ticket (customer_id, id DESC);
CREATE INDEX idx_support_ticket_order ON support_ticket (order_id) WHERE order_id IS NOT NULL;
-- Müştərinin eyni anda yalnız bir açıq müraciəti ola bilər
CREATE UNIQUE INDEX uq_support_ticket_open_customer ON support_ticket (customer_id) WHERE status <> 'CLOSED';
-- Operator eyni anda bir söhbət aparır
CREATE UNIQUE INDEX uq_support_ticket_active_staff ON support_ticket (assigned_staff_id) WHERE status = 'ACTIVE';

CREATE TABLE support_message (
    id                 bigserial PRIMARY KEY,
    ticket_id          bigint NOT NULL REFERENCES support_ticket (id) ON DELETE CASCADE,
    sender             varchar(20) NOT NULL CHECK (sender IN ('CUSTOMER', 'STAFF', 'SYSTEM')),
    sender_name        varchar(150),
    staff_id           bigint,
    body               varchar(2000),
    media_id           bigint REFERENCES media_file (id),
    media_kind         varchar(20),                     -- IMAGE, VIDEO, VOICE
    voice_seconds      double precision,
    voice_peaks        varchar(200),                    -- 32 ədəd 0-100, vergüllə
    transcript         varchar(2000),
    transcript_status  varchar(20),                     -- PENDING, DONE, EMPTY, FAILED, OFF
    created_at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_support_message_ticket ON support_message (ticket_id, id);
