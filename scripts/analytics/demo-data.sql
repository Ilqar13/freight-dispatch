-- =====================================================================================
--  Freight Dispatch — data analitika üçün SİNTETİK (saxta) data
-- =====================================================================================
--  Nə yaradır (standart parametrlərlə, ~20–40 saniyə):
--    40 maşın, 45 sürücü, 150 müştəri, son 365 gündə ~11 000 sifariş,
--    hər sifarişin tam hadisə tarixçəsi (order_event), təyinatlar (assignment),
--    ~200 nasazlıq və əvəzedici reyslər (incident), bu gün üçün bir neçə gözləyən sifariş.
--
--  Necə işlətmək: DataGrip / psql-də freight bazasını seçin və faylı BÜTÖVLÜKDƏ işlədin.
--    psql -h localhost -U postgres -d freight -f scripts/analytics/demo-data.sql
--  Silmək: scripts/analytics/demo-data-cleanup.sql (yalnız demo qeydləri silir, real dataya toxunmur).
--
--  Bütün demo qeydlər nişanlıdır:
--    truck.notes / driver.notes / customer.notes = '[DEMO]...',  orders.reference_no = 'DEMO',
--    e-poçtlar @demo.az. Demo müştəri parolu: Demo1234, demo sürücü PİN-i: 1234.
--
--  DİQQƏT: yalnız dev / test bazası üçündür. Produksiya bazasında İŞLƏTMƏYİN.
--  Datanın içinə qoyulmuş qanunauyğunluqlar (analitikin tapmalı olduqları): docs/analytics-demo-data.md
-- =====================================================================================

-- ---------- köməkçi funksiyalar (yalnız bu sessiyada yaşayır) ----------
CREATE OR REPLACE FUNCTION pg_temp.km(lat1 float8, lon1 float8, lat2 float8, lon2 float8) RETURNS float8 AS $$
  -- haversine × 1.3 (application.yml routing.road-factor) — tətbiqin özü kimi
  SELECT 2 * 6371 * asin(sqrt(power(sin(radians(lat2 - lat1) / 2), 2)
       + cos(radians(lat1)) * cos(radians(lat2)) * power(sin(radians(lon2 - lon1) / 2), 2))) * 1.3
$$ LANGUAGE sql IMMUTABLE;

CREATE OR REPLACE FUNCTION pg_temp.wpick(w float8[]) RETURNS int AS $$
  -- çəkili təsadüfi seçim: indeks qaytarır (1-dən)
DECLARE s float8 := 0; r float8; i int;
BEGIN
  FOR i IN 1 .. array_length(w, 1) LOOP s := s + greatest(w[i], 0); END LOOP;
  IF s <= 0 THEN RETURN NULL; END IF;
  r := random() * s;
  FOR i IN 1 .. array_length(w, 1) LOOP
    r := r - greatest(w[i], 0);
    IF r <= 0 THEN RETURN i; END IF;
  END LOOP;
  RETURN array_length(w, 1);
END $$ LANGUAGE plpgsql VOLATILE;

CREATE OR REPLACE FUNCTION pg_temp.gauss() RETURNS float8 AS $$
  SELECT sqrt(-2 * ln(greatest(random(), 1e-12))) * cos(2 * pi() * random())
$$ LANGUAGE sql VOLATILE;

CREATE OR REPLACE FUNCTION pg_temp.rnd(a float8, b float8) RETURNS float8 AS $$
  SELECT a + random() * (b - a)
$$ LANGUAGE sql VOLATILE;

-- =====================================================================================
DO $demo$
DECLARE
  -- ---------------- PARAMETRLƏR ----------------
  p_days        int     := 365;   -- neçə gün geriyə
  p_daily_base  float8  := 30;    -- iş günü üçün orta sifariş (trenddən və mövsümdən əvvəl)
  p_growth      float8  := 0.40;  -- il ərzində tələbin artımı (+40%)
  p_customers   int     := 150;
  p_seed        float8  := 0.42;  -- eyni seed = eyni data
  c_marker      text    := '[DEMO] analitika üçün sintetik data';
  c_pwd         text    := '$2a$10$K1bY2Iz70jRJskKtXjULj.L8MXSQ3VbPXvxZQ0Ivtj5mWUDqMGpDW'; -- Demo1234
  c_pin         text    := '$2a$10$wFMz8L4xLDMu/ZFjSmqFMOPTV.XbGLBlJciuVFh3P05u3TqmcDI9S'; -- 1234
  c_speed       float8  := 60;    -- tətbiqin ETA üçün götürdüyü sürət (km/s)
  c_real_speed  float8  := 53;    -- real orta sürət (ETA-nın sistematik xətası buradan gəlir)

  -- ---------------- ŞƏHƏRLƏR ----------------
  c_name text[]   := ARRAY['Bakı','Sumqayıt','Gəncə','Şəki','Lənkəran','Quba','Mingəçevir','Şirvan','Sabirabad',
                           'Qəbələ','Masallı','Bərdə','Yevlax','Xaçmaz','Qazax','Şamaxı','Zaqatala','Ağcabədi'];
  c_lat  float8[] := ARRAY[40.4093,40.5897,40.6828,41.1919,38.7543,41.3597,40.7703,39.9381,40.0129,
                           40.9814,39.0341,40.3744,40.6172,41.4635,41.0933,40.6303,41.6316,40.0530];
  c_lon  float8[] := ARRAY[49.8671,49.6686,46.3606,47.1706,48.8506,48.5134,47.0496,48.9290,48.4789,
                           47.8458,48.6654,47.1266,47.1501,48.8060,45.3661,48.6414,46.6433,47.4594];
  c_wp   float8[] := ARRAY[45,12,8,2,4,3,2,2,3,1,2,2,2,2,1,1,1,1];   -- yükləmə (çıxış) çəkisi
  c_wd   float8[] := ARRAY[10,5,12,6,7,6,5,5,5,4,5,5,5,5,4,4,4,3];   -- təyinat çəkisi
  c_agri int[]    := ARRAY[4,5,6,9,11,17,18];                         -- payızda məhsul göndərən rayonlar
  c_dirty text[]  := ARRAY['Baki','Sumqayit','Gence','Seki','Lenkeran','Quba','Mingecevir','Sirvan','Sabirabad',
                           'Qebele','Masalli','Berde','Yevlax','Xacmaz','Qazax','Samaxi','Zaqatala','Agcabedi'];
  c_street text[] := ARRAY['Nizami küç.','Heydər Əliyev pr.','Sənaye zonası','Mərkəzi bazar','Anbar kompleksi',
                           'Logistika mərkəzi','Neftçilər pr.','Azadlıq pr.','Dəmir yolu vağzalı','Ticarət mərkəzi'];

  -- ---------------- YÜKLƏR ----------------
  -- 1 DRY_GOODS 2 FROZEN_FOOD 3 LIQUID 4 CONTAINER 5 HEAVY_MACHINERY 6 BULK_MATERIAL
  g_code  text[]   := ARRAY['DRY_GOODS','FROZEN_FOOD','LIQUID','CONTAINER','HEAVY_MACHINERY','BULK_MATERIAL'];
  g_min   float8[] := ARRAY[2, 2, 8, 10, 8, 10];
  g_max   float8[] := ARRAY[20, 14, 24, 24, 30, 25];
  g_rate  float8[] := ARRAY[1.00, 1.35, 1.25, 1.10, 1.50, 0.85];   -- qiymət əmsalı
  g_desc  text[]   := ARRAY['Qablaşdırılmış ərzaq və məişət malları','Dondurulmuş ət və balıq məhsulları',
                            'Dizel yanacağı','20/40 futluq konteyner','Ekskavator / tikinti texnikası','Qum, çınqıl, sement'];
  -- seqment × yük çəkisi (0 ümumi, 1 qida, 2 tikinti, 3 maye)
  s_w0 float8[] := ARRAY[60, 5, 3, 30, 1, 1];
  s_w1 float8[] := ARRAY[55, 40, 1, 4, 0, 0];
  s_w2 float8[] := ARRAY[35, 0, 2, 12, 16, 35];
  s_w3 float8[] := ARRAY[50, 3, 42, 5, 0, 0];

  -- ---------------- MAŞINLAR (40) ----------------
  k_type text[] := ARRAY['TENT','TENT','TENT','TENT','TENT','TENT','TENT','TENT','TENT','TENT','TENT',
                         'REFRIGERATED','REFRIGERATED','REFRIGERATED','REFRIGERATED','REFRIGERATED','REFRIGERATED',
                         'TANKER','TANKER','TANKER','TANKER','TANKER',
                         'CONTAINER','CONTAINER','CONTAINER','CONTAINER','CONTAINER',
                         'FLATBED','FLATBED','FLATBED','FLATBED',
                         'BOX','BOX','BOX','BOX',
                         'DUMP','DUMP','DUMP','DUMP','DUMP'];
  k_cap float8[] := ARRAY[10,12,15,20,20,20,22,22,24,24,20,
                          8,12,12,15,18,18,
                          20,22,25,25,25,
                          22,24,26,26,24,
                          25,28,30,30,
                          6,8,10,10,
                          20,25,25,30,30];
  k_brand text[] := ARRAY['Mercedes-Benz','MAN','Volvo','DAF','Scania','Iveco'];
  k_model text[] := ARRAY['Actros','TGX','FH','XF','R 450','Stralis'];

  -- ---------------- ADLAR ----------------
  n_first text[] := ARRAY['Əli','Rəşad','Elvin','Orxan','Kamran','Tural','Fuad','Vüqar','Samir','Elnur','Nicat','Ramil',
                          'Anar','Elçin','Murad','Rauf','Taleh','Ceyhun','Fərid','Zaur','Emin','Səbuhi','Natiq','Mübariz',
                          'İlkin','Ruslan','Habil','Vasif','Pərviz','Xəyal'];
  n_last  text[] := ARRAY['Məmmədov','Əliyev','Həsənov','Hüseynov','Quliyev','İsmayılov','Babayev','Kərimov','Abbasov',
                          'Rzayev','Nəsirov','Şükürov','Cəfərov','Səfərov','Əhmədov','Vəliyev','Mustafayev','Orucov',
                          'Bayramov','Nağıyev'];
  b_pre text[] := ARRAY['Azər','Qafqaz','Xəzər','Kür','Araz','Şirvan','Abşeron','Naftalan','Göygöl','Muğan','Ulduz',
                        'Günəş','Yaşıl','Bərəkət','Qala','Sahil','Dağ','Lalə','Bulaq','İpək'];
  b_suf text[] := ARRAY['Trade','Logistika','Aqro','Tikinti','Qida','Metal','İnşaat','Ticarət','Kimya','Plast','Mebel',
                        'Su','Tekstil','Ərzaq','Texnika','Neft Servis'];
  b_seg int[]  := ARRAY[0,0,1,2,1,0,2,0,3,0,0,1,0,1,0,3];        -- sufiksə görə seqment
  b_bank text[] := ARRAY['Kapital Bank','PAŞA Bank','ABB','Unibank','Bank Respublika','Xalq Bank'];
  b_bic  text[] := ARRAY['AIIB','PAHA','IBAZ','UBAZ','BRES','XALQ'];
  dispatchers text[] := ARRAY['Aysel Quliyeva <aysel@demo.az>','Kənan Əliyev <kenan@demo.az>','Leyla Hüseynova <leyla@demo.az>'];
  cancel_why text[] := ARRAY['Müştəri tarixi dəyişdi','Müştəri başqa daşıyıcı tapdı','Yük hazır deyil','Qiymət razılaşmadı',
                             'Səhv sifariş','Alıcı yükü qəbul etmir'];
  release_why text[] := ARRAY['Maşında texniki problem','Sürücü xəstələndi','Yükləmə nöqtəsində uzun gözləmə','Yol bağlıdır'];
  inc_code text[]  := ARRAY['TIRES','ENGINE','BRAKES','ELECTRICAL','COOLING','FUEL','ACCIDENT','OTHER'];
  inc_label text[] := ARRAY['Təkər','Mühərrik','Əyləc','Elektrik','Soyutma','Yanacaq','Qəza','Digər'];

  -- ---------------- iş dəyişənləri ----------------
  t_id bigint[] := '{}'; t_type text[] := '{}'; t_cap float8[] := '{}'; t_cpk float8[] := '{}'; t_age int[] := '{}';
  t_plate text[] := '{}'; t_free timestamptz[] := '{}'; t_lat float8[] := '{}'; t_lon float8[] := '{}';
  t_km float8[] := '{}'; t_drv bigint[] := '{}'; t_drvname text[] := '{}'; t_skill float8[] := '{}'; t_maint boolean[] := '{}';
  cu_id bigint[] := '{}'; cu_name text[] := '{}'; cu_w float8[] := '{}'; cu_from timestamptz[] := '{}'; cu_to timestamptz[] := '{}';
  cu_seg int[] := '{}'; cu_contact text[] := '{}'; cu_phone text[] := '{}'; cu_email text[] := '{}'; cu_tax text[] := '{}';
  cu_pay text[] := '{}';

  i int; j int; k int; n int; d date; v_now timestamptz := date_trunc('minute', now());
  v_start date; lam float8; mult float8; prog float8; m int; dow int;
  v_id bigint; v_oid bigint; v_aid bigint; v_iid bigint; v_did bigint;
  v_name text; v_seg int; v_cust int; v_t0 timestamptz; v_pc int; v_dc int; v_g int; v_tons float8;
  v_plat float8; v_plon float8; v_dlat float8; v_dlon float8; v_km float8; v_urgent boolean;
  v_pfrom timestamptz; v_pto timestamptz; v_dto timestamptz; v_price float8;
  w float8[]; best int; best_score float8; sc float8; cand int[]; v_pick int; pk float8; v_cost float8;
  v_assign timestamptz; v_start_t timestamptz; v_deliv timestamptz; v_hours float8; v_actor text; v_by text;
  v_status text; v_released boolean; v_break boolean; v_age float8; v_frac float8;
  v_ilat float8; v_ilon float8; v_inc int; v_btime timestamptz; v_rep int; v_attempts int; v_rep_t timestamptz;
  v_rep_km float8; v_free_at timestamptz; v_addr text; v_waited boolean; v_count int := 0; v_skill float8;
  v_rel_t timestamptz; v_old int; v_need timestamptz;
BEGIN
  -- Produksiya bazasında işləməsin: tətbiq prod profili ilə işə düşəndə app_env-ə "prod" yazır (V106)
  IF to_regclass('public.app_env') IS NOT NULL
     AND EXISTS (SELECT 1 FROM app_env WHERE env LIKE '%prod%') THEN
    RAISE EXCEPTION 'Bu baza produksiyadır (app_env = prod). Demo data yalnız dev/test bazasına yazılır.';
  END IF;
  IF EXISTS (SELECT 1 FROM truck WHERE notes LIKE '[DEMO]%') THEN
    RAISE EXCEPTION 'Demo data artıq var. Əvvəlcə scripts/analytics/demo-data-cleanup.sql işlədin.';
  END IF;
  PERFORM setseed(p_seed);
  v_start := (current_date - p_days);

  -- ======================= MAŞINLAR =======================
  FOR i IN 1 .. array_length(k_type, 1) LOOP
    j := 1 + (i * 7) % 6;
    v_age := CASE WHEN k_type[i] = 'DUMP' THEN 9 + (i % 8) ELSE 1 + ((i * 5) % 16) END;  -- 1..16 il
    INSERT INTO truck (plate, type, capacity_tons, cost_per_km, status, lat, lon, position_updated_at,
                       brand, model, manufacture_year, vin, axles, fuel_type, owner_type, has_tail_lift,
                       adr_certified, temp_min, temp_max, insurance_expiry, tech_inspection_expiry,
                       last_service_date, odometer_km, notes)
    VALUES (format('%s-DM-%s', lpad((10 + i * 2)::text, 2, '0'), lpad((100 + i * 13)::text, 3, '0')),
            k_type[i], k_cap[i], round((0.6 + k_cap[i] * 0.035)::numeric, 2), 'FREE',
            c_lat[1] + pg_temp.rnd(-0.05, 0.05), c_lon[1] + pg_temp.rnd(-0.05, 0.05), v_now,
            CASE WHEN k_type[i] = 'DUMP' THEN 'KAMAZ' WHEN k_type[i] = 'BOX' THEN 'Isuzu' ELSE k_brand[j] END,
            CASE WHEN k_type[i] = 'DUMP' THEN '65115' WHEN k_type[i] = 'BOX' THEN 'NQR' ELSE k_model[j] END,
            extract(year FROM current_date)::int - v_age::int,
            NULL, CASE WHEN k_cap[i] > 20 THEN 3 ELSE 2 END, 'DIESEL',
            CASE WHEN i % 9 = 0 THEN 'OWNER_OPERATOR' WHEN i % 13 = 0 THEN 'LEASED' ELSE 'COMPANY' END,
            k_type[i] IN ('BOX'), k_type[i] = 'TANKER',
            CASE WHEN k_type[i] = 'REFRIGERATED' THEN -20 END, CASE WHEN k_type[i] = 'REFRIGERATED' THEN 8 END,
            -- bir neçə maşının sənədi bitib / bitmək üzrədir
            current_date + CASE WHEN i IN (5, 23) THEN 12 WHEN i = 31 THEN -4 ELSE 60 + (i * 11) % 300 END,
            current_date + CASE WHEN i IN (14) THEN 20 WHEN i = 38 THEN -10 ELSE 40 + (i * 17) % 330 END,
            current_date - (20 + (i * 9) % 150),
            (v_age * pg_temp.rnd(55000, 85000))::int, c_marker)
    RETURNING id INTO v_id;
    t_id := t_id || v_id; t_type := t_type || k_type[i]; t_cap := t_cap || k_cap[i];
    t_cpk := t_cpk || round((0.6 + k_cap[i] * 0.035)::numeric, 2)::float8; t_age := t_age || v_age::int;
    t_plate := t_plate || format('%s-DM-%s', lpad((10 + i * 2)::text, 2, '0'), lpad((100 + i * 13)::text, 3, '0'));
    t_free := t_free || (v_start::timestamptz + interval '6 hours');
    t_lat := t_lat || c_lat[1]; t_lon := t_lon || c_lon[1]; t_km := t_km || 0::float8;
    t_maint := t_maint || (i IN (16, 33));
  END LOOP;

  -- ======================= SÜRÜCÜLƏR (45) =======================
  FOR i IN 1 .. 45 LOOP
    v_skill := pg_temp.gauss();
    v_name := n_first[1 + (i * 7) % array_length(n_first, 1)] || ' ' || n_last[1 + (i * 3) % array_length(n_last, 1)];
    INSERT INTO driver (full_name, phone, pin_hash, truck_id, active, national_id, birth_date, license_number,
                        license_categories, license_expiry, experience_years, address, email, emergency_contact_name,
                        emergency_contact_phone, hire_date, medical_expiry, adr_certified, notes)
    VALUES (v_name, '+99477900' || lpad(i::text, 4, '0'), c_pin,
            CASE WHEN i <= 40 THEN t_id[i] END, i <= 43,
            'DM' || lpad((i * 37 % 100000)::text, 5, '0'),
            current_date - ((24 + (i * 7) % 30) * 365 + i * 11),
            'DMO' || lpad((i * 7919 % 1000000)::text, 6, '0'),
            CASE WHEN i <= 40 AND t_type[i] = 'BOX' THEN 'B,C1' ELSE 'B,C,CE' END,
            current_date + CASE WHEN i IN (7, 29) THEN 15 WHEN i = 18 THEN -6 ELSE 120 + (i * 23) % 1500 END,
            greatest(1, round(4 + 4 * v_skill + pg_temp.rnd(0, 8)))::int,
            c_name[1 + (i % 3)] || ', ' || c_street[1 + i % 10],
            'demo.driver' || i || '@demo.az',
            n_first[1 + (i * 3) % 30] || ' ' || n_last[1 + (i * 7) % 20],
            '+99450900' || lpad(i::text, 4, '0'),
            v_start - (30 + (i * 41) % 1500),
            current_date + CASE WHEN i = 12 THEN 9 ELSE 90 + (i * 31) % 600 END,
            i <= 40 AND t_type[i] = 'TANKER', c_marker)
    RETURNING id INTO v_id;
    IF i <= 40 THEN
      t_drv := t_drv || v_id; t_drvname := t_drvname || v_name; t_skill := t_skill || v_skill;
    END IF;
  END LOOP;

  -- ======================= MÜŞTƏRİLƏR =======================
  FOR i IN 1 .. p_customers LOOP
    IF i % 5 = 0 THEN                                     -- 20% fiziki şəxs
      v_name := n_first[1 + (i * 11) % 30] || ' ' || n_last[1 + (i * 13) % 20];
      v_seg := (i / 5) % 4;
    ELSE
      j := 1 + (i * 7) % array_length(b_suf, 1);
      v_name := b_pre[1 + (i * 3) % array_length(b_pre, 1)] || ' ' || b_suf[j] || ' ' ||
                CASE WHEN i % 7 = 0 THEN 'ASC' ELSE 'MMC' END;
      IF EXISTS (SELECT 1 FROM unnest(cu_name) x WHERE x = v_name) THEN v_name := v_name || ' ' || i; END IF;
      v_seg := b_seg[j];
    END IF;
    k := 1 + i % 6;
    -- aktivlik pəncərəsi: 65% ilin əvvəlindən, 35% il ərzində qoşulub; 18% "itib" (churn)
    v_t0 := CASE WHEN random() < 0.65 THEN v_start::timestamptz - (random() * 400) * interval '1 day'
                 ELSE v_start::timestamptz + (random() * (p_days - 20)) * interval '1 day' END;
    v_free_at := CASE WHEN i % 11 = 0 OR random() < 0.10
                      THEN greatest(v_t0 + interval '40 days', v_now - (45 + random() * 200) * interval '1 day')
                      ELSE v_now + interval '1 day' END;
    v_status := CASE WHEN i IN (17, 61, 99) THEN 'BLOCKED' ELSE 'ACTIVE' END;
    INSERT INTO customer (customer_type, name, tax_id, legal_address, contact_name, phone, email, bank_name, bank_account,
                          contract_no, payment_terms_days, credit_limit, status, password_hash, notes, created_at)
    VALUES (CASE WHEN i % 5 = 0 THEN 'INDIVIDUAL' ELSE 'COMPANY' END, v_name,
            CASE WHEN i % 5 <> 0 THEN '99' || lpad(i::text, 8, '0') END,
            c_name[pg_temp.wpick(c_wp)] || ', ' || c_street[1 + i % 10] || ' ' || (i % 90 + 1),
            n_first[1 + (i * 5) % 30] || ' ' || n_last[1 + (i * 9) % 20],
            '+99455900' || lpad(i::text, 4, '0'), 'demo.customer' || i || '@demo.az',
            CASE WHEN i % 4 <> 0 THEN b_bank[k] END,
            CASE WHEN i % 4 <> 0 THEN 'AZ' || lpad((10 + i % 89)::text, 2, '0') || b_bic[k] || lpad((i::bigint * 982451653 % 100000000)::text, 20, '0') END,
            CASE WHEN i % 5 <> 0 AND i % 3 <> 0 THEN 'FD-' || extract(year FROM v_t0)::int || '/' || lpad(i::text, 3, '0') END,
            (ARRAY[0, 0, 15, 30, 30, 45])[1 + i % 6],
            CASE WHEN i % 6 IN (3, 4, 5) THEN (ARRAY[5000, 10000, 20000, 50000])[1 + i % 4] END,
            v_status, c_pwd, c_marker, v_t0 - interval '3 days')
    RETURNING id INTO v_id;
    cu_id := cu_id || v_id; cu_name := cu_name || v_name; cu_seg := cu_seg || v_seg;
    cu_w := cu_w || (1.0 / power(1 + ((i * 37) % p_customers), 0.95));   -- Pareto: az sayda böyük müştəri
    cu_from := cu_from || v_t0; cu_to := cu_to || v_free_at;
    cu_contact := cu_contact || (n_first[1 + (i * 5) % 30] || ' ' || n_last[1 + (i * 9) % 20]);
    cu_phone := cu_phone || ('+99455900' || lpad(i::text, 4, '0'));
    cu_email := cu_email || ('demo.customer' || i || '@demo.az');
    cu_tax := cu_tax || CASE WHEN i % 5 <> 0 THEN '99' || lpad(i::text, 8, '0') END;
    cu_pay := cu_pay || CASE WHEN i % 6 IN (0, 1) THEN 'CASH' WHEN i % 6 = 2 THEN 'CARD' ELSE 'BANK_TRANSFER' END;
  END LOOP;
  -- təsdiq gözləyən yeni müştərilər (sifarişsiz)
  FOR i IN 1 .. 4 LOOP
    INSERT INTO customer (customer_type, name, contact_name, phone, email, status, password_hash, notes, created_at)
    VALUES ('COMPANY', b_pre[i + 10] || ' ' || b_suf[i + 3] || ' MMC (yeni)', n_first[i + 10] || ' ' || n_last[i],
            '+99455999' || lpad(i::text, 4, '0'), 'demo.pending' || i || '@demo.az', 'PENDING', c_pwd, c_marker,
            v_now - (i * 7) * interval '1 hour');
  END LOOP;

  -- ======================= SİFARİŞLƏR (gün-gün, xronoloji) =======================
  FOR d IN SELECT generate_series(v_start, current_date - 1, interval '1 day')::date LOOP
    m := extract(month FROM d)::int; dow := extract(isodow FROM d)::int;
    prog := (d - v_start)::float8 / p_days;
    mult := (ARRAY[0.75, 0.80, 0.95, 1.05, 1.10, 1.05, 1.00, 1.05, 1.20, 1.30, 1.20, 0.90])[m]
          * (ARRAY[1.15, 1.10, 1.05, 1.05, 1.00, 0.55, 0.20])[dow]
          * (1 + p_growth * prog);
    IF (m = 1 AND extract(day FROM d) <= 2) OR (m = 3 AND extract(day FROM d) BETWEEN 20 AND 24) THEN
      mult := mult * 0.25;                                          -- Yeni il, Novruz
    END IF;
    lam := p_daily_base * mult;
    n := greatest(0, round(lam * pg_temp.rnd(0.8, 1.2)))::int;

    FOR k IN SELECT g FROM generate_series(1, n) g ORDER BY random() LOOP
      -- yaradılma vaxtı: səhər pik (08–19)
      v_t0 := d + (8 + 11 * power(random(), 1.4)) * interval '1 hour';

      -- müştəri: aktiv olanlar arasından çəkili
      w := '{}';
      FOR i IN 1 .. p_customers LOOP
        w := w || CASE WHEN v_t0 BETWEEN cu_from[i] AND cu_to[i] THEN cu_w[i] ELSE 0 END;
      END LOOP;
      v_cust := pg_temp.wpick(w);
      CONTINUE WHEN v_cust IS NULL;
      v_seg := cu_seg[v_cust];

      -- yük növü: seqment × mövsüm
      w := CASE v_seg WHEN 0 THEN s_w0 WHEN 1 THEN s_w1 WHEN 2 THEN s_w2 ELSE s_w3 END;
      w[2] := w[2] * CASE WHEN m BETWEEN 6 AND 8 THEN 1.7 WHEN m IN (12, 1, 2) THEN 0.6 ELSE 1 END;   -- soyuducu yayda
      w[6] := w[6] * CASE WHEN m BETWEEN 4 AND 10 THEN 1.4 WHEN m IN (12, 1, 2) THEN 0.4 ELSE 1 END;  -- tikinti mövsümü
      v_g := pg_temp.wpick(w);
      v_tons := round(pg_temp.rnd(g_min[v_g], g_max[v_g])::numeric, 1);

      -- marşrut: əsasən Bakı/Sumqayıtdan; payızda rayonlardan Bakıya məhsul
      IF m BETWEEN 8 AND 11 AND v_g IN (1, 2) AND random() < 0.35 THEN
        v_pc := c_agri[1 + floor(random() * array_length(c_agri, 1))::int]; v_dc := 1;
      ELSE
        v_pc := pg_temp.wpick(c_wp);
        w := c_wd; w[v_pc] := 0; v_dc := pg_temp.wpick(w);
      END IF;
      v_plat := c_lat[v_pc] + pg_temp.rnd(-0.03, 0.03); v_plon := c_lon[v_pc] + pg_temp.rnd(-0.03, 0.03);
      v_dlat := c_lat[v_dc] + pg_temp.rnd(-0.03, 0.03); v_dlon := c_lon[v_dc] + pg_temp.rnd(-0.03, 0.03);
      v_km := pg_temp.km(v_plat, v_plon, v_dlat, v_dlon);
      v_urgent := random() < 0.12;

      v_pfrom := date_trunc('hour', v_t0 + CASE WHEN v_urgent THEN pg_temp.rnd(1, 3) ELSE pg_temp.rnd(3, 40) END * interval '1 hour');
      v_pto := v_pfrom + interval '4 hours';
      v_dto := v_pto + ceil(v_km / c_speed * 1.15 + 7) * interval '1 hour';   -- müştəriyə verilən çatdırılma pəncərəsi

      -- qiymət (AZN): ton-km + minimum; təcili +25%; 3% boş qalır (data keyfiyyəti problemi)
      v_price := CASE WHEN random() < 0.03 THEN NULL ELSE
                 round((greatest(120, v_km * (1.1 + v_tons * 0.045) * g_rate[v_g])
                        * CASE WHEN v_urgent THEN 1.25 ELSE 1 END * pg_temp.rnd(0.9, 1.15) / 5)::numeric) * 5 END;

      -- ünvan: 3% "çirkli" yazılış (Gence, Baki...)
      v_addr := CASE WHEN random() < 0.03 THEN c_dirty[v_dc] ELSE c_name[v_dc] END || ', ' || c_street[1 + floor(random() * 10)::int];

      v_oid := nextval(pg_get_serial_sequence('orders', 'id'));
      INSERT INTO orders (id, order_no, customer_id, customer_name, contact_name, contact_phone, contact_email, tax_id,
                          reference_no, cargo_type, tons, cargo_description, volume_m3, packages_count, package_type,
                          declared_value, hazardous, un_number, temp_min, temp_max, fragile, stackable, urgent,
                          pickup_address, pickup_lat, pickup_lon, pickup_from, pickup_to,
                          dest_address, dest_lat, dest_lon, delivery_from, delivery_to,
                          needs_loading_help, needs_unloading_help, needs_insurance, price, currency,
                          payment_method, payer, invoice_required, status, created_at)
      VALUES (v_oid, format('166-%s-%s', extract(year FROM v_t0)::int, lpad(v_oid::text, 5, '0')),
              cu_id[v_cust], cu_name[v_cust], cu_contact[v_cust], cu_phone[v_cust], cu_email[v_cust], cu_tax[v_cust],
              'DEMO', g_code[v_g], v_tons, g_desc[v_g],
              CASE WHEN v_g IN (1, 2) THEN round((v_tons * pg_temp.rnd(2.2, 3.5))::numeric, 1) END,
              CASE WHEN v_g IN (1, 2) THEN (v_tons * 2)::int END,
              CASE v_g WHEN 1 THEN 'PALLET' WHEN 2 THEN 'BOX' WHEN 3 THEN 'BULK' WHEN 6 THEN 'BULK' ELSE 'OTHER' END,
              CASE WHEN random() < 0.4 THEN round((v_tons * pg_temp.rnd(800, 4000))::numeric, -2) END,
              v_g = 3, CASE WHEN v_g = 3 THEN '1202' END,
              CASE WHEN v_g = 2 THEN -18 END, CASE WHEN v_g = 2 THEN -15 END,
              random() < 0.05, v_g <> 5, v_urgent,
              c_name[v_pc] || ', ' || c_street[1 + floor(random() * 10)::int], v_plat, v_plon, v_pfrom, v_pto,
              v_addr, v_dlat, v_dlon, v_pto, v_dto,
              random() < 0.25, random() < 0.25, random() < 0.2, v_price, 'AZN',
              cu_pay[v_cust], CASE WHEN random() < 0.85 THEN 'SENDER' ELSE 'RECEIVER' END, cu_tax[v_cust] IS NOT NULL,
              'CREATED', v_t0);
      INSERT INTO order_event (order_id, type, message, actor, created_at)
      VALUES (v_oid, 'CREATED', format('Sifariş yaradıldı (166-%s-%s)', extract(year FROM v_t0)::int, lpad(v_oid::text, 5, '0')),
              'SYSTEM', v_t0);
      v_count := v_count + 1;

      -- 3%: müştəri təyinatdan əvvəl ləğv edir
      IF random() < 0.03 THEN
        v_btime := v_t0 + pg_temp.rnd(0.3, 5) * interval '1 hour';
        UPDATE orders SET status = 'CANCELLED' WHERE id = v_oid;
        INSERT INTO order_event (order_id, type, message, actor, created_at)
        VALUES (v_oid, 'CANCELLED', 'Sifariş ləğv edildi: ' || cancel_why[1 + floor(random() * 6)::int], cu_contact[v_cust], v_btime);
        CONTINUE;
      END IF;

      -- ---------- maşın seçimi (tətbiqin bal düsturu ilə) ----------
      -- planlı sifarişə maşın yükləmədən ~4 saat əvvəl lazımdır; təcili/yaxın olanlara dərhal
      v_need := greatest(v_t0, v_pfrom - interval '4 hours');
      best := NULL; best_score := NULL; cand := '{}'; v_waited := false;
      FOR i IN 1 .. array_length(t_id, 1) LOOP
        CONTINUE WHEN t_cap[i] < v_tons;
        CONTINUE WHEN NOT (
             (v_g = 1 AND t_type[i] IN ('TENT', 'CONTAINER', 'BOX')) OR (v_g = 2 AND t_type[i] = 'REFRIGERATED')
          OR (v_g = 3 AND t_type[i] = 'TANKER') OR (v_g = 4 AND t_type[i] IN ('CONTAINER', 'FLATBED'))
          OR (v_g = 5 AND t_type[i] = 'FLATBED') OR (v_g = 6 AND t_type[i] = 'DUMP'));
        CONTINUE WHEN t_free[i] > v_need + interval '2 hours';
        pk := pg_temp.km(t_lat[i], t_lon[i], v_plat, v_plon);
        sc := CASE WHEN v_urgent THEN (pk + v_km) / c_speed * 60 + (t_cap[i] - v_tons) * 2
                   ELSE (pk + v_km) * t_cpk[i] + (t_cap[i] - v_tons) * 8 END;
        cand := cand || i;
        IF best_score IS NULL OR sc < best_score THEN best := i; best_score := sc; END IF;
      END LOOP;

      IF best IS NULL THEN
        -- boş uyğun maşın yoxdur: 24 saat ərzində boşalan varsa gözləyir, yoxsa ləğv
        FOR i IN 1 .. array_length(t_id, 1) LOOP
          CONTINUE WHEN t_cap[i] < v_tons;
          CONTINUE WHEN NOT (
               (v_g = 1 AND t_type[i] IN ('TENT', 'CONTAINER', 'BOX')) OR (v_g = 2 AND t_type[i] = 'REFRIGERATED')
            OR (v_g = 3 AND t_type[i] = 'TANKER') OR (v_g = 4 AND t_type[i] IN ('CONTAINER', 'FLATBED'))
            OR (v_g = 5 AND t_type[i] = 'FLATBED') OR (v_g = 6 AND t_type[i] = 'DUMP'));
          IF t_free[i] <= v_need + interval '24 hours' AND (best IS NULL OR t_free[i] < t_free[best]) THEN best := i; END IF;
        END LOOP;
        IF best IS NULL THEN
          UPDATE orders SET status = 'CANCELLED' WHERE id = v_oid;
          INSERT INTO order_event (order_id, type, message, actor, created_at)
          VALUES (v_oid, 'CANCELLED', 'Sifariş ləğv edildi: uyğun boş maşın tapılmadı', dispatchers[1 + floor(random() * 3)::int],
                  v_need + pg_temp.rnd(2, 8) * interval '1 hour');
          CONTINUE;
        END IF;
        v_waited := true;
        pk := pg_temp.km(t_lat[best], t_lon[best], v_plat, v_plon);
        best_score := CASE WHEN v_urgent THEN (pk + v_km) / c_speed * 60 + (t_cap[best] - v_tons) * 2
                           ELSE (pk + v_km) * t_cpk[best] + (t_cap[best] - v_tons) * 8 END;
      END IF;

      -- kim təyin edir: 62% avtomatik, 23% dispetçer, 15% sürücü hovuzdan götürür
      v_pick := best; v_by := 'AUTO';
      sc := random();
      IF NOT v_waited AND sc < 0.23 AND array_length(cand, 1) >= 2 THEN
        -- dispetçer ilk 3 namizəd arasından ən "etibarlı" sürücünü seçir
        v_by := dispatchers[1 + floor(random() * 3)::int];
        FOR i IN 1 .. array_length(cand, 1) LOOP
          IF t_skill[cand[i]] > t_skill[v_pick] AND random() < 0.6 THEN v_pick := cand[i]; END IF;
        END LOOP;
      ELSIF v_waited AND sc < 0.23 THEN
        v_by := dispatchers[1 + floor(random() * 3)::int];       -- gözləmədə də dispetçer təyin edə bilər
      ELSIF sc > 0.85 THEN
        v_by := 'DRIVER:' || t_drvname[v_pick];
      END IF;

      v_assign := greatest(v_need + CASE WHEN v_urgent THEN pg_temp.rnd(2, 15) ELSE pg_temp.rnd(5, 70) END * interval '1 minute',
                           t_free[v_pick]);
      -- günün ikinci yarısında və həftəsonu təyinat daha gec
      IF extract(hour FROM v_assign) >= 18 OR extract(isodow FROM v_assign) >= 6 THEN
        v_assign := v_assign + pg_temp.rnd(0.5, 3) * interval '1 hour';
      END IF;
      pk := pg_temp.km(t_lat[v_pick], t_lon[v_pick], v_plat, v_plon);
      v_cost := (pk + v_km) * t_cpk[v_pick];
      sc := CASE WHEN v_urgent THEN (pk + v_km) / c_speed * 60 + (t_cap[v_pick] - v_tons) * 2
                 ELSE v_cost + (t_cap[v_pick] - v_tons) * 8 END;

      INSERT INTO assignment (order_id, truck_id, distance_km, eta_hours, cost, score, reason, assigned_by, created_at,
                              kind, pickup_lat, pickup_lon, pickup_km, pickup_eta_hours)
      VALUES (v_oid, t_id[v_pick], round((pk + v_km)::numeric, 1), round(((pk + v_km) / c_speed)::numeric, 2),
              round(v_cost::numeric, 2), round(sc::numeric, 2),
              CASE WHEN v_pick = best THEN 'Tip və tutum uyğundur; ' ||
                   CASE WHEN v_urgent THEN 'Təcili rejim: gəliş vaxtı üstün tutuldu' ELSE 'Ümumi xərc və tutum itkisi nəzərə alındı' END
                   ELSE 'Dispetçer seçimi' END,
              v_by, v_assign, 'INITIAL', v_plat, v_plon, round(pk::numeric, 1), round((pk / c_speed)::numeric, 2))
      RETURNING id INTO v_aid;
      UPDATE orders SET status = 'TRUCK_ASSIGNED' WHERE id = v_oid;
      INSERT INTO order_event (order_id, type, message, actor, created_at)
      VALUES (v_oid, CASE WHEN v_by LIKE 'DRIVER:%' THEN 'ACCEPTED' ELSE 'ASSIGNED' END,
              CASE WHEN v_by LIKE 'DRIVER:%' THEN t_drvname[v_pick] || ' sifarişi qəbul etdi (' || t_plate[v_pick] || ')'
                   ELSE t_plate[v_pick] || ' maşını təyin olundu (' || v_by || ')' END,
              CASE WHEN v_by LIKE 'DRIVER:%' THEN t_drvname[v_pick] ELSE v_by END, v_assign);

      -- sürücü imtinası (zəif sürücülərdə daha çox) → başqa maşına yenidən təyinat
      IF random() < greatest(0.005, 0.03 - 0.015 * t_skill[v_pick]) AND array_length(cand, 1) >= 2 THEN
        v_rel_t := v_assign + pg_temp.rnd(0.3, 3) * interval '1 hour';
        INSERT INTO order_event (order_id, type, message, actor, created_at)
        VALUES (v_oid, 'RELEASED', 'Yük hovuza qaytarıldı: ' || release_why[1 + floor(random() * 4)::int], t_drvname[v_pick], v_rel_t);
        v_old := v_pick;
        t_free[v_old] := greatest(t_free[v_old], v_rel_t + pg_temp.rnd(1, 6) * interval '1 hour');
        FOR i IN 1 .. array_length(cand, 1) LOOP
          IF cand[i] <> v_old AND t_free[cand[i]] <= v_rel_t THEN v_pick := cand[i]; EXIT; END IF;
        END LOOP;
        IF v_pick = v_old THEN
          UPDATE orders SET status = 'CANCELLED' WHERE id = v_oid;
          INSERT INTO order_event (order_id, type, message, actor, created_at)
          VALUES (v_oid, 'CANCELLED', 'Sifariş ləğv edildi: sürücü imtinasından sonra maşın tapılmadı', dispatchers[1], v_rel_t + interval '2 hours');
          CONTINUE;
        END IF;
        v_assign := v_rel_t + pg_temp.rnd(10, 60) * interval '1 minute';
        pk := pg_temp.km(t_lat[v_pick], t_lon[v_pick], v_plat, v_plon);
        v_cost := (pk + v_km) * t_cpk[v_pick];
        INSERT INTO assignment (order_id, truck_id, distance_km, eta_hours, cost, score, reason, assigned_by, created_at,
                                kind, pickup_lat, pickup_lon, pickup_km, pickup_eta_hours)
        VALUES (v_oid, t_id[v_pick], round((pk + v_km)::numeric, 1), round(((pk + v_km) / c_speed)::numeric, 2),
                round(v_cost::numeric, 2), round((v_cost + (t_cap[v_pick] - v_tons) * 8)::numeric, 2),
                'Tip və tutum uyğundur; yenidən təyinat', 'AUTO', v_assign, 'INITIAL', v_plat, v_plon,
                round(pk::numeric, 1), round((pk / c_speed)::numeric, 2))
        RETURNING id INTO v_aid;
        INSERT INTO order_event (order_id, type, message, actor, created_at)
        VALUES (v_oid, 'ASSIGNED', t_plate[v_pick] || ' maşını təyin olundu (AUTO)', 'AUTO', v_assign);
      END IF;

      -- 2%: müştəri təyinatdan sonra, yola çıxmazdan əvvəl ləğv edir
      IF random() < 0.02 THEN
        v_rel_t := v_assign + pg_temp.rnd(0.5, 4) * interval '1 hour';
        UPDATE orders SET status = 'CANCELLED' WHERE id = v_oid;
        INSERT INTO order_event (order_id, type, message, actor, created_at)
        VALUES (v_oid, 'CANCELLED', 'Sifariş ləğv edildi: ' || cancel_why[1 + floor(random() * 6)::int], cu_contact[v_cust], v_rel_t);
        t_free[v_pick] := greatest(t_free[v_pick], v_rel_t);
        CONTINUE;
      END IF;

      -- ---------- reys ----------
      -- yükləməyə gediş + yükləmə; yükləmə pəncərəsindən tez başlamır
      v_start_t := greatest(v_assign + (pk / c_real_speed + pg_temp.rnd(0.5, 2)) * interval '1 hour', v_pfrom + pg_temp.rnd(0.3, 1.5) * interval '1 hour');
      INSERT INTO order_event (order_id, type, message, actor, created_at)
      VALUES (v_oid, 'STARTED', 'Yola çıxdı', t_drvname[v_pick], v_start_t);

      -- yol vaxtı: real sürət 53 km/s (tətbiq 60 götürür), qış +10%, sürücü fərqi, təsadüf
      v_hours := v_km / c_real_speed
               * (1 + 0.10 * pg_temp.gauss() - 0.05 * t_skill[v_pick] + CASE WHEN m IN (12, 1, 2) THEN 0.10 ELSE 0 END)
               + pg_temp.rnd(0.5, 2);                                  -- boşaltma
      v_hours := greatest(v_hours, v_km / 90 + 0.5);

      -- nasazlıq ehtimalı: maşının yaşı və məsafə ilə artır, yayda soyutma problemləri
      v_age := t_age[v_pick];
      v_break := random() < (0.004 + 0.0016 * v_age) * (v_km / 250) * CASE WHEN m BETWEEN 6 AND 8 THEN 1.3 ELSE 1 END;

      IF v_break THEN
        w := ARRAY[30, 18 + v_age, 12, 12, CASE WHEN m BETWEEN 6 AND 8 THEN 22 ELSE 8 END, 6,
                   CASE WHEN m IN (12, 1, 2) THEN 9 ELSE 5 END, 7];
        v_inc := pg_temp.wpick(w);
        v_frac := pg_temp.rnd(0.2, 0.8);
        v_ilat := v_plat + (v_dlat - v_plat) * v_frac + pg_temp.rnd(-0.05, 0.05);
        v_ilon := v_plon + (v_dlon - v_plon) * v_frac + pg_temp.rnd(-0.05, 0.05);
        v_btime := v_start_t + v_hours * v_frac * interval '1 hour';
        UPDATE orders SET status = 'BREAKDOWN' WHERE id = v_oid;
        INSERT INTO order_event (order_id, type, message, actor, created_at)
        VALUES (v_oid, 'BREAKDOWN', t_plate[v_pick] || ' maşını dayandı (' || inc_label[v_inc] || ')', t_drvname[v_pick], v_btime);

        -- əvəzedici: boş və uyğun maşın; tapılmayanda 30 saniyədən bir axtarış (cəhdlər)
        v_rep := NULL; v_attempts := 1; v_rep_t := v_btime + interval '30 seconds';
        WHILE v_rep IS NULL AND v_attempts <= 12 LOOP
          FOR i IN 1 .. array_length(t_id, 1) LOOP
            CONTINUE WHEN i = v_pick OR t_cap[i] < v_tons OR t_free[i] > v_rep_t;
            CONTINUE WHEN NOT (
                 (v_g = 1 AND t_type[i] IN ('TENT', 'CONTAINER', 'BOX')) OR (v_g = 2 AND t_type[i] = 'REFRIGERATED')
              OR (v_g = 3 AND t_type[i] = 'TANKER') OR (v_g = 4 AND t_type[i] IN ('CONTAINER', 'FLATBED'))
              OR (v_g = 5 AND t_type[i] = 'FLATBED') OR (v_g = 6 AND t_type[i] = 'DUMP'));
            IF v_rep IS NULL OR pg_temp.km(t_lat[i], t_lon[i], v_ilat, v_ilon) < pg_temp.km(t_lat[v_rep], t_lon[v_rep], v_ilat, v_ilon) THEN
              v_rep := i;
            END IF;
          END LOOP;
          IF v_rep IS NULL THEN
            INSERT INTO order_event (order_id, type, message, actor, created_at)
            VALUES (v_oid, 'REPLACEMENT_SEARCH', 'Boş maşın tapılmadı, axtarış davam edir (cəhd ' || v_attempts || ')', 'SYSTEM', v_rep_t);
            v_attempts := v_attempts + 1;
            v_rep_t := v_rep_t + (CASE WHEN v_attempts > 4 THEN 30 ELSE 0.5 END) * interval '1 minute';
          END IF;
        END LOOP;

        INSERT INTO incident (order_id, truck_id, driver_id, type, description, lat, lon, status, attempts, last_attempt_at, created_at)
        VALUES (v_oid, t_id[v_pick], t_drv[v_pick], inc_code[v_inc], NULL, v_ilat, v_ilon, 'AWAITING_TRUCK', v_attempts, v_rep_t, v_btime)
        RETURNING id INTO v_iid;

        IF v_rep IS NOT NULL THEN
          v_rep_km := pg_temp.km(t_lat[v_rep], t_lon[v_rep], v_ilat, v_ilon);
          INSERT INTO assignment (order_id, truck_id, distance_km, eta_hours, cost, score, reason, assigned_by, created_at,
                                  kind, incident_id, pickup_lat, pickup_lon, pickup_km, pickup_eta_hours)
          VALUES (v_oid, t_id[v_rep], round((v_rep_km + v_km * (1 - v_frac))::numeric, 1),
                  round(((v_rep_km + v_km * (1 - v_frac)) / c_speed)::numeric, 2),
                  round(((v_rep_km + v_km * (1 - v_frac)) * t_cpk[v_rep])::numeric, 2),
                  round((v_rep_km / c_speed * 60)::numeric, 2), 'Əvəzedici maşın: nasazlıq nöqtəsinə ən yaxın boş maşın',
                  'SYSTEM', v_rep_t, 'REPLACEMENT', v_iid, v_ilat, v_ilon, round(v_rep_km::numeric, 1),
                  round((v_rep_km / c_speed)::numeric, 2))
          RETURNING id INTO v_aid;
          INSERT INTO order_event (order_id, type, message, actor, created_at)
          VALUES (v_oid, 'REPLACEMENT_ASSIGNED', format('Əvəzedici maşın çağırıldı: %s, nasazlıq nöqtəsinə təxminən %s km (%s saat)',
                  t_plate[v_rep], round(v_rep_km), round((v_rep_km / c_speed)::numeric, 1)), 'SYSTEM', v_rep_t);
          v_btime := v_rep_t + (v_rep_km / c_real_speed + pg_temp.rnd(0.5, 1.5)) * interval '1 hour';
          INSERT INTO order_event (order_id, type, message, actor, created_at)
          VALUES (v_oid, 'CARGO_PICKED_UP', 'Yük əvəzedici maşına götürüldü', t_drvname[v_rep], v_btime);
          v_deliv := v_btime + (v_km * (1 - v_frac) / c_real_speed + pg_temp.rnd(0.5, 1.5)) * interval '1 hour';
          UPDATE incident SET status = 'CLOSED', replacement_truck_id = t_id[v_rep], replacement_assignment_id = v_aid,
                              replacement_assigned_at = v_rep_t, closed_at = v_deliv WHERE id = v_iid;
          -- əvəzedici maşın çatdırma yerində boşalır; xarab maşın 1–4 gün təmirdə
          t_free[v_rep] := v_deliv + pg_temp.rnd(1, 6) * interval '1 hour';
          t_lat[v_rep] := v_dlat; t_lon[v_rep] := v_dlon; t_km[v_rep] := t_km[v_rep] + v_rep_km + v_km * (1 - v_frac);
          t_free[v_pick] := v_btime + pg_temp.rnd(24, 96) * interval '1 hour';
          t_lat[v_pick] := v_ilat; t_lon[v_pick] := v_ilon; t_km[v_pick] := t_km[v_pick] + pk + v_km * v_frac;
          v_actor := t_drvname[v_rep];
        ELSE
          -- əvəzedici tapılmadı: maşın yerində təmir olunub yükü özü çatdırır
          v_deliv := v_btime + (pg_temp.rnd(6, 20) + v_km * (1 - v_frac) / c_real_speed) * interval '1 hour';
          UPDATE incident SET status = 'CLOSED', closed_at = v_deliv WHERE id = v_iid;
          t_free[v_pick] := v_deliv + pg_temp.rnd(2, 10) * interval '1 hour';
          t_lat[v_pick] := v_dlat; t_lon[v_pick] := v_dlon; t_km[v_pick] := t_km[v_pick] + pk + v_km;
          v_actor := t_drvname[v_pick];
        END IF;
      ELSE
        v_deliv := v_start_t + v_hours * interval '1 hour';
        t_free[v_pick] := v_deliv + pg_temp.rnd(1, 8) * interval '1 hour';
        t_lat[v_pick] := v_dlat; t_lon[v_pick] := v_dlon; t_km[v_pick] := t_km[v_pick] + pk + v_km;
        v_actor := t_drvname[v_pick];
      END IF;

      IF v_deliv > v_now THEN
        -- hələ bitməyib (dünən axşam yaradılanlar): status olduğu kimi qalır
        UPDATE orders SET status = CASE WHEN v_break THEN 'BREAKDOWN' ELSE 'IN_TRANSIT' END WHERE id = v_oid;
        DELETE FROM order_event WHERE order_id = v_oid AND created_at > v_now;
        IF v_break THEN
          UPDATE incident SET replacement_assignment_id = NULL, replacement_truck_id = NULL, replacement_assigned_at = NULL
           WHERE id = v_iid AND replacement_assigned_at > v_now;
          DELETE FROM assignment WHERE order_id = v_oid AND kind = 'REPLACEMENT' AND created_at > v_now;
          UPDATE incident SET closed_at = NULL,
                 status = CASE WHEN replacement_truck_id IS NULL THEN 'AWAITING_TRUCK' ELSE 'REPLACEMENT_ASSIGNED' END
           WHERE id = v_iid;
        END IF;
        CONTINUE;
      END IF;
      UPDATE orders SET status = 'DELIVERED' WHERE id = v_oid;
      INSERT INTO order_event (order_id, type, message, actor, created_at)
      VALUES (v_oid, 'DELIVERED', 'Çatdırıldı', v_actor, v_deliv);
    END LOOP;
  END LOOP;

  -- ======================= bu gün gözləyən sifarişlər (növbə) =======================
  FOR k IN 1 .. 9 LOOP
    v_cust := 1 + (k * 13) % p_customers; v_g := 1 + k % 4; v_dc := 2 + k % 16;
    v_tons := round(pg_temp.rnd(g_min[v_g], least(g_max[v_g], 18))::numeric, 1);
    v_t0 := v_now - (k * 23) * interval '1 minute';
    v_oid := nextval(pg_get_serial_sequence('orders', 'id'));
    INSERT INTO orders (id, order_no, customer_id, customer_name, contact_name, contact_phone, reference_no, cargo_type, tons,
                        pickup_address, pickup_lat, pickup_lon, pickup_from, pickup_to, dest_address, dest_lat, dest_lon,
                        delivery_from, delivery_to, urgent, price, currency, payment_method, payer, status, created_at)
    VALUES (v_oid, format('166-%s-%s', extract(year FROM v_t0)::int, lpad(v_oid::text, 5, '0')), cu_id[v_cust], cu_name[v_cust],
            cu_contact[v_cust], cu_phone[v_cust], 'DEMO', g_code[v_g], v_tons, 'Bakı, Sənaye zonası', 40.40, 49.85,
            date_trunc('hour', v_now) + interval '3 hours', date_trunc('hour', v_now) + interval '7 hours',
            c_name[v_dc] || ', ' || c_street[1 + k % 10], c_lat[v_dc], c_lon[v_dc],
            date_trunc('hour', v_now) + interval '7 hours', date_trunc('hour', v_now) + interval '20 hours',
            k IN (2, 6), round((300 + v_tons * 40)::numeric, -1), 'AZN', cu_pay[v_cust], 'SENDER', 'CREATED', v_t0);
    INSERT INTO order_event (order_id, type, message, actor, created_at)
    VALUES (v_oid, 'CREATED', format('Sifariş yaradıldı (166-%s-%s)', extract(year FROM v_t0)::int, lpad(v_oid::text, 5, '0')), 'SYSTEM', v_t0);
  END LOOP;

  -- ======================= maşınların son vəziyyəti =======================
  FOR i IN 1 .. array_length(t_id, 1) LOOP
    UPDATE truck SET lat = t_lat[i], lon = t_lon[i], position_updated_at = v_now,
                     odometer_km = odometer_km + t_km[i]::int,
                     status = CASE
                       WHEN t_maint[i] THEN 'MAINTENANCE'
                       WHEN EXISTS (SELECT 1 FROM assignment a JOIN orders o ON o.id = a.order_id
                                    WHERE a.truck_id = t_id[i] AND o.status IN ('TRUCK_ASSIGNED', 'IN_TRANSIT')
                                      AND a.id = (SELECT max(a2.id) FROM assignment a2 WHERE a2.order_id = o.id)) THEN 'BUSY'
                       ELSE 'FREE' END
     WHERE id = t_id[i];
  END LOOP;

  RAISE NOTICE 'Demo data hazırdır: % sifariş, % hadisə, % nasazlıq',
    v_count, (SELECT count(*) FROM order_event e JOIN orders o ON o.id = e.order_id WHERE o.reference_no = 'DEMO'),
    (SELECT count(*) FROM incident i JOIN orders o ON o.id = i.order_id WHERE o.reference_no = 'DEMO');
END
$demo$;
