# Data analitika üçün demo data

Real data yığılana qədər analitikin SQL sorğularını, dashboard-ları və hesablama qaydalarını hazırlaya bilməsi üçün
**sintetik (saxta) data**. Bu datadan çıxan "nəticələr" generatorun qaydalarıdır, biznes qərarı üçün deyil,
yalnız alətləri və metodları hazırlamaq üçündür.

> ⚠️ Yalnız dev / test bazası üçündür. Produksiya bazasında işlətməyin.

## Nə yaranır

| | Say | Qeyd |
|---|---|---|
| Maşın | 40 | 11 tentli, 6 soyuducu, 5 sistern, 5 konteyner, 4 platforma, 4 furqon, 5 özüboşaldan; 1–16 yaşında |
| Sürücü | 45 | 40-ı maşına bağlı, 3 ehtiyat, 2 passiv |
| Müştəri | 154 | 150 aktiv/bloklanmış (80% şirkət, 20% fiziki şəxs) + 4 təsdiq gözləyən |
| Sifariş | ~12 000 | son 365 gün + bu gün gözləyən 9 sifariş |
| Hadisə (`order_event`) | ~47 000 | hər sifarişin tam xronologiyası |
| Təyinat (`assignment`) | ~11 400 | ~200-ü əvəzedici reys |
| Nasazlıq (`incident`) | ~210 | |

Eyni seed (`p_seed`) hər dəfə eyni datanı verir. Parametrlər skriptin əvvəlindədir: gün sayı, gündəlik sifariş,
artım, müştəri sayı.

## Necə işlətmək

**DataGrip:** `freight` bazasında yeni konsol açın, `scripts/analytics/demo-data.sql` faylını açıb **bütövlükdə** işlədin.
Müvəqqəti funksiyalar istifadə olunur, ona görə hamısı bir sessiyada getməlidir. Təxminən 3–30 saniyə çəkir.

**psql:**
```bash
psql -h localhost -U postgres -d freight -f scripts/analytics/demo-data.sql
```

**Docker:**
```bash
docker compose exec -T db psql -U freight -d freight < scripts/analytics/demo-data.sql
```

**Silmək:** `scripts/analytics/demo-data-cleanup.sql`. Yalnız nişanlı qeydləri silir, real data qalır.
Skript ikinci dəfə işlədilsə dayanır və əvvəlcə təmizləməyi tələb edir.

**Nişanlar:** `orders.reference_no = 'DEMO'`; maşın, sürücü və müştərinin `notes` sahəsi `'[DEMO]…'` ilə başlayır;
e-poçtlar `@demo.az`; nömrələr `XX-DM-XXX`.

**Giriş:**
- Demo müştərilər: `demo.customer1@demo.az` … `demo.customer150@demo.az`, parol `Demo1234`.
- Demo sürücülər: `demo.driver1@demo.az` … `demo.driver45@demo.az`, PİN `1234`.

## Necə yaranır

Generator tətbiqin öz məntiqini təkrarlayır:
- Gün-gün, xronoloji: hər sifariş üçün yalnız həmin an **boş olan** uyğun maşınlar namizəddir. Eyni maşın eyni anda iki reysdə olmur, bu yoxlanılıb.
- Maşın tətbiqin bal düsturu ilə seçilir: `xərc + boş tutum × 8`; təcili sifarişdə `vaxt × 60 + boş tutum × 2`.
- Yük növü və maşın növü uyğunluğu tətbiqdəki kimidir.
- Maşın reysdən sonra çatdırma yerində qalır, növbəti yükə oradan gedir.
- Xarab maşın 1–4 gün təmirdə olur, əvəzedici maşın nasazlıq nöqtəsinə ən yaxın boş maşındır.

## Datanın içinə qoyulmuş qanunauyğunluqlar (cavab açarı)

Analitik öz metodları ilə bunları **özü tapmalıdır**. Bu siyahı metodun düzgün işlədiyini yoxlamaq üçündür.
Rəqəmlər standart parametrlərlə alınıb.

| # | Mövzu | Generatordakı qayda | Datada nə görünür |
|---|---|---|---|
| 1 | Mövsüm | ay əmsalları: yanvar 0,75 … oktyabr 1,30 | oktyabrda sifariş yanvardan ~2,4 dəfə çox (trend daxil) |
| 2 | Trend | il ərzində tələb +40% | ilin sonunda gündəlik sifariş daha çox |
| 3 | Həftə günü | B.e. 1,15 … Şənbə 0,55, Bazar 0,20 | B.e. ~2 250, Bazar ~380 sifariş |
| 4 | Bayramlar | 1–2 yanvar və 20–24 mart ×0,25 | həmin günlərdə kəskin enmə |
| 5 | Parkın çatışmazlığı | sabit 40 maşın, artan tələb | "uyğun boş maşın tapılmadı" ləğvləri sentyabr–noyabrda ~10–12%, qışda <1%; həmin aylarda vaxtında çatdırma 68–74%, qışda 91–95% |
| 6 | Soyuducu yayda | dondurulmuş yük tələbi yayda ×1,7, cəmi 6 soyuducu | yayda soyuducu üçün "maşın tapılmadı" 5,9%, digər fəsillərdə 2,7% |
| 7 | ETA xətası | tətbiq 60 km/s götürür, real orta 53 km/s + boşaltma 0,5–2 saat | real yol vaxtı ETA-dan orta hesabla ~45% çoxdur, yəni `routing.average-speed-kmh` düzəldilməlidir |
| 8 | Qış yolu | qışda yol vaxtı +10% | real sürət qışda ~40, digər fəsillərdə ~43 km/s |
| 9 | Maşının yaşı və nasazlıq | ehtimal `0,4% + 0,16% × yaş` (250 km-ə) | 10 000 km-ə nasazlıq: 0–5 il 0,19 · 6–10 il 0,36 · 11+ il 0,61 |
| 10 | Nasazlıq növü | mühərrik nasazlığı yaşla artır, soyutma yayda ×2,75, qəza qışda ×1,8 | ENGINE ən çox; COOLING yay aylarında |
| 11 | Sürücü fərqi | hər sürücünün gizli "bacarıq" əmsalı: yol vaxtı və imtina ehtimalı | sürücülər arasında vaxtında çatdırma 66–93%; hər sürücüdə 177–347 reys (müqayisə üçün kifayətdir) |
| 12 | Sürücü imtinası | zəif sürücülərdə daha çox | ~180 `RELEASED` hadisəsi, bir neçə sürücüdə cəmlənib |
| 13 | Dispetçer seçimi | 23% hallarda dispetçer ilk namizədlər arasından daha "etibarlı" sürücünü seçir | dispetçer daha təcrübəli sürücü seçir (10,3 il, avtomatikdə 7,9), amma maşın ~50 km uzaqdadır və reys ~17% bahadır; vaxtında faiz yaxşılaşmır |
| 14 | Pareto | müştəri çəkisi `1 / rank^0,95` | ən böyük 20% müştəri sifarişlərin ~71%-ini verir |
| 15 | İtən müştərilər | ~18% müştəri il ərzində sifarişi dayandırır | 10+ sifarişi olub, son 60 gündə sifarişi olmayan ~22 müştəri |
| 16 | Müştəri seqmenti | tikinti şirkətləri əsasən qum/çınqıl və texnika, maye müştəriləri yanacaq daşıdır | müştəri ilə yük növü güclü bağlıdır |
| 17 | Payız axını | avqust–noyabrda quru və dondurulmuş yüklərin 35%-i rayonlardan Bakıya | həmin aylarda Bakıya gələn marşrutlar artır |
| 18 | Təcili sifariş | 12%, qiymət +25%, maşın tez təyin olunur | təcili sifarişdə təyinat müddəti qısadır, gəlir yüksəkdir |
| 19 | Həftəsonu və axşam | saat 18-dən sonra və həftəsonu təyinat +0,5–3 saat | təyinat müddəti həmin vaxtlarda uzundur |

### Data keyfiyyəti "tələləri" (bilərəkdən)

| Problem | Həcm | Analitik nə etməlidir |
|---|---|---|
| Qiymət boşdur (`price IS NULL`) | ~3% | gəlir hesabında nəzərə almaq, backend-də sahəni məcburi etməyi tövsiyə etmək |
| Şəhər adı səhv yazılıb (`Gence`, `Baki`, `Seki`…) | ~260 sifariş | təmizləmə cədvəli, backend-də ayrıca şəhər sahəsi tövsiyəsi |
| Sənədi bitmiş və ya bitmək üzrə maşın/sürücü | bir neçə | dashboard xəbərdarlığı |

## Başlanğıc sorğular

**Sifarişin xronologiyası (hər sifariş bir sətir):**
```sql
CREATE OR REPLACE VIEW v_order_timeline AS
SELECT o.id, o.order_no, o.customer_id, o.cargo_type, o.tons, o.urgent, o.price, o.status,
       o.pickup_from, o.delivery_to,
       min(e.created_at) FILTER (WHERE e.type = 'CREATED')                  AS created_at,
       min(e.created_at) FILTER (WHERE e.type IN ('ASSIGNED', 'ACCEPTED'))  AS assigned_at,
       min(e.created_at) FILTER (WHERE e.type = 'STARTED')                  AS started_at,
       max(e.created_at) FILTER (WHERE e.type = 'DELIVERED')                AS delivered_at,
       max(e.created_at) FILTER (WHERE e.type = 'CANCELLED')                AS cancelled_at,
       count(*)          FILTER (WHERE e.type = 'RELEASED')                 AS releases,
       bool_or(e.type = 'BREAKDOWN')                                        AS had_breakdown
FROM orders o JOIN order_event e ON e.order_id = o.id
GROUP BY o.id;
```

**Ay üzrə vaxtında çatdırma:**
```sql
SELECT date_trunc('month', created_at) AS ay,
       count(*) FILTER (WHERE delivered_at IS NOT NULL) AS catdirilib,
       round(100.0 * avg((delivered_at <= delivery_to)::int) FILTER (WHERE delivered_at IS NOT NULL), 1) AS vaxtinda_pct
FROM v_order_timeline GROUP BY 1 ORDER BY 1;
```

**ETA dəqiqliyi** (`eta_hours` yükləməyə gedişi də daxil edir, ona görə yalnız yükləmədən çatdırılmaya qədərki hissə götürülür):
```sql
SELECT round(avg(
         extract(epoch FROM t.delivered_at - t.started_at) / 3600
         / ((a.distance_km - coalesce(a.pickup_km, 0)) / 60.0)   -- tətbiqin sürəti: routing.average-speed-kmh = 60
       )::numeric, 2) AS real_bolu_eta
FROM v_order_timeline t
JOIN assignment a ON a.id = (SELECT max(id) FROM assignment x WHERE x.order_id = t.id AND x.kind = 'INITIAL')
WHERE t.delivered_at IS NOT NULL AND NOT t.had_breakdown
  AND a.distance_km - coalesce(a.pickup_km, 0) > 100;
```

## Analitikə göndərmək

1. `scripts/analytics/analytics-views.sql` işlədin. `analytics` sxemi yaranır: həssas sahələr çıxarılıb, adlar gizlədilib.
2. `analytics` görünüşlərini CSV-yə ixrac edin.
3. Analitikə CSV-lərlə birlikdə [`analytics-brief.md`](analytics-brief.md) faylını göndərin: data lüğəti və suallar.
   **Bu faylı** (cavab açarını) göndərməyin.

## Real dataya keçəndə

- Demo datanı silin (`demo-data-cleanup.sql`). Sorğular və dashboard-lar dəyişmədən real dataya tətbiq olunur.
- Analitikə **yalnız oxuma** hüququ olan ayrıca istifadəçi verin. Telefon, e-poçt, FİN və IBAN gizlədilmiş view-larla işləsin.
