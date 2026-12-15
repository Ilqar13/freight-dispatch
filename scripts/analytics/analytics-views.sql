-- =====================================================================================
--  Freight Dispatch — data analitik üçün "analytics" sxemi
-- =====================================================================================
--  Analitikin işləyəcəyi təhlükəsiz görünüşlər (view):
--    * parol / PİN hash-ları, sessiya tokenləri YOXDUR;
--    * telefon, e-poçt, FİN, IBAN, vəsiqə nömrəsi gizlədilib (son rəqəmlər qalır);
--    * hər sifariş üçün hazır xronologiya (order_timeline);
--    * bütün vaxtlar Bakı vaxtında (Asia/Baku), saniyə dəqiqliyi ilə.
--  Real data gələndə də eyni görünüşlər işləyir. Təkrar işə salmaq təhlükəsizdir.
--
--  İşlətmək: DataGrip-də freight.public konsolunda faylı bütövlükdə işə salın.
--  İxrac: freight → analytics → views → hamısını seçin → sağ klik → Export Data → CSV.
-- =====================================================================================

CREATE SCHEMA IF NOT EXISTS analytics;

-- təkrar işə salanda sütunlar dəyişə bilsin
DROP VIEW IF EXISTS analytics.order_timeline, analytics.incidents, analytics.assignments, analytics.order_events,
                    analytics.orders, analytics.trucks, analytics.drivers, analytics.customers;

-- vaxt: Bakı vaxtı (Asia/Baku), saniyə dəqiqliyi, saat qurşağı yazılmadan — Excel birbaşa tarix kimi tanıyır
CREATE OR REPLACE FUNCTION analytics.local(ts timestamptz) RETURNS timestamp(0) AS $$
  SELECT (ts AT TIME ZONE 'Asia/Baku')::timestamp(0)
$$ LANGUAGE sql STABLE;

-- gizlətmə: '+994551234567' → '***4567'
CREATE OR REPLACE FUNCTION analytics.mask(v text, keep int DEFAULT 4) RETURNS text AS $$
  SELECT CASE WHEN v IS NULL OR v = '' THEN NULL ELSE '***' || right(v, keep) END
$$ LANGUAGE sql IMMUTABLE;

-- ------------------------------------------------------------ müştərilər
CREATE OR REPLACE VIEW analytics.customers AS
SELECT c.id                       AS customer_id,
       c.customer_type,
       CASE WHEN c.customer_type = 'INDIVIDUAL' THEN 'Fiziki şəxs #' || c.id ELSE c.name END AS name,  -- şəxs adı gizlədilib
       c.status,
       c.payment_terms_days,
       c.credit_limit,
       c.contract_no IS NOT NULL   AS has_contract,
       c.bank_account IS NOT NULL  AS has_bank_details,
       c.tax_id IS NOT NULL        AS has_tax_id,
       split_part(c.legal_address, ',', 1) AS city,
       analytics.local(c.created_at) AS created_at
FROM customer c;

-- ------------------------------------------------------------ sürücülər
CREATE OR REPLACE VIEW analytics.drivers AS
SELECT d.id                        AS driver_id,
       'Sürücü #' || d.id          AS driver_label,           -- ad gizlədilib; lazım olsa full_name əlavə edin
       d.truck_id,
       d.active,
       d.experience_years,
       extract(year FROM age(d.birth_date))::int AS age_years,
       d.license_categories,
       d.license_expiry,
       d.medical_expiry,
       d.adr_certified,
       d.hire_date,
       analytics.local(d.created_at) AS created_at
FROM driver d;

-- ------------------------------------------------------------ maşınlar
CREATE OR REPLACE VIEW analytics.trucks AS
SELECT t.id                        AS truck_id,
       t.plate,
       t.type,
       t.capacity_tons,
       t.cost_per_km,
       t.status,
       t.brand,
       t.model,
       t.manufacture_year,
       extract(year FROM current_date)::int - t.manufacture_year AS age_years,
       t.odometer_km,
       t.owner_type,
       t.fuel_type,
       t.adr_certified,
       t.has_tail_lift,
       t.insurance_expiry,
       t.tech_inspection_expiry,
       t.last_service_date,
       t.lat, t.lon, analytics.local(t.position_updated_at) AS position_updated_at
FROM truck t;

-- ------------------------------------------------------------ sifarişlər
CREATE OR REPLACE VIEW analytics.orders AS
SELECT o.id                        AS order_id,
       o.order_no,
       o.customer_id,
       o.status,
       o.cargo_type,
       o.tons,
       o.volume_m3,
       o.packages_count,
       o.package_type,
       o.declared_value,
       o.hazardous, o.fragile, o.stackable, o.urgent,
       o.temp_min, o.temp_max,
       split_part(o.pickup_address, ',', 1) AS pickup_city,
       nullif(trim(split_part(o.pickup_address, ',', 2)), '') AS pickup_area,   -- "Bakı, Əhmədli, ..." → Əhmədli (xəritədən seçiləndə)
       o.pickup_lat, o.pickup_lon,
       split_part(o.dest_address, ',', 1)   AS dest_city,     -- DİQQƏT: sərbəst mətndir, yazılış fərqli ola bilər
       nullif(trim(split_part(o.dest_address, ',', 2)), '') AS dest_area,
       o.dest_lat, o.dest_lon,
       analytics.local(o.pickup_from) AS pickup_from, analytics.local(o.pickup_to) AS pickup_to,
       analytics.local(o.delivery_from) AS delivery_from, analytics.local(o.delivery_to) AS delivery_to,
       o.needs_loading_help, o.needs_unloading_help, o.needs_insurance,
       o.price, o.currency, o.payment_method, o.payer, o.invoice_required,
       analytics.local(o.created_at) AS created_at
FROM orders o;

-- ------------------------------------------------------------ hadisələr
CREATE OR REPLACE VIEW analytics.order_events AS
SELECT e.id AS event_id, e.order_id, e.type,
       -- mesajın içindəki ad (sürücü, dispetçer) rolla əvəz olunur
       CASE WHEN e.actor IS NULL OR e.actor IN ('SYSTEM', 'AUTO') THEN e.message
            ELSE replace(e.message, e.actor,
                         CASE WHEN e.actor LIKE '%<%>' THEN 'Dispetçer'
                              WHEN e.type IN ('ACCEPTED', 'STARTED', 'DELIVERED', 'BREAKDOWN', 'RELEASED', 'CARGO_PICKED_UP') THEN 'Sürücü'
                              ELSE 'İstifadəçi' END) END AS message,
       CASE WHEN e.actor IN ('SYSTEM', 'AUTO') THEN e.actor
            WHEN e.actor LIKE '%<%>' THEN 'Dispetçer'             -- "Ad <email>" → rol
            WHEN e.type IN ('ACCEPTED', 'STARTED', 'DELIVERED', 'BREAKDOWN', 'RELEASED', 'CARGO_PICKED_UP') THEN 'Sürücü'
            ELSE 'İstifadəçi' END AS actor_role,
       analytics.local(e.created_at) AS created_at
FROM order_event e;

-- ------------------------------------------------------------ təyinatlar
CREATE OR REPLACE VIEW analytics.assignments AS
SELECT a.id AS assignment_id, a.order_id, a.truck_id, a.kind, a.incident_id,
       a.distance_km, a.eta_hours, a.cost, a.score,
       a.pickup_km, a.pickup_eta_hours,
       CASE WHEN a.assigned_by = 'AUTO' THEN 'AUTO'
            WHEN a.assigned_by = 'SYSTEM' THEN 'SYSTEM'
            WHEN a.assigned_by LIKE 'DRIVER%' THEN 'DRIVER'
            ELSE 'DISPATCHER' END AS assigned_by_role,
       a.reason, analytics.local(a.created_at) AS created_at
FROM assignment a;

-- ------------------------------------------------------------ nasazlıqlar
CREATE OR REPLACE VIEW analytics.incidents AS
SELECT i.id AS incident_id, i.order_id, i.truck_id, i.driver_id, i.type, i.status,
       i.lat, i.lon, i.attempts,
       i.replacement_truck_id, analytics.local(i.replacement_assigned_at) AS replacement_assigned_at,
       round((extract(epoch FROM i.replacement_assigned_at - i.created_at) / 60)::numeric, 1) AS minutes_to_replacement,
       analytics.local(i.created_at) AS created_at, analytics.local(i.closed_at) AS closed_at
FROM incident i;

-- ------------------------------------------------------------ hazır: sifarişin xronologiyası
CREATE OR REPLACE VIEW analytics.order_timeline AS
WITH ev AS (
  SELECT order_id,
         min(created_at) FILTER (WHERE type IN ('ASSIGNED', 'ACCEPTED')) AS assigned_at,
         min(created_at) FILTER (WHERE type = 'STARTED')                 AS started_at,
         max(created_at) FILTER (WHERE type = 'DELIVERED')               AS delivered_at,
         max(created_at) FILTER (WHERE type = 'CANCELLED')               AS cancelled_at,
         max(message)    FILTER (WHERE type = 'CANCELLED')               AS cancel_message,
         count(*)        FILTER (WHERE type = 'RELEASED')                AS releases,
         bool_or(type = 'BREAKDOWN')                                     AS had_breakdown
  FROM order_event GROUP BY order_id
), fa AS (   -- yükü daşıyan əsas maşın (son INITIAL təyinat)
  SELECT DISTINCT ON (order_id) order_id, truck_id, distance_km, pickup_km, eta_hours, cost, assigned_by
  FROM assignment WHERE kind = 'INITIAL' ORDER BY order_id, id DESC
)
SELECT o.id AS order_id, o.customer_id, o.status, o.cargo_type, o.tons, o.urgent, o.price,
       split_part(o.pickup_address, ',', 1) AS pickup_city,
       nullif(trim(split_part(o.pickup_address, ',', 2)), '') AS pickup_area,   -- "Bakı, Əhmədli, ..." → Əhmədli (xəritədən seçiləndə)
       split_part(o.dest_address, ',', 1)   AS dest_city,
       nullif(trim(split_part(o.dest_address, ',', 2)), '') AS dest_area,
       analytics.local(o.created_at) AS created_at, analytics.local(ev.assigned_at) AS assigned_at,
       analytics.local(ev.started_at) AS started_at, analytics.local(ev.delivered_at) AS delivered_at,
       analytics.local(ev.cancelled_at) AS cancelled_at,
       ev.cancel_message, ev.releases, coalesce(ev.had_breakdown, false) AS had_breakdown,
       analytics.local(o.pickup_from) AS pickup_from, analytics.local(o.delivery_to) AS delivery_to,
       fa.truck_id,
       (SELECT d.id FROM driver d WHERE d.truck_id = fa.truck_id ORDER BY d.active DESC, d.id LIMIT 1) AS driver_id,
       CASE WHEN fa.assigned_by = 'AUTO' THEN 'AUTO' WHEN fa.assigned_by LIKE 'DRIVER%' THEN 'DRIVER'
            WHEN fa.assigned_by IS NULL THEN NULL ELSE 'DISPATCHER' END AS assigned_by_role,
       fa.distance_km - coalesce(fa.pickup_km, 0) AS trip_km,
       fa.pickup_km, fa.cost AS planned_cost,
       round((extract(epoch FROM ev.assigned_at - o.created_at) / 60)::numeric, 1)    AS minutes_to_assign,
       round((extract(epoch FROM ev.delivered_at - ev.started_at) / 3600)::numeric, 2) AS hours_on_road,
       CASE WHEN ev.delivered_at IS NULL THEN NULL ELSE ev.delivered_at <= o.delivery_to END AS on_time
FROM orders o
LEFT JOIN ev ON ev.order_id = o.id
LEFT JOIN fa ON fa.order_id = o.id;

-- ------------------------------------------------------------ (istəyə görə) yalnız oxuya bilən istifadəçi
-- Analitik bazaya birbaşa qoşulacaqsa. Parolu fayla yazmayın — DataGrip-də əl ilə dəyişin.
-- CREATE ROLE analyst LOGIN PASSWORD 'BURAYA_PAROL';
-- GRANT CONNECT ON DATABASE freight TO analyst;
-- GRANT USAGE ON SCHEMA analytics TO analyst;
-- GRANT SELECT ON ALL TABLES IN SCHEMA analytics TO analyst;
-- ALTER DEFAULT PRIVILEGES IN SCHEMA analytics GRANT SELECT ON TABLES TO analyst;
-- (public sxeminə heç bir hüquq verilmir: orada parol hash-ları və tam şəxsi məlumat var)

COMMENT ON SCHEMA analytics IS 'Data analitik üçün: həssas sahələr çıxarılıb/gizlədilib';

-- yoxlama
SELECT 'orders' AS view, count(*) FROM analytics.orders
UNION ALL SELECT 'order_events', count(*) FROM analytics.order_events
UNION ALL SELECT 'order_timeline', count(*) FROM analytics.order_timeline
UNION ALL SELECT 'assignments', count(*) FROM analytics.assignments
UNION ALL SELECT 'incidents', count(*) FROM analytics.incidents
UNION ALL SELECT 'trucks', count(*) FROM analytics.trucks
UNION ALL SELECT 'drivers', count(*) FROM analytics.drivers
UNION ALL SELECT 'customers', count(*) FROM analytics.customers;
