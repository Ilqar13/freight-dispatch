-- Freight Dispatch — demo-data.sql ilə yaradılmış SİNTETİK datanı silir.
-- Yalnız nişanlı qeydlərə toxunur: orders.reference_no = 'DEMO', notes LIKE '[DEMO]%'.
-- Real sifariş, maşın, sürücü və müştərilər qalır.

BEGIN;

CREATE TEMP TABLE demo_orders ON COMMIT DROP AS
  SELECT id FROM orders WHERE reference_no = 'DEMO';
CREATE TEMP TABLE demo_trucks ON COMMIT DROP AS
  SELECT id FROM truck WHERE notes LIKE '[DEMO]%';

-- assignment ↔ incident bir-birinə istinad edir: əvvəlcə əlaqələri qırırıq
UPDATE incident SET replacement_assignment_id = NULL
 WHERE order_id IN (SELECT id FROM demo_orders) OR truck_id IN (SELECT id FROM demo_trucks);
UPDATE assignment SET incident_id = NULL
 WHERE order_id IN (SELECT id FROM demo_orders) OR truck_id IN (SELECT id FROM demo_trucks);

DELETE FROM incident
 WHERE order_id IN (SELECT id FROM demo_orders) OR truck_id IN (SELECT id FROM demo_trucks)
    OR replacement_truck_id IN (SELECT id FROM demo_trucks);
DELETE FROM assignment
 WHERE order_id IN (SELECT id FROM demo_orders) OR truck_id IN (SELECT id FROM demo_trucks);
DELETE FROM order_event WHERE order_id IN (SELECT id FROM demo_orders);
DELETE FROM orders WHERE id IN (SELECT id FROM demo_orders);

DELETE FROM driver_session WHERE driver_id IN (SELECT id FROM driver WHERE notes LIKE '[DEMO]%');
DELETE FROM driver WHERE notes LIKE '[DEMO]%';
DELETE FROM truck WHERE id IN (SELECT id FROM demo_trucks);
DELETE FROM customer_session WHERE customer_id IN (SELECT id FROM customer WHERE notes LIKE '[DEMO]%');
DELETE FROM customer WHERE notes LIKE '[DEMO]%' AND NOT EXISTS (SELECT 1 FROM orders o WHERE o.customer_id = customer.id);

COMMIT;

SELECT (SELECT count(*) FROM orders WHERE reference_no = 'DEMO')  AS qalan_demo_sifaris,
       (SELECT count(*) FROM truck WHERE notes LIKE '[DEMO]%')    AS qalan_demo_masin,
       (SELECT count(*) FROM customer WHERE notes LIKE '[DEMO]%') AS qalan_demo_musteri;
