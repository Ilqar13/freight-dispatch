-- Hesablar: qismən ödəniş, ödənişin ləğvi (storno), ödəniş tarixi və satıcı rekvizitləri.
-- orders.payment_status: UNPAID | PARTIAL | PAID; paid_amount — ləğv olunmamış uğurlu ödənişlərin cəmi.
ALTER TABLE payment
    ADD COLUMN paid_on      date,
    ADD COLUMN voided_at    timestamptz,
    ADD COLUMN void_reason  varchar(300),
    ADD COLUMN voided_by    varchar(150);

UPDATE payment SET paid_on = (completed_at AT TIME ZONE 'Asia/Baku')::date WHERE status = 'SUCCESS' AND completed_at IS NOT NULL;

-- V114 köhnə çatdırılmış sifarişləri PAID saymışdı, amma ödəniş qeydi yox idi: hesabda "ödəniş" sətri görünsün
INSERT INTO payment (order_id, customer_id, amount, currency, method, provider, status, reference, message, actor, created_at, completed_at, paid_on)
SELECT o.id, o.customer_id, o.paid_amount, o.currency, coalesce(o.payment_method, 'CASH'), 'MANUAL', 'SUCCESS',
       'LEGACY-' || o.id, 'Sistemdən əvvəlki ödəniş (V114)', 'SYSTEM', now(), now(), (o.created_at AT TIME ZONE 'Asia/Baku')::date
FROM orders o
WHERE o.payment_status = 'PAID' AND o.paid_amount > 0
  AND NOT EXISTS (SELECT 1 FROM payment p WHERE p.order_id = o.id AND p.status = 'SUCCESS');

-- Hesab-faktura üçün satıcının rekvizitləri (tək sətir). start_on: bu tarixdən əvvəl çatdırılanlar "Hesablar"da göstərilmir.
CREATE TABLE finance_settings (
    id            smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    seller_name   varchar(200),
    tax_id        varchar(20),
    address       varchar(300),
    phone         varchar(40),
    bank_name     varchar(150),
    bank_account  varchar(60),
    vat_percent   double precision CHECK (vat_percent IS NULL OR (vat_percent >= 0 AND vat_percent <= 50)),
    start_on      date,
    footer        varchar(500),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    updated_by    varchar(150)
);
INSERT INTO finance_settings (id) VALUES (1);

-- Çatdırılma anı (hesabın tarixi). Hadisələrdən doldurulur, sonra OrderService yazır.
ALTER TABLE orders ADD COLUMN delivered_at timestamptz;
UPDATE orders o SET delivered_at = (SELECT max(e.created_at) FROM order_event e WHERE e.order_id = o.id AND e.type = 'DELIVERED')
WHERE o.status = 'DELIVERED';
CREATE INDEX idx_orders_delivered_at ON orders (delivered_at) WHERE delivered_at IS NOT NULL;
