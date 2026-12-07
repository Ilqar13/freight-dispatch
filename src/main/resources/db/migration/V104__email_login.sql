-- Giriş identifikatoru telefon deyil, e-poçtdur: bir e-poçt yalnız bir hesaba aid ola bilər.
-- (Sütunlar artıq V103-də əlavə olunub; burada yalnız unikallıq təmin edilir.)
-- Mövcud sətirlərdə e-poçt boş (NULL) qala bilər; yeni qeydiyyatda məcburidir.

-- 1) E-poçtlar kiçik hərflə saxlanılır ki, giriş böyük/kiçik hərfə həssas olmasın.
UPDATE customer SET email = LOWER(TRIM(email)) WHERE email IS NOT NULL;
UPDATE driver   SET email = LOWER(TRIM(email)) WHERE email IS NOT NULL;

-- 2) Boş sətirlər NULL-a çevrilir (unikallıq indeksinə düşməsin).
UPDATE customer SET email = NULL WHERE email IS NOT NULL AND TRIM(email) = '';
UPDATE driver   SET email = NULL WHERE email IS NOT NULL AND TRIM(email) = '';

-- 3) Köhnə bazada təkrar e-poçt varsa, ən köhnə sətr qalır, qalanları boşaldılır
--    (dispetçer sonradan yeni e-poçt təyin edə bilər) — miqrasiya dayanmır.
UPDATE customer c SET email = NULL WHERE email IS NOT NULL AND EXISTS (
    SELECT 1 FROM customer o WHERE o.email = c.email AND o.id < c.id);
UPDATE driver d SET email = NULL WHERE email IS NOT NULL AND EXISTS (
    SELECT 1 FROM driver o WHERE o.email = d.email AND o.id < d.id);

CREATE UNIQUE INDEX customer_email_uidx ON customer (LOWER(email)) WHERE email IS NOT NULL;
CREATE UNIQUE INDEX driver_email_uidx   ON driver   (LOWER(email)) WHERE email IS NOT NULL;
