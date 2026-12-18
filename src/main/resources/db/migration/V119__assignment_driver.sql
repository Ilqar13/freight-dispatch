-- Təyinat anında maşını sürən sürücü: sürücünün "daşıdığım yüklər" tarixçəsi üçün.
-- Sürücü sonradan başqa maşına keçsə də, köhnə reysləri onun adına qalır.
ALTER TABLE assignment ADD COLUMN driver_id BIGINT REFERENCES driver (id) ON DELETE SET NULL;
CREATE INDEX idx_assignment_driver ON assignment (driver_id, id DESC);

-- Köhnə təyinatlar: dəqiq məlumat yoxdur, maşının hazırkı aktiv sürücüsü yazılır (təxmini)
UPDATE assignment a SET driver_id = d.id
FROM driver d
WHERE d.truck_id = a.truck_id AND d.active AND a.driver_id IS NULL;

-- Yeni təyinatlar: yazılan anda maşının aktiv sürücüsü avtomatik qeyd olunur
CREATE OR REPLACE FUNCTION assignment_set_driver() RETURNS trigger AS $$
BEGIN
    IF NEW.driver_id IS NULL THEN
        SELECT id INTO NEW.driver_id FROM driver WHERE truck_id = NEW.truck_id AND active LIMIT 1;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_assignment_set_driver
    BEFORE INSERT ON assignment
    FOR EACH ROW EXECUTE FUNCTION assignment_set_driver();
