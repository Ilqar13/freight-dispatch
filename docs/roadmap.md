# Freight Dispatch — böyük modullar üçün plan

Kod yoxlamasında (2026-12) qeyd olunan böyük işlər. Hər biri ayrıca layihə həcmindədir; burada **nə üçün**, **necə** və **hansı ardıcıllıqla** yazılıb. Hazırkı vəziyyətdə edilmiş işlər sonda.

## Prioritet sırası

| # | Modul | Niyə indi | Təxmini həcm | Asılılıq |
|---|---|---|---|---|
| 1 | Parolun bərpası və e-poçt təsdiqi | Müştəri parolunu unudanda dispetçerə zəng edir; saxta e-poçtla qeydiyyat mümkündür | 3–4 gün | SMTP (artıq qoşulub) |
| 2 | Sənəd yükləmə və saxlama | Sığorta, texbaxış, vəsiqə yalnız tarix kimi saxlanır, faylın özü yoxdur | 1 həftə | S3/MinIO |
| 3 | GPS tarixçəsi və canlı izləmə | Maşının yalnız son mövqeyi var; marşrut, gecikmə, ETA analizi mümkün deyil | 2 həftə | Redis (istəyə görə), sürücü tətbiqində GPS |
| 4 | Maliyyə: tarif, hesab-faktura, ödəniş | `cost` hesablanır, amma müştəriyə hesab çıxmır, borc izlənmir | 2–3 həftə | 2 (PDF saxlama) |
| 5 | Arxivləşdirmə və silmə (DELETE) | Maşın/sürücü/müştəri silinmir, yalnız passiv olur; köhnə sifarişlər cədvəli böyüdür | 1 həftə | — |
| 6 | Geokodlama | Ünvan mətn kimi yazılır, koordinat xəritədən seçilir; ünvan → koordinat avtomatik deyil | 3–5 gün | Nominatim (öz serverimiz) |
| 7 | OSRM Table API | Hər namizəd üçün ayrıca marşrut sorğusu; 10 namizəd = 10 sorğu | 2–3 gün | OSRM serveri |
| 8 | Spring Security + JWT / Keycloak | Hazırkı token sistemi işləyir və rollar yoxlanır; amma SSO, 2FA, token yeniləmə yoxdur | 1–2 həftə | 1 |
| 9 | Strukturlu loglar və metriklər | Xətanın səbəbini tapmaq üçün serverə girmək lazımdır | 3–4 gün | Prometheus, Grafana, Loki |
| 10 | Redis: limitlər, bildiriş hub-ı, köməkçi limiti | İndi hamısı bir instansın yaddaşındadır; 2-ci instans qalxanda pozulur | 3–4 gün | Redis |

**Tövsiyə:** 1 → 9 → 2 → 3 → 4. Parol bərpası ən çox istifadəçi şikayətini bağlayır; loglar sonrakı hər işin xətasını tapmağı asanlaşdırır; sənəd və GPS maliyyədən əvvəl gəlir, çünki hesab-faktura reysin faktiki məsafəsinə və imzalı qaimələrə əsaslanır.

---

## 1. Parolun bərpası və e-poçt təsdiqi

- Cədvəl `auth_token(id, subject_type, subject_id, purpose RESET|VERIFY, token_hash, expires_at, used_at)`. Tokenin özü yox, SHA-256 hash-i saxlanır.
- `POST /api/{customer|staff}/password/forgot {email}` — həmişə 200 qaytarır (e-poçtun mövcudluğu bilinməsin), 30 dəqiqəlik link göndərir. IP rate limit (artıq var) bu endpoint-ə də qoşulur.
- `POST /api/.../password/reset {token, newPassword}` — token bir dəfəlikdir; uğurdan sonra həmin istifadəçinin bütün sessiyaları silinir.
- Qeydiyyatda `email_verified_at`; təsdiqlənməmiş müştəri sifariş verə bilməz (indiki PENDING statusu kimi).
- Sürücü PİN-i dispetçer sıfırlayır (indiki kimi) — sürücüyə e-poçt məcburi deyil.

## 2. Sənəd yükləmə və saxlama

- MinIO (S3 uyğun) — öz serverimizdə; faylın adı UUID, bazada yalnız metadata: `document(id, owner_type, owner_id, kind INSURANCE|TECH_INSPECTION|LICENSE|MEDICAL|ADR|CMR|INVOICE, file_key, mime, size, sha256, valid_until, uploaded_by, created_at)`.
- Yükləmə: `POST /api/.../documents` (multipart, 10 MB limit, yalnız PDF/JPG/PNG, MIME faylın içindən yoxlanır).
- Yükləmə: qısa müddətli imzalı URL (presigned, 5 dəq) — fayl backend-dən keçmir.
- `valid_until` maşın/sürücü cədvəlindəki tarixləri yeniləyir: təyinat filtrləri (`DocumentsValidFilter`, `DriverReadyFilter`) olduğu kimi işləyir.
- Gecəlik iş: 30/7/1 gün qalmış sənədlər üçün dispetçerə bildiriş (bildiriş sistemi artıq var).

## 3. GPS tarixçəsi və canlı izləmə

- Cədvəl `truck_position(truck_id, recorded_at, geom geography(Point), speed_kmh, heading)` — aylıq partisiyalar (`PARTITION BY RANGE (recorded_at)`), 90 gündən köhnəsi arxivə.
- Sürücü tətbiqi hər 30 s (hərəkətdə) / 5 dəq (dayananda) `POST /api/driver/position` göndərir; offline toplanmış nöqtələr paketlə.
- Canlı xəritə: dispetçer üçün SSE axını (bildirişlərdəki kimi) — "maşın X yeni mövqedə". Bir neçə instans olanda Redis Pub/Sub.
- Analitika: faktiki məsafə, gecikmə, dayanma nöqtələri, ETA-nın dəqiqliyi.
- Məxfilik: sürücü yalnız reysdə olanda izlənir; reysdən kənar nöqtələr saxlanmır.

## 4. Maliyyə

- `tariff(cargo_type, truck_type, per_km, per_ton, min_price, valid_from)`; sifarişdə qiymət yaradılanda sabitlənir (`quoted_price`).
- `invoice(id, no, customer_id, period, total, vat, status DRAFT|ISSUED|PAID|OVERDUE, due_date)` + `invoice_line(order_id, amount)`.
- Çatdırılan sifarişlər ay sonunda (və ya hər reysdən sonra) hesab-fakturaya düşür; PDF MinIO-da (modul 2).
- Müştərinin `creditLimit` və `paymentTermsDays` sahələri artıq var — limit aşılanda yeni sifariş "təsdiq gözləyir" olur.
- Ödəniş: bank çıxarışının (CSV/MT940) idxalı və IBAN üzrə uyğunlaşdırma; onlayn kart ödənişi sonra.
- Mühasibat üçün ixrac (Excel/1C formatı).

## 5. Arxivləşdirmə və silmə

- Maşın/sürücü/müştəri: "sil" = soft delete (`deleted_at`), sifariş tarixçəsi qalır; unikal indekslər `WHERE deleted_at IS NULL` ilə qismən olur ki, eyni nömrə/e-poçt yenidən istifadə oluna bilsin.
- Fiziki silmə yalnız heç bir sifarişə bağlı olmayan qeydlər üçün (səhv yaradılmış).
- Şəxsi məlumatın silinməsi tələbi: müştəri adını/telefonunu anonimləşdirmək, sifarişləri statistika üçün saxlamaq.
- 2 ildən köhnə bağlı sifarişlər `orders_archive`-ə köçürülür (gecəlik iş); analitika görünüşləri hər ikisini birləşdirir.

## 6. Geokodlama

- Öz Nominatim serverimiz (Azərbaycan OSM xəritəsi) — xarici API-yə ünvan göndərmirik.
- `GET /api/geo/search?q=` (dispetçer və müştəri formalarında avtomatik tamamlama), `GET /api/geo/reverse?lat=&lon=`.
- Nəticələr 30 gün keşlənir (`geocode_cache`), tez-tez istifadə olunan ünvanlar müştərinin "saxlanmış ünvanları"na düşür.

## 7. OSRM Table API

- `RouteClient`-ə `matrix(origins, destination)` metodu: bir sorğu ilə bütün namizədlərin məsafəsi/müddəti.
- Seçim (`DispatchService`) və əvəzedici axtarışı (`IncidentService`) bu metoda keçir; OSRM əlçatmazdırsa indiki haversine ehtiyatı qalır.
- Yük maşını profili (hündürlük, çəki məhdudiyyəti olan yollar) OSRM tərəfində.

## 8. Spring Security, JWT / Keycloak

- İndiki interceptor-lar Spring Security filter zəncirinə köçürülür; rol qaydaları `SecurityFilterChain`-də (`hasAnyRole`) — test olunmuş qaydalar eyni qalır (inteqrasiya testləri bunu yoxlayır).
- Variant A (sadə): qısa ömürlü JWT (15 dəq) + refresh token (bazada, ləğv edilə bilər).
- Variant B (şirkət SSO istəyirsə): Keycloak — işçilər üçün 2FA, şifrə siyasəti, AD/Google ilə giriş; müştəri və sürücü öz sadə girişində qalır.
- Keçid tədricən: əvvəl dispetçer tətbiqi, sonra portallar.

## 9. Strukturlu loglar və metriklər

- Logback JSON (logstash-encoder), hər sorğuya `requestId` (MDC) və cavab başlığında `X-Request-Id` — frontend xəta mesajında göstərir, dəstək onu axtarır.
- Micrometer + Prometheus (`/actuator/prometheus` yalnız daxili şəbəkədə), Grafana panelləri: sorğu müddəti, xətalar, təyinat uğuru, əvəzedici axtarış müddəti, açıq nasazlıqlar.
- Xəbərdarlıqlar: 5xx artımı, baza bağlantı hovuzu dolması, 30 dəqiqədən çox əvəzedici tapılmayan nasazlıq.

## 10. Redis

- Rate limit (`bucket4j-redis` və ya sadə `INCR` + `EXPIRE`), bildiriş hub-ı (Pub/Sub — hər instans öz SSE müştərilərinə ötürür), köməkçinin gündəlik limiti, sessiya keşi.
- ✅ Hazırdır (istəyə bağlı): `REDIS_ENABLED=true` + `docker compose --profile redis` — limitlər (`RedisHitCounter`),
  köməkçi layihələri (`RedisPendingActions`) və SSE (Pub/Sub, `RedisScaleConfig`) bütün instanslar üçün ortaqdır;
  planlı işlər ShedLock (DB) ilə. Redis yoxdursa indiki yaddaşdaxili rejim qalır (tək instans üçün kifayətdir).
- Yaddaşda saxlanan və 2-ci instansda pozulan hər şeyin tam siyahısı (köçürmə ardıcıllığı ilə):

  | Komponent | Nə saxlayır | 2 instansda nə olur | Redis ilə |
  |---|---|---|---|
  | `NotificationHub` | SSE bağlantıları | Bildiriş yalnız həmin instansa qoşulan brauzerə gedir | Pub/Sub: hər instans öz bağlantılarına ötürür |
  | `RateLimitInterceptor` | Giriş/qeydiyyat sayğacları | Limit instans sayı qədər artır | `INCR` + `EXPIRE` |
  | `assistant/ChatThrottle` | Köməkçi mesaj limiti | Eyni | `INCR` + `EXPIRE` |
  | `assistant/PendingActions` | Təsdiq gözləyən sifariş/ləğv layihələri | Layihə başqa instansda "yoxdur" (409) | Hash + TTL (30 dəq) və ya DB cədvəli |
  | `@Scheduled` işlər (avtopilot, nasazlıq təkrarı, sessiya təmizliyi) | — | İki instans eyni işi eyni anda görür | ShedLock (DB və ya Redis) |
  | `OsrmRouteClient` fasiləsi | OSRM xəta fasiləsi | Zərərsiz (hər instans özü qərar verir) | Lazım deyil |

---

## Bu dövrdə edilənlər (kod yoxlamasından sonra)

| Sahə | Edilən |
|---|---|
| Təhlükəsizlik | Giriş və qeydiyyata IP rate limit (429 + `Retry-After`); X-Forwarded-For-a yalnız etibarlı proksidən inanılır; Swagger və `/actuator/metrics` yalnız `dev`-də; `health` detalları gizli; `prod` profili (bütün sirlər mühit dəyişənindən, Flyway yalnız miqrasiyalar); demo data skripti prod bazasında işləməkdən imtina edir (`app_env`) |
| DevOps | Dockerfile: root olmayan istifadəçi, HEALTHCHECK, JVM yaddaş limiti; GitHub Actions CI (`mvn verify` + Docker image); `.env.example`, genişləndirilmiş `.gitignore` |
| Avtopilot | Söndürülüb / Təklif / Avtomatik rejimləri, sürücü təsdiqi və növbəti maşına keçid, qaydalar, qərarlar tarixçəsi və statistika (V108) |
| Push | Firebase Cloud Messaging (V107 `push_token`): tətbiq bağlı olanda telefona bildiriş; PWA manifestləri (iPhone-da ana ekrana əlavə) |
| Bildirişlər | `notification` cədvəli (V106), sifariş hadisələrinə görə dispetçer/müştəri/sürücüyə bildiriş, SSE ilə canlı axın, istəyə görə müştəriyə e-poçt; 3 tətbiqdə zəng ikonu, siyahı və küncdə qısa xəbər |
| Testlər | Testcontainers (PostGIS) ilə inteqrasiya testləri: rollar, müştəri izolyasiyası, sifarişin tam həyat dövrü, avtomatik təyinat, nasazlıq və əvəzedici, rate limit, bildirişlər |
