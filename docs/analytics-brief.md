# Freight Dispatch — data analitik üçün tapşırıq və data lüğəti

## Kontekst

Freight Dispatch Azərbaycan daxilində yük daşıyan şirkətin dispetçer sistemidir:
- Müştəri sifariş verir: yük növü, ton, yükləmə və çatdırılma ünvanı, vaxt pəncərəsi.
- Sistem yükə uyğun maşını avtomatik seçir (bal düsturu aşağıda). Dispetçer bunu əl ilə dəyişə, sürücü də boş yükü özü götürə bilər.
- Sürücü yola çıxır və çatdırır. Yolda maşın xarab olsa, sistem ən yaxın boş maşını "əvəzedici" kimi çağırır.

> Bu dəst **sintetik datadır**: real biznes nəticəsi çıxarmaq üçün deyil, analiz metodlarını, SQL-i və dashboard-ları
> hazırlamaq üçündür. Real data gələndə eyni struktur olacaq.

Dövr: son 12 ay. Həcm: ~12 000 sifariş, 40+ maşın, 45 sürücü, ~150 müştəri.

## Fayllar (CSV, UTF-8, vergüllə ayrılmış, başlıqlı)

Bütün vaxtlar **Bakı vaxtındadır** (UTC+4), format `YYYY-MM-DD HH:MM:SS`.
Excel-də açmaq: **Data → From Text/CSV → File origin: 65001 Unicode (UTF-8) → Load**. İkiqat klik edib açsanız Azərbaycan hərfləri pozulur.
Python: `pd.read_csv(..., parse_dates=[...])`. Power BI: kodlaşmanı avtomatik tanıyır.

### `order_timeline.csv` — buradan başlayın (hər sifariş bir sətir)

| Sütun | İzah |
|---|---|
| `order_id`, `customer_id`, `truck_id`, `driver_id` | identifikatorlar (`truck_id`: yükü daşıyan əsas maşın) |
| `status` | `CREATED` gözləyir · `TRUCK_ASSIGNED` maşın təyin olunub · `IN_TRANSIT` yolda · `BREAKDOWN` yolda xarab olub · `DELIVERED` çatdırılıb · `CANCELLED` ləğv edilib |
| `cargo_type` | `DRY_GOODS` quru yük · `FROZEN_FOOD` dondurulmuş · `LIQUID` maye · `CONTAINER` konteyner · `HEAVY_MACHINERY` ağır texnika · `BULK_MATERIAL` səpələnən material |
| `tons`, `urgent`, `price` (AZN) | yük çəkisi, təcili sifariş, qiymət |
| `pickup_city`, `dest_city` | yükləmə və çatdırılma şəhəri. **Diqqət:** `dest_city` sərbəst mətndən götürülüb, yazılışı fərqli ola bilər |
| `created_at` → `assigned_at` → `started_at` → `delivered_at` | sifariş yarandı → maşın təyin olundu → yola çıxdı → çatdırıldı |
| `cancelled_at`, `cancel_message` | ləğv vaxtı və səbəbi |
| `pickup_from` | müştərinin istədiyi ən tez yükləmə vaxtı |
| `delivery_to` | müştəriyə söz verilmiş son çatdırılma vaxtı |
| `on_time` | `delivered_at <= delivery_to` |
| `releases` | sürücü yükdən neçə dəfə imtina edib |
| `had_breakdown` | yolda nasazlıq olubmu |
| `assigned_by_role` | `AUTO` sistem · `DISPATCHER` dispetçer əl ilə · `DRIVER` sürücü özü götürüb |
| `trip_km`, `pickup_km` | yükləmədən çatdırılmaya məsafə; maşının yükləmə nöqtəsinə qədər boş gedişi |
| `planned_cost` | sistemin hesabladığı xərc: (boş gediş + reys) × maşının km xərci |
| `minutes_to_assign`, `hours_on_road` | yaranmadan təyinata dəqiqə; yolda saat |

### Digər fayllar

| Fayl | Nə var |
|---|---|
| `orders.csv` | sifarişin bütün sahələri: həcm, qablaşdırma, temperatur, ödəniş üsulu, xidmətlər, koordinatlar |
| `order_events.csv` | hər sifarişin bütün hadisələri: `CREATED`, `ASSIGNED`/`ACCEPTED`, `RELEASED`, `STARTED`, `BREAKDOWN`, `REPLACEMENT_SEARCH`, `REPLACEMENT_ASSIGNED`, `CARGO_PICKED_UP`, `DELIVERED`, `CANCELLED` |
| `assignments.csv` | hər təyinat: `kind` (`INITIAL` / `REPLACEMENT`), məsafə, ETA, xərc, bal (`score`, kiçik = yaxşı), kim seçib |
| `incidents.csv` | nasazlıqlar: növ, yer, əvəzedici maşının neçə cəhddə və neçə dəqiqəyə tapıldığı |
| `trucks.csv` | maşınlar: növ, tutum, km xərci, marka, buraxılış ili, yaş, yürüş, sənədlərin bitmə tarixləri |
| `drivers.csv` | sürücülər: təcrübə, yaş, kateqoriya, ADR, sənədlər (adlar gizlədilib) |
| `customers.csv` | müştərilər: növ, status, ödəniş müddəti, kredit limiti, şəhər |

Əlaqələr: `orders.customer_id → customers`, `assignments.truck_id → trucks`, `drivers.truck_id → trucks`,
`*.order_id → orders`, `incidents.replacement_truck_id → trucks`.

### Sistemin qaydaları (analizdə lazım olacaq)

- **Maşın seçimi**, adi sifariş: `bal = (boş gediş + reys km) × km xərci + boş qalan tutum (ton) × 8`.
  Təcili sifarişdə: `bal = saat × 60 + boş tutum × 2`. Ən kiçik bal qalib gəlir.
- **ETA** `km / 60 km/s` ilə hesablanır.
- **Yük növü və maşın növü uyğunluğu:**

  | Yük | Maşın |
  |---|---|
  | quru yük | tentli, konteyner, furqon |
  | dondurulmuş | soyuducu |
  | maye | sistern |
  | konteyner | konteyner, platforma |
  | ağır texnika | platforma |
  | səpələnən | özüboşaldan |

## Suallar

Hər biri üçün qısa nəticə, qrafik və rəhbərliyə **bir konkret tövsiyə** gözlənilir.

1. **Əməliyyat KPI-ları:** təyinat müddəti (median, p90), vaxtında çatdırma faizi, ləğv faizi. Ay, həftə günü, saat və yük növünə görə. Harada pisləşir?
2. **Tələb:** mövsüm, həftə günü, trend. Növbəti 3 ay üçün sadə proqnoz.
3. **Park:** hansı maşın növü çatışmır, hansı boş dayanır? Ləğvlərin səbəbləri nədir? Neçə və hansı maşın almaq məntiqlidir?
4. **ETA:** sistemin ETA-sı real yol vaxtı ilə nə qədər üst-üstə düşür? Konfiqurasiyada hansı sürəti yazmaq lazımdır?
5. **Nasazlıqlar:** nəyə bağlıdır (yaş, yürüş, növ, mövsüm)? Hansı maşınlar profilaktik təmirə getməlidir? Əvəzedici nə qədər tez tapılır?
6. **Dispetçer və alqoritm:** dispetçer avtomatik seçimi dəyişəndə nəticə yaxşılaşırmı (xərc, vaxt)?
7. **Sürücülər:** vaxtında çatdırma və imtina üzrə fərq varmı? Statistik olaraq etibarlıdırmı?
8. **Müştərilər:** gəlirin neçə faizi ən böyük müştərilərdən gəlir? Kim itmək üzrədir? Seqmentlər.
9. **Qiymət:** 1 ton-km qiyməti yük növü və marşruta görə. Hansı marşrut zərərli ola bilər (`price` ilə `planned_cost` müqayisəsi)?
10. **Data keyfiyyəti:** hansı problemləri gördün (boş sahələr, fərqli yazılış və s.)? Backend-dən nə tələb edərdin ki, real datada analiz daha dəqiq olsun?
