-- Qiymət təxmini, endirim və ödəniş.
-- price: müştərinin ödəyəcəyi yekun məbləğ (endirimli). Dispetçer dəyişə bilər.
-- estimated_price: endirimsiz təxmini qiymət (server hesablayır), discount_*: tətbiq olunan endirim və səbəbi.
ALTER TABLE orders
    ADD COLUMN estimated_price  double precision,
    ADD COLUMN discount_percent double precision NOT NULL DEFAULT 0,
    ADD COLUMN discount_reason  varchar(300),
    ADD COLUMN payment_status   varchar(20) NOT NULL DEFAULT 'UNPAID',
    ADD COLUMN paid_amount      double precision,
    ADD COLUMN paid_at          timestamptz;

-- Hər ödəniş cəhdi (kart linki, nağd/köçürmə qeydi). Sifariş yalnız uğurlu ödənişlə PAID olur.
CREATE TABLE payment (
    id            bigserial PRIMARY KEY,
    order_id      bigint NOT NULL REFERENCES orders (id),
    customer_id   bigint,
    amount        double precision NOT NULL CHECK (amount > 0),
    currency      varchar(3) NOT NULL DEFAULT 'AZN',
    method        varchar(20) NOT NULL,              -- CARD, CASH, BANK_TRANSFER
    provider      varchar(20) NOT NULL,              -- EPOINT, DEV, MANUAL
    status        varchar(20) NOT NULL,              -- PENDING, SUCCESS, FAILED
    reference     varchar(64) NOT NULL UNIQUE,       -- bizim order_id (provayderə gedir)
    provider_ref  varchar(100),                      -- provayderin tranzaksiya nömrəsi
    checkout_url  varchar(1000),
    message       varchar(500),
    actor         varchar(150),
    created_at    timestamptz NOT NULL DEFAULT now(),
    completed_at  timestamptz
);
CREATE INDEX idx_payment_order ON payment (order_id);
CREATE INDEX idx_orders_customer_payment ON orders (customer_id, payment_status);

-- Bu miqrasiyadan əvvəl ödənişlər sistemdə izlənmirdi: artıq çatdırılmış köhnə sifarişlər bağlanmış sayılır,
-- yoxsa hamısı "gecikmiş borc" görünər və müştərilərin endirimi bağlanar. Aktiv sifarişlər UNPAID qalır.
UPDATE orders SET payment_status = 'PAID', paid_amount = price WHERE status = 'DELIVERED';
