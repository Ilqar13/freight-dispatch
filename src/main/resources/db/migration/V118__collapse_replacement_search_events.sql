-- Əvəzedici maşın axtarışı hər 30 saniyədə tarixçəyə yazılırdı (bir sifarişdə on minlərlə sətir).
-- Hər sifariş üçün ilk və son "axtarış davam edir" hadisəsi saxlanılır, aradakılar silinir.
-- Bundan sonra kod bu hadisəni yalnız ilk cəhddə və saatda bir dəfə yazır.
DELETE FROM order_event e
USING (
    SELECT order_id, MIN(id) AS first_id, MAX(id) AS last_id
    FROM order_event
    WHERE type = 'REPLACEMENT_SEARCH'
    GROUP BY order_id
) k
WHERE e.order_id = k.order_id
  AND e.type = 'REPLACEMENT_SEARCH'
  AND e.id NOT IN (k.first_id, k.last_id);
