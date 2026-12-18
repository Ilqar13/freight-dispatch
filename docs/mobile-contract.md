# Freight Dispatch — Mobil API kontraktı (müştəri və sürücü tətbiqləri)

Versiya: 2026-12-17 · Backend: Spring Boot 3, `main` branch (serverdəki versiya: V117 miqrasiyası)

**Son dəyişikliklər:**
- 2026-12-17 (axşam) — §1.4: köməkçiyə şəkil göndərmək olar (`image` sahəsi). Yükdaşımadan kənar suallara server özü imtina cavabı qaytarır.
- 2026-12-17 — serverə çıxan yeni funksiyalar əlavə olundu:
  - parol bərpası (§1.2);
  - sifarişi xəritədə izləmə, təhvil sübutu, rəy (§1.3);
  - köməkçinin təsdiq kartı və canlı dəstək təklifi (§1.4);
  - ünvan axtarışı (§1.5);
  - ödəniş və hesablar (§1.6);
  - operatorla canlı dəstək (§1.7);
  - sürücünün təhvil sübutu (§2.5).

  Bildiriş növləri (§3, §4.4), modellər (§5) və enum-lar (§6) da yeniləndi. §1.4-dəki təkrarlanan səs cədvəli silindi.
- 2026-12-11 — §1.4 səs bölməsi genişləndirildi: başlıq, cavab formatı, ekran məntiqi (`enabled`/`tts`), timeout, səhvlər. API dəyişməyib.
- 2026-12-10 13:00 — saat deyilməyən sifariş "gün ərzində" (§0.5); SSE 401/403 gövdəsiz (§3).

Bu sənəd Flutter (və ya istənilən mobil) tərtibatçı üçündür. Burada yalnız **müştəri** və **sürücü** tətbiqlərinin istifadə etdiyi API var. Dispetçer (staff) API-si veb üçündür və `frontend-contract.md`-dədir. Push bildirişlərinin Dart kodu `mobile-push.md`-dədir.

---

## 0. Ümumi qaydalar

### 0.1 Ünvan

| Mühit | Base URL |
|---|---|
| Server (AWS) | `https://app.51-20-59-167.sslip.io/api` (eyni API: `https://driver.51-20-59-167.sslip.io/api`) |
| Lokal (emulator → kompüter) | `http://10.0.2.2:8080/api` (Android emulator), `http://<kompüterin LAN IP-si>:8080/api` (real telefon) |

Base URL tətbiqdə **bir yerdə** (konfiqurasiya) saxlanılsın: domen alınanda yalnız o dəyişəcək.
Android-də `http://` (lokal) üçün `android:usesCleartextTraffic="true"` yalnız debug build-də.

### 0.2 Cavab zərfi (hər JSON cavab)

```json
{ "success": true, "message": "OK", "data": { ... }, "page": null, "size": null, "total": null }
```

- Uğur: HTTP 2xx, `success: true`, nəticə `data`-dadır.
- Səhv: HTTP 4xx/5xx, `success: false`, istifadəçiyə göstəriləcək mətn `message`-dadır (Azərbaycan dilində), `data: null`.
- Siyahı + səhifələmə: `page`, `size`, `total` doldurulur.
- İstisna: `POST /customer/assistant/speak` JSON yox, **`audio/mpeg`** (mp3) qaytarır.

### 0.3 HTTP status kodları

| Kod | Mənası | Tətbiq nə etsin |
|---|---|---|
| 400 | Səhv məlumat (validasiya). `message`: `"tons: must be greater than 0, email: E-poçt formatı yanlışdır"` | Mesajı göstər |
| 401 | Token yoxdur / vaxtı bitib / ləğv olunub | Tokeni sil → giriş ekranı |
| 403 | İcazə yoxdur (məs. müştəri hələ təsdiqlənməyib, reys sizin deyil) | Mesajı göstər |
| 404 | Tapılmadı | Mesajı göstər, siyahını yenilə |
| 409 | Vəziyyət uyğun deyil (məs. maşın artıq təyin olunub, qəbul müddəti bitib, eyni anda başqası dəyişib) | Mesajı göstər **və** obyekti serverdən yenidən yüklə |
| 413 | Fayl çox böyükdür (səs) | Mesaj |
| 422 | Səs tanınmadı | Mesaj |
| 429 | Çox tez-tez sorğu | Mesaj, bir az gözlə |
| 503 | Xidmət (köməkçi, səs) hazırda işləmir | Mesaj; əsas funksiyalar işləyir |

### 0.4 Giriş (autentifikasiya)

Spring Security / JWT **yoxdur**. Girişdə server təsadüfi token qaytarır; hər sorğuda başlıqla göndərilir:

| Tətbiq | Başlıq | Token ömrü |
|---|---|---|
| Müştəri | `X-Customer-Token: <token>` | 24 saat |
| Sürücü | `X-Driver-Token: <token>` | 12 saat |

- Token **gizli** saxlanılsın: `flutter_secure_storage` (SharedPreferences yox).
- Login cavabında `expiresAt` var; vaxt bitəndə və ya istənilən **401**-də → token silinir, giriş ekranı.
- Logout: `POST .../logout` + push tokenini sil (bax §4.3).
- Login limiti: bir IP-dən **dəqiqədə 10** cəhd; müştəri qeydiyyatı: bir IP-dən **saatda 5**.

### 0.5 Tarix və vaxt

- Bütün vaxtlar **ISO-8601 UTC** (`Instant`): `"2026-12-10T05:00:00Z"`.
- Göndərəndə də UTC (`DateTime.toUtc().toIso8601String()`).
- Göstərəndə **Asia/Baku** (UTC+4) vaxtına çevir.
- Doğum tarixi, vəsiqə müddəti kimi sahələr `LocalDate`: `"2029-12-31"`.
- **Saat deyilməyən sifariş:** `pickupFrom` = həmin gün 00:00 (Bakı), `pickupTo` = 23:59. Bunu "gecə 00:00" kimi yox,
  **"12 dekabr, gün ərzində"** kimi göstərin. Qayda: Bakı vaxtı ilə `pickupFrom` 00:00 və `pickupTo` eyni günün 23:59-udursa → saat yoxdur.

### 0.6 Rəqəmlər, koordinatlar

- Çəki **ton** (`tons`, `double`), həcm **m³**, məsafə **km**, pul **AZN**.
- Koordinatlar WGS-84: `lat` −90…90, `lon` −180…180.

---

## 1. Müştəri tətbiqi (`/api/customer`)

### 1.1 Qeydiyyat

`POST /customer/register` (token lazım deyil)

```json
{
  "customerType": "COMPANY",
  "name": "Xəzər Logistika MMC",
  "taxId": "1234567890",
  "legalAddress": "Bakı, Nərimanov r., Təbriz küç. 12",
  "contactName": "Rəşad Məmmədov",
  "email": "musteri1@test.az",
  "phone": "+994501112233",
  "bankName": "Kapital Bank",
  "bankAccount": "",
  "password": "Musteri2026"
}
```

| Sahə | Qayda |
|---|---|
| `customerType` | **məcburi**: `COMPANY` \| `INDIVIDUAL` |
| `name` | **məcburi**, ≤ 200 (şirkət və ya şəxsin adı) |
| `contactName` | **məcburi**, ≤ 200 |
| `email` | **məcburi**, e-poçt formatı — **giriş adıdır** |
| `phone` | **məcburi**, ≤ 30 |
| `password` | **məcburi**, 8–64 simvol, ən azı 1 hərf və 1 rəqəm |
| `taxId` (VÖEN) | boş və ya 10 rəqəm |
| `bankAccount` (IBAN) | boş və ya `AZ` + 2 rəqəm + 4 hərf + 20 simvol |

Cavab: `data` = `CustomerDto` (§5.3), **`status: "PENDING"`**.

> ⚠️ PENDING müştəri **daxil ola bilər, amma sifariş verə bilməz** (403: "Hesabınız hələ təsdiqlənməyib"). Dispetçer təsdiqləyəndə status `ACTIVE` olur. Tətbiq PENDING-də "Hesabınız yoxlanılır" ekranı göstərsin və `GET /customer/me` ilə yoxlasın (və ya §3 SSE `CUSTOMER` dəyişikliyi gələndə).

### 1.2 Giriş / çıxış / profil

| Metod | Yol | Gövdə | Cavab `data` |
|---|---|---|---|
| POST | `/customer/login` | `{ "email", "password" }` | `{ token, expiresAt, customer: CustomerDto }` |
| POST | `/customer/logout` | — (başlıqda token) | `null` |
| GET | `/customer/me` | — | `CustomerDto` |
| PUT | `/customer/me` | qeydiyyat sahələri, **`password` və `phone` yox** (§1.1 cədvəli) | `CustomerDto` |
| POST | `/customer/password/forgot` | `{ "email" }` (token lazım deyil) | `null`. E-poçt bazada olmasa da eyni cavab gəlir (kimin qeydiyyatda olduğu bilinməsin) |
| POST | `/customer/password/reset` | `{ "token", "password" }` (token lazım deyil) | `null`. Bütün sessiyalar bağlanır, yenidən daxil olmaq lazımdır |

Parol bərpası: e-poçtdakı link `https://app.<domen>/portal?reset=<token>` formasındadır və 30 dəqiqə etibarlıdır.
Tətbiq bu linki deep link kimi tutursa, `token`-i götürüb yeni parol ekranını açsın. Tutmursa, link brauzerdə açılır və orada işləyir.

### 1.3 Sifarişlər

| Metod | Yol | Qeyd |
|---|---|---|
| GET | `/customer/orders?page=0&size=50` | Yalnız öz sifarişləri, yenidən köhnəyə. `total` cəmi göstərir |
| GET | `/customer/orders/{id}` | `OrderDto` |
| GET | `/customer/orders/{id}/events?page=0&size=30` | Tarixçə: `OrderEventDto[]` (§5.6), ən yenisi əvvəldə, səhifələnmiş. `size` ən çoxu 100 (verilməsə 50). "Daha köhnələri" üçün `page`-i artır, `data.length` + əvvəlkilər `< total` olduqca. Yeni qeyd gələndə `page=0`-ı yenidən al və `id` ilə birləşdir (təkrarları at) |
| POST | `/customer/orders` | Yeni sifariş (aşağıda) |
| POST | `/customer/orders/{id}/cancel` | Gövdə (istəyə bağlı): `{ "reason": "..." }`. **Yalnız `status = CREATED`** olanda; maşın təyin olunubsa 409 |

**Yeni sifariş — minimum gövdə:**

```json
{
  "customerName": "Xəzər Logistika MMC",
  "pickupAddress": "Bakı, Binəqədi bazarı",
  "pickupLat": 40.4093, "pickupLon": 49.8671,
  "pickupFrom": "2026-12-11T05:00:00Z",
  "destAddress": "Gəncə, sənaye zonası, anbar 3",
  "lat": 40.6828, "lon": 46.3606,
  "cargoType": "DRY_GOODS",
  "tons": 12
}
```

| Sahə | Qayda |
|---|---|
| `customerName` | **məcburi, boş olmasın** — server onsuz da müştərinin adı ilə əvəz edir; `me.name` göndərin |
| `lat`, `lon` | **məcburi** — çatdırılma nöqtəsi (adları belədir, `destLat` deyil) |
| `cargoType` | **məcburi** (§6) |
| `tons` | **məcburi**, > 0 |
| `pickupLat`, `pickupLon` | Tövsiyə olunur. Yoxdursa yükləmə nöqtəsi çatdırılma nöqtəsi sayılır (sürücüyə məsafə səhv görünər) |
| `pickupFrom` / `pickupTo`, `deliveryFrom` / `deliveryTo` | UTC vaxt pəncərələri |
| `hazardous` + `unNumber` | Təhlükəli yükdə UN nömrəsi (məs. `UN1203`) mütləqdir |
| `tempMin`, `tempMax` | `FROZEN_FOOD` üçün tələb olunur (°C) |

Bütün sahələr: §5.1 `OrderDto`. Cavab: yaradılan `OrderDto` (`status: "CREATED"`, `orderNo`: `"166-2026-00042"`).

**Sifarişin həyat dövrü (`status`):**

```
CREATED ──(maşın təyin olundu)──▶ TRUCK_ASSIGNED ──(sürücü yola çıxdı)──▶ IN_TRANSIT ──▶ DELIVERED
   │                                   │  ▲                                     │
   │                                   │  └──(əvəzedici maşın)── BREAKDOWN ◀────┘ (nasazlıq)
   └──(müştəri/dispetçer)──▶ CANCELLED  └──(sürücü imtina etdi)──▶ CREATED
```

Müştəri ekranında maşın və sürücü məlumatı göstərilmir (məxfilik) — yalnız status və tarixçə.

**İzləmə, təhvil sübutu, rəy:**

| Metod | Yol | Qeyd |
|---|---|---|
| GET | `/customer/orders/{id}/tracking` | `TrackingDto` (§5.7). Yalnız `TRUCK_ASSIGNED`, `IN_TRANSIT`, `BREAKDOWN` statuslarında `visible: true` olur |
| GET | `/customer/orders/{id}/proof` | `ProofDto` (§5.8): yükləmə və boşaltma şəkilləri, alıcının imzası |
| GET | `/customer/orders/{id}/proof/photos/{pid}` | **Şəkil faylı** (JSON yox, `image/*`). Başlıqda token lazımdır |
| GET | `/customer/orders/{id}/proof/signature` | **İmza faylı** (PNG/JPEG) |
| GET | `/customer/orders/{id}/rating` | `RatingDto` və ya `null` (hələ qiymətləndirilməyib) |
| PUT | `/customer/orders/{id}/rating` | `{ "stars": 1-5, "comment": "..." }` (şərh ≤ 1000, istəyə bağlı). Yalnız `DELIVERED` olan öz sifarişinə, əks halda 409. Sonra dəyişmək olar |

İzləmə ekranı:
- Ekran açıq olanda hər **30 saniyədə** `tracking` sorğusu göndərin. Tətbiq fonda olanda göndərməyin.
- `target: "PICKUP"` → "Maşın yükə gəlir", `"DEST"` → "Yükünüz yoldadır". `null` olanda maşın dayanıb (`BREAKDOWN`).
- `etaAt` → "təxminən 14:20" (Bakı vaxtı), `km` → qalan məsafə.
- `stale: true` → GPS 15 dəqiqədən köhnədir. Çatma vaxtı gəlmir, "Maşının yeri N dəqiqə əvvəl yenilənib" yazın.
- Xəritədə yalnız `lat`/`lon` nöqtəsi göstərilir. Maşının nömrəsi və sürücü verilmir.

Şəkil və imza faylları `Image.network(url, headers: {'X-Customer-Token': token})` ilə yüklənir (adi `<img>` linki işləmir).

Rəy: `DELIVERED` push-u gələndə və ya sifariş kartında ⭐ göstərin.
Bildirişlər siyahısında `DELIVERED` bildirişinin `rating` sahəsi doludursa, müştərinin verdiyi ulduzları göstərin.

### 1.4 AI köməkçi (çat)

`POST /customer/assistant` — söhbət **tətbiqdə** saxlanılır, hər dəfə son mesajlar göndərilir (server yadda saxlamır).

```json
{ "messages": [
  { "role": "user", "content": "Sabah Bakıdan Gəncəyə 12 ton un lazımdır" },
  { "role": "assistant", "content": "Yükləmə ünvanı dəqiq haradır?" },
  { "role": "user", "content": "Binəqədi bazarı" }
] }
```

- `image` (istəyə bağlı): **son** müştəri mesajına əlavə olunan şəkil, data URL kimi: `"data:image/jpeg;base64,..."`.
  - Formatlar: JPEG, PNG, WebP. Ən çox 2 MB (base64-dən əvvəl).
  - Göndərməzdən əvvəl 1600 px-ə kiçildin və JPEG 0.85 keyfiyyətində saxlayın: adətən 200–400 KB alınır.
  - Səhvlər: böyük fayl → 413, uyğunsuz format → 415. Server faylın tipini baytlarına görə yoxlayır.
  - Şəkil serverdə saxlanılmır və yalnız həmin mesajda modelə göndərilir. Sonrakı sorğularda onu təkrar göndərməyin.
  - Mətnsiz şəkil göndəriləndə `content` boş ola bilməz. Məsələn `"Şəkil göndərdim"` yazın, ekranda isə göstərməyə bilərsiniz.
  - Köməkçi nə edə bilir:
    - yükün şəkli: növünü, ölçüsünü və təxmini çəkisini qiymətləndirir;
    - qaimə: ünvanları və çəkini oxuyur;
    - zərər şəkli: operatora yönləndirir (`support`).
- Yükdaşımadan kənar suallar (riyaziyyat, kod, uzun ümumi mətn) modelə getmir. Server dərhal imtina cavabı qaytarır, cavabın forması adidir (`reply`).
- `role`: `user` \| `assistant`; ən çox **30 mesaj**, hər biri ≤ **4000** simvol. Söhbət uzananda **son 30**-u göndərin; server əvvəldəki `assistant` mesajlarını özü atır.
- Cavab `data`: `{ "reply": "...", "order": OrderDto|null, "ordersChanged": true|false }`.
  `ordersChanged: true` → sifariş siyahısını yenilə. `reply` markdown ola bilər (`**qalın**`, `- siyahı`).
- Köməkçi sifarişi **müştəri təsdiq etdikdən sonra** yaradır; ləğvi də yalnız müştəri "bəli" deyəndən sonra edir (serverdə yoxlanılır); böyük yükü bir neçə sifarişə bölə bilər (`referenceNo`: `"Hissə 1/3 · Q-3F9A21"`).
- Limitlər: 429 (çox tez), 503 (köməkçi qoşulmayıb).

**Səs** (hamısında `X-Customer-Token` başlığı lazımdır):

| Metod | Yol | Qeyd |
|---|---|---|
| GET | `/customer/assistant/speech` | `data`: `{ "enabled": bool, "tts": bool, "voice": "az-AZ-BabekNeural" }`. `enabled` = serverdə Whisper var (səs → mətn); `tts` = cavabı səsləndirmək olar (mətn → səs); `voice` yalnız məlumat üçündür |
| POST | `/customer/assistant/transcribe` | `multipart/form-data`, sahə adı **`audio`** (m4a/aac, webm/opus, ogg, wav; ≤ 5 MB, ≤ 120 san). Cavab adi zərfdə: `data: { "text": "Sabah Bakıdan Gəncəyə 10 ton un" }`. Dəqiqədə 10. Yalnız Azərbaycan dili |
| POST | `/customer/assistant/speak` | Gövdə `{ "text": "..." }` → cavab **JSON deyil**, birbaşa **mp3 baytları** (`Content-Type: audio/mpeg`). ≤ 1500 simvol oxunur (markdown/emoji server təmizləyir). Dəqiqədə 20. Səhvdə adi JSON zərf gəlir |

Ekran məntiqi:
- Tətbiq (və ya çat ekranı) açılanda `GET /speech` çağırın və nəticəni yadda saxlayın.
- `enabled: true` → 🎤 düyməsi: səs yaz → `transcribe` → mətni çat sahəsinə qoy (istifadəçi düzəldə bilsin) → `POST /customer/assistant`.
- `enabled: false` → ya 🎤-ni gizlədin, ya da telefonun öz tanımasını işlədin (`speech_to_text`, `localeId: "az_AZ"`; keyfiyyəti Whisper-dən zəifdir).
- `tts: true` → hər köməkçi cavabının yanında 🔊; basanda `speak` → mp3-ü çalın (`just_audio` / `audioplayers`). İstəyə görə "cavabları avtomatik oxu" seçimi.
- `tts: false` → 🔊 gizlənir.
- Səs yazısı: Flutter `record` paketi, AAC/m4a, mono, 16–44.1 kHz; 1 saniyədən qısa yazını göndərməyin.
- Timeout: `transcribe` üçün ≥ 60 san (ilk sorğuda model yaddaşa yüklənir), `speak` üçün ≥ 30 san.
- Səhvlər: 413 (fayl böyükdür), 422 (səs tanınmadı → "Yenidən danışın"), 429 (çox tez), 503 (səs xidməti işləmir → mətnlə davam).
- `GET /speech` cavabında `live: bool` da var: serverdə Gemini Live canlı danışıq rejimi açıqdır. Mobil tətbiq üçün məcburi deyil, `false` kimi qəbul edin.

**Cavabın tam forması:**

```json
{ "reply": "...", "order": null, "ordersChanged": false,
  "pending": { "id": "a1b2c3", "kind": "CREATE_ORDER", "summary": "Bakı → Gəncə, 12 t un, sabah, ~420 AZN", "expiresAt": "2026-12-17T10:30:00Z" },
  "support": null }
```

| Sahə | Nə etməli |
|---|---|
| `pending` | Köməkçi sifariş və ya ləğv **layihəsi** hazırlayıb. `summary` ilə kart göstərin, iki düymə olsun: **Təsdiq et** və **İmtina**. `kind`: `CREATE_ORDER` \| `CANCEL_ORDER`. `expiresAt` keçəndə kartı gizlədin |
| `support` | Köməkçi operatora qoşulmağı təklif edir (§1.7). "Canlı dəstəyə qoşul" düyməsini göstərin |

| Metod | Yol | Qeyd |
|---|---|---|
| POST | `/customer/assistant/actions/{id}/confirm` | "Təsdiq et". Cavab: `AssistantResponse` (`order` dolu, `ordersChanged: true`). Müddət bitibsə 409 |
| DELETE | `/customer/assistant/actions/{id}` | "İmtina". Cavab: `AssistantResponse` |
| GET | `/customer/assistant/pending` | Açıq layihə və ya `null`. Çat ekranı açılanda çağırın: tətbiq bağlanıb-açılsa da kart itməsin |

Müştəri çatda "bəli" yazsa da olar: köməkçi özü təsdiq edir. Kart isə bunu bir toxunuşla etmək üçündür.

`support` təklifi: `{ topic, stage, orderId, orderNo, summary, ask }`.
- `topic`: `PRICE` \| `DELIVERY` \| `DAMAGE` və ya `null`. `null` gəlsə müştəri üç düymədən birini seçsin: Qiymət / Çatdırılma / Zərər.
- `ask: true` → əvvəlcə "Kömək edə bildim?" soruşun. Müştəri "Yox" desə, qoşulma düyməsini göstərin.

---

### 1.5 Ünvan axtarışı (sifariş forması üçün)

| Metod | Yol | Qeyd |
|---|---|---|
| GET | `/customer/geo/search?q=Binəqədi bazarı&city=Bakı&limit=8` | `GeoPlace[]`. Yazdıqca çağırın, 300–400 ms gecikmə ilə (debounce) |
| GET | `/customer/geo/reverse?lat=40.40&lon=49.86` | `GeoPlace`. Xəritədə nöqtə seçiləndə və ya "Mənim yerim" basılanda ünvan |
| GET | `/customer/geo/areas?city=Bakı` | Şəhərin rayon və qəsəbələri: `[{ city, name, kind, lat, lon, aliases, approx }]` |

`GeoPlace`: `{ label, address, lat, lon, city, area, precision: ADDRESS|AREA|CITY, source }`.
`precision: CITY` və ya `AREA` olanda müştəriyə yazın ki, dəqiq nöqtəni xəritədə seçsin.

### 1.6 Ödəniş və hesablar

| Metod | Yol | Qeyd |
|---|---|---|
| GET | `/customer/payments/summary` | `{ total, overdue, termsDays, currency, cardEnabled, orders: [{ orderId, orderNo, status, amount, paymentMethod, deliveredAt, due }] }` — ödənilməmiş borc |
| POST | `/customer/orders/{id}/pay` | Kartla ödəniş linki: `{ url, amount, currency, orderNo }` |
| GET | `/customer/invoices?page=0&size=20` | `InvoiceRow[]` (§5.9), səhifələnmiş |
| GET | `/customer/invoices/summary` | `{ debts: [{ currency, debt, overdue, invoices }], noPrice }` |
| GET | `/customer/invoices/{orderId}` | `{ invoice: InvoiceRow, seller, buyer, service, payments[] }` — hesab-fakturanın tam məlumatı (PDF tətbiqdə yaradılır) |

- **"Kartla ödə" düyməsi** yalnız bu şərtlərin hamısı ödənəndə görünsün: `cardEnabled: true`, sifariş ödənilməyib, `price` var, sifariş ləğv olunmayıb.
- **Ödəniş səhifəsi** `url` ilə xarici brauzerdə və ya `WebView`-də açılır. Ödənişdən sonra provayder `https://app.<domen>/?payment=success|failed` ünvanına qaytarır.
- **Nəticəni** həmin ünvana görə yox, serverdən götürün: `GET /customer/orders/{id}`, `paymentStatus: "PAID"`. Bundan əlavə `PAYMENT` dəyişikliyi gəlir (§3).
- **Sifarişin ödəniş sahələri:**
  - `paymentStatus`: `UNPAID` | `PARTIAL` | `PAID`;
  - `paidAt`;
  - `discountPercent` və `discountReason`: köməkçinin verdiyi endirim.
- **Borc** çatdırılmadan sonra `termsDays` gün ərzində ödənilməlidir. Bu müddət keçəndə borc `overdue` olur.

### 1.7 Canlı dəstək (operatorla yazışma)

Müraciət köməkçinin `support` təklifindən (§1.4) açılır. Müştərinin eyni anda yalnız **bir** açıq müraciəti ola bilər.

| Metod | Yol | Gövdə / qeyd |
|---|---|---|
| POST | `/customer/support` | `{ "topic": "PRICE", "stage": null, "orderId": 42, "summary": "..." }` — təklifdəki sahələr olduğu kimi. Açıq müraciət varsa onu qaytarır |
| GET | `/customer/support/current` | Açıq müraciət və ya `null`. Çat ekranı açılanda: açıq müraciət varsa köməkçi yox, operator söhbəti göstərilir |
| GET | `/customer/support/{id}` | `CustomerTicket` (§5.10) |
| POST | `/customer/support/{id}/messages` | `{ "text": "..." }` (≤ 2000) |
| POST | `/customer/support/{id}/images` | multipart: `image` (+ istəyə bağlı `text`). JPEG/PNG/WebP, ≤ 8 MB. Göndərməzdən əvvəl 1600 px-ə kiçildin |
| POST | `/customer/support/{id}/videos` | multipart: `video` (+ `text`). MP4/MOV/WebM/3GP, ≤ 50 MB |
| POST | `/customer/support/{id}/voices` | multipart: `audio`. WAV (16-bit PCM), WebM, Ogg, M4A, ≤ 6 MB |
| POST | `/customer/support/{id}/seen` | `{ "lastId": 125, "active": true }` |
| POST | `/customer/support/{id}/close` | Müştəri söhbəti bitirir |
| GET | `/customer/support/{id}/images|videos|voices/{mediaId}` | Fayl (JSON yox). Başlıqda token lazımdır |

Bütün yazma sorğuları yenilənmiş `CustomerTicket` qaytarır. Müraciət bağlanıbsa 409 gəlir.

Ekran məntiqi:

| `status` | Göstər |
|---|---|
| `WAITING` | "Operator gözlənilir". `queuePosition` (növbədə neçəncidir) və `operatorsOnline`. `false` → "Hazırda onlayn operator yoxdur, ilk boşalan cavab verəcək" |
| `ACTIVE` | "Operator: `operatorName`" və yazışma |
| `CLOSED` | `resolution` (nəticə) və "Köməkçiyə qayıt" düyməsi |

Yeni mesajları necə almaq olar:
- **SSE ilə:** `change` hadisəsində `entity: "SUPPORT"` gələndə `GET /support/{id}` çağırın (§3).
- **SSE olmadan:** söhbət ekranı açıq olanda hər 3–5 saniyədə `GET /support/{id}` çağırın.

`seen` sorğusu:
- Söhbət ekranı açıq olanda hər **20 saniyədə** göndərin: `active: true` və son mesajın `id`-si.
- Müştəri son 30 saniyədə aktiv deyilsə, operatorun cavabı `SUPPORT` bildirişi və push kimi gəlir.
- Ekran açıqdırsa push gəlmir.

Mesajlarda `sender`:

| Dəyər | Kim yazıb | Necə göstərilsin |
|---|---|---|
| `CUSTOMER` | Müştəri | Sağda |
| `STAFF` | Operator | Solda, `senderName` ilə |
| `SYSTEM` | Sistem | Mərkəzdə, boz |

Səs mesajında `voice: { seconds, peaks, transcript, transcriptStatus }` gəlir.
`peaks` dalğa formasını çəkmək üçündür, `transcript` səsin mətnə çevrilmiş halıdır.

---

## 2. Sürücü tətbiqi (`/api/driver`)

### 2.1 Giriş / profil

| Metod | Yol | Gövdə | Cavab `data` |
|---|---|---|---|
| POST | `/driver/login` | `{ "email": "surucu1@test.az", "pin": "4821" }` | `{ token, expiresAt, driver: DriverDto }` |
| POST | `/driver/logout` | — | `null` |
| GET | `/driver/me` | — | `DriverDto` (maşını ilə: `truck`) |

Sürücü hesabını **dispetçer** yaradır (qeydiyyat yoxdur). `driver.active = false` və ya maşın bağlanmayıbsa bəzi əməliyyatlar 403/409 qaytarır.

### 2.2 Reyslər

| Metod | Yol | Cavab | Qeyd |
|---|---|---|---|
| GET | `/driver/orders` | `DriverOrderDto[]` | Mənim **aktiv** reyslərim (+ açıq nasazlığı olan reys). Tarixçə yoxdur |
| GET | `/driver/orders/available` | `DriverOrderDto[]` | Boş yük hovuzu: yalnız maşın **FREE** olanda, maşına uyğun olanlar, yaxından uzağa (`distanceKm`). Maşın məşğuldursa boş siyahı |
| GET | `/driver/orders/{id}` | `DriverOrderDto` (`events` daxil) | Reys mənim deyilsə və hovuzda da deyilsə 403 |
| GET | `/driver/orders/history?page=0&size=20` | Daşıdığım bütün yüklər, ən yenisi əvvəldə: `DriverOrderDto[]` (`order` + həmin reysin `assignment`-i), səhifələnmiş (`total`). Sürücü maşın dəyişsə də köhnə reysləri burada qalır | — |

### 2.3 Reys addımları

| Metod | Yol | Nə vaxt | Nəticə |
|---|---|---|---|
| POST | `/driver/orders/{id}/accept` | Hovuzdan götürmək (`status = CREATED`) | `AssignmentDto`; sifariş `TRUCK_ASSIGNED` |
| POST | `/driver/orders/{id}/confirm` | `needsConfirm = true` olanda (dispetçer/avtopilot təyin edib) | Qəbul edildi. `assignment.confirmDeadline` keçibsə **409** (reys başqasına verilə bilər) |
| POST | `/driver/orders/{id}/start` | `TRUCK_ASSIGNED` | `IN_TRANSIT` (yola çıxdı) |
| POST | `/driver/orders/{id}/deliver` | `IN_TRANSIT` | `DELIVERED` |
| POST | `/driver/orders/{id}/release?reason=...` | Reysdən imtina (yola çıxmazdan əvvəl) | Sifariş yenidən `CREATED` (başqa maşına) |
| POST | `/driver/orders/{id}/breakdown` | Yolda nasazlıq | `IncidentDto`; sifariş `BREAKDOWN`, maşın `MAINTENANCE`, əvəzedici maşın axtarılır |
| POST | `/driver/orders/{id}/pickup` | **Əvəzedici** sürücü (`rescue = true`) nasazlıq yerində yükü götürdü | Yük əvəzedici maşına keçdi |
| POST | `/driver/truck/repaired` | Maşın təmir olundu | Maşın `FREE`; yük hələ götürülməyibsə 409 |

Hamısının gövdəsi boşdur, `breakdown` istisna:

```json
{ "type": "TIRES", "description": "Sağ arxa təkər partladı", "lat": 40.51, "lon": 47.65 }
```

`type`: `ENGINE`, `TIRES`, `BRAKES`, `ELECTRICAL`, `COOLING`, `FUEL`, `ACCIDENT`, `OTHER`.

**Ekran məntiqi (`DriverOrderDto`):**

| Şərt | Göstər |
|---|---|
| `needsConfirm = true` | **Qəbul et / İmtina** + geri sayım (`assignment.confirmDeadline`-ə qədər). "Yola çıx" gizli |
| `order.status = TRUCK_ASSIGNED`, `needsConfirm = false` | **Yola çıx**, **İmtina** |
| `order.status = IN_TRANSIT` | **Çatdırdım**, **Nasazlıq** |
| `rescue = true` və `order.status = TRUCK_ASSIGNED` | **Yükü götürdüm** (`pickup`) — yükləmə nöqtəsi `assignment.pickupLat/Lon` (nasazlıq yeri) |
| hovuzda (`mine = false`) | **Götür** (`accept`) |

### 2.4 GPS

`POST /driver/position` — `{ "lat": 40.4093, "lon": 49.8671 }`

- Tətbiq açıq və sürücünün aktiv reysi varkən: **hər 15–60 saniyədə** və ya **200 m** hərəkətdə (hansı əvvəl olarsa).
- Fonda göndərmək üçün Android foreground service + bildiriş lazımdır (batareya). Ən azı tətbiq açıq olanda göndərilsin.
- Mövqe avtopilot (50 km radius), "ən yaxın boş yük" və dispetçer xəritəsi üçün istifadə olunur.

### 2.5 Təhvil sübutu (şəkillər və imza)

| Metod | Yol | Gövdə / qeyd |
|---|---|---|
| GET | `/driver/orders/{id}/proof` | `ProofDto` (§5.8) |
| POST | `/driver/orders/{id}/proof/photos` | multipart: `stage` = `LOADING` \| `UNLOADING`, `image` (JPEG/PNG/WebP, ≤ 8 MB; əvvəlcə 1600 px-ə kiçildin). Hər mərhələdə ən çox 10 şəkil. Şəklə maşının o anki GPS yeri yazılır |
| DELETE | `/driver/orders/{id}/proof/photos/{pid}` | Öz şəklini silmək. Sifariş bağlanandan sonra mümkün deyil (409) |
| POST | `/driver/orders/{id}/proof/signature` | multipart: `receiverName`, `image` (imza PNG, ≤ 2 MB) **və ya** `refusalReason` (alıcı imzalamır), istəyə bağlı `remark`. Yalnız `IN_TRANSIT`-də |
| GET | `/driver/orders/{id}/proof/photos/{pid}`, `/proof/signature` | Fayl (token başlıqda) |

Axın:
1. **"Yola çıx"** basılanda yükləmə şəkillərini çəkdirin, sonra `start` göndərin.
2. **"Çatdırdım"** basılanda boşaltma şəkillərini çəkdirin, alıcının imzasını alın (və ya imzalamamasının səbəbini yazın), sonra `deliver` göndərin.

Serverdə `PROOF_REQUIRED=true` olanda sübutsuz `start` / `deliver` **409** qaytarır. Mesajı göstərin və şəkil ekranına qaytarın.
Hazırda bu rejim söndürülüb, amma tətbiq hər iki halda işləməlidir.

---

## 3. Bildirişlər (tətbiq içində)

| Metod | Yol | Cavab |
|---|---|---|
| GET | `/{scope}/notifications` | `{ items: NotificationDto[], unread: 3, seenId: 120 }` (son 30) |
| GET | `/{scope}/notifications/unread-count` | `{ unread: 3 }` — nişan (badge) üçün |
| POST | `/{scope}/notifications/seen` | `{ "lastId": 125 }` — bu id-yə qədər oxundu |
| GET | `/{scope}/notifications/stream` | **SSE** (`text/event-stream`) |

`{scope}` = `customer` \| `driver`.

**SSE axını** (tətbiq ön planda olanda, istəyə bağlı):

```
event: ready         data: ok                              ← qoşuldu
event: notification  data: { NotificationDto }             ← yeni bildiriş
event: change        data: { "entity": "ORDER", "id": 42, "orderId": 42, "truckId": null, "action": "UPDATED" }
: ping                                                     ← hər 25 san (şərh sətri, bağlantı canlı)
```

- `change` = "bu dəyişdi, ekranı yenilə" (məlumat yoxdur): `entity` ∈ `ORDER`, `ASSIGNMENT`, `ORDER_EVENT`, `INCIDENT`, `DRIVER`, `CUSTOMER`, `PAYMENT` (ödəniş alındı), `PROOF` (təhvil şəkli/imza), `RATING`, `SUPPORT` (canlı dəstəkdə yeni mesaj və ya status). Tanımadığınız `entity`-ni nəzərə almayın. Açıq ekranda `orderId` uyğun gəlirsə həmin sifarişi yenidən yüklə.
- Token etibarsızdırsa stream **gövdəsiz** 401/403 qaytarır (JSON yoxdur): yenidən qoşulmayın, giriş ekranına keçin.
- Başlıqla qoşulur (`X-Customer-Token` / `X-Driver-Token`); Dart-da `http` ilə stream oxunur (EventSource başlıq göndərə bilmir).
- Bağlantı qopsa 3–5 san sonra yenidən qoşul; qoşulanda `GET /notifications` ilə aradakıları götür.
- **Sadə variant:** SSE etmədən, tətbiq ön plana qayıdanda (`AppLifecycleState.resumed`) və push gələndə siyahıları yenidən yükləmək də kifayətdir.

---

## 4. Push bildirişləri (Firebase FCM)

### 4.1 Qeydiyyat

Girişdən sonra (və `onTokenRefresh`-də):

`POST /{scope}/push/token`

```json
{ "token": "<FCM token>", "platform": "ANDROID", "deviceId": "<cihazın sabit id-si>" }
```

- `platform`: `ANDROID` \| `IOS` (`WEB` veb üçündür).
- `deviceId`: eyni cihazın köhnə tokenini əvəz etmək üçün (məs. `android_id` və ya ilk açılışda yaradılıb saxlanan UUID). Tövsiyə olunur.

### 4.2 Payload

Android: `notification` + `data`, kanal **`freight_orders`** (tətbiqdə bu id ilə kanal yaradılsın, `Importance.high`), `tag: n-<id>`, `click_action: FLUTTER_NOTIFICATION_CLICK`. iOS: APNs, prioritet 10.

`data` açarları (hamısı **string**):

| Açar | Nümunə | Mənası |
|---|---|---|
| `id` | `"125"` | Bildiriş id-si (`seen` üçün) |
| `kind` / `type` | `"ASSIGNED"` | Hadisə növü (§6 `OrderEventType`) |
| `title`, `body` | | Mətn |
| `scope` | `"driver"` | `customer` \| `driver` |
| `orderId`, `orderNo` | `"42"`, `"166-2026-00042"` | Varsa |
| `screen` | `"order_details"` \| `"notifications"` | Klikdə açılacaq ekran |

Klikdə: `screen = order_details` → `orderId` ilə sifariş ekranı; əks halda bildirişlər siyahısı.

### 4.3 Çıxışda

`POST /{scope}/push/unregister` `{ "token": "<FCM token>" }` (və ya `DELETE /{scope}/push/token` eyni gövdə ilə) — **logout-dan əvvəl**, yoxsa çıxmış istifadəçiyə push gedər.

### 4.4 Kim nə alır

| Hadisə (`kind`) | Müştəri | Sürücü |
|---|---|---|
| `ASSIGNED` (maşın təyin olundu) | ✅ | ✅ (təsdiq gözləyirsə — qəbul et) |
| `ACCEPTED`, `STARTED`, `CARGO_PICKED_UP`, `DELIVERED` | ✅ | — |
| `BREAKDOWN` | ✅ | — |
| `REPLACEMENT_ASSIGNED` (əvəzedici maşın) | ✅ | ✅ (əvəzedici sürücüyə) |
| `TRANSFERRED` (reys başqa maşına keçdi) | ✅ | ✅ |
| `CANCELLED` | ✅ | ✅ (onun reysi idisə) |
| `SUPPORT` (operator cavab verdi, müştəri söhbətdə deyil) | ✅ | — |

`SUPPORT` push-una klikləndə çat ekranını açın. Orada operatorla söhbət görünür, çünki `GET /support/current` açıq müraciəti qaytarır.

Server tərəfində Firebase söndürülübsə push getmir, amma §3 bildirişləri (baza + SSE) işləyir.

---

## 5. Modellər

### 5.1 `OrderDto`

| Sahə | Tip | Qeyd |
|---|---|---|
| `id`, `orderNo` | long, string | `orderNo` göstərmək üçün |
| `status` | `OrderStatus` | |
| `customerName`, `contactName`, `contactPhone`, `contactEmail`, `taxId`, `referenceNo` | string | |
| `pickupAddress`, `pickupLat`, `pickupLon`, `pickupContactName`, `pickupContactPhone`, `pickupFrom`, `pickupTo` | | yükləmə |
| `destAddress`, `lat`, `lon`, `destContactName`, `destContactPhone`, `deliveryFrom`, `deliveryTo` | | çatdırılma (`lat`/`lon` — çatdırılma!) |
| `cargoType`, `tons`, `cargoDescription`, `volumeM3`, `packagesCount`, `packageType` | | yük |
| `declaredValue`, `hazardous`, `unNumber`, `tempMin`, `tempMax`, `fragile`, `stackable`, `urgent` | | xüsusiyyətlər |
| `needsLoadingHelp`, `needsUnloadingHelp`, `needsInsurance`, `specialInstructions` | | xidmətlər |
| `price`, `currency` (`"AZN"`), `paymentMethod`, `payer`, `invoiceRequired` | | ödəniş |
| `paymentStatus` (`UNPAID`\|`PARTIAL`\|`PAID`), `paidAt`, `discountPercent`, `discountReason`, `estimatedPrice` | | ödəniş vəziyyəti və endirim (yalnız oxumaq) |
| `createdAt` | Instant | |
| `manualOnly`, `autopilotNote` | | yalnız oxumaq üçün (dispetçer) |

### 5.2 `DriverOrderDto`

`{ order: OrderDto, assignment: AssignmentDto|null, incident: IncidentDto|null, rescue: bool, mine: bool, needsConfirm: bool, distanceKm: double|null, events: OrderEventDto[]|null }`

### 5.3 `CustomerDto`

`id, customerType, name, taxId, legalAddress, contactName, phone, email, bankName, bankAccount, contractNo, paymentTermsDays, creditLimit, status (PENDING|ACTIVE|BLOCKED), notes, createdAt, orderCount`

### 5.4 `DriverDto`

`id, fullName, phone, email, active, truckId, truckPlate, truck (TruckDto: plate, type, capacityTons, status, lat, lon, ...), licenseNumber, licenseCategories, licenseExpiry, medicalExpiry, experienceYears, adrCertified, ...`

### 5.5 `AssignmentDto`

`id, orderId, truckId, distanceKm, etaHours, cost, kind (INITIAL|REPLACEMENT), incidentId, pickupLat, pickupLon, pickupKm, pickupEtaHours, confirmDeadline, confirmedAt, assignedBy, createdAt`

### 5.6 `OrderEventDto`, `IncidentDto`, `NotificationDto`

- `OrderEventDto`: `id, orderId, type (OrderEventType), message, actor ("AVTOPILOT" = avtopilot), createdAt`
- `IncidentDto`: `id, orderId, type, description, lat, lon, status (AWAITING_TRUCK|REPLACEMENT_ASSIGNED|CLOSED), attempts, lastAttemptAt`
- `NotificationDto`: `id, orderId, orderNo, kind, title, body, createdAt, rating` — `rating: { stars, comment } | null` (yalnız müştərinin `DELIVERED` bildirişində, qiymətləndiribsə)

### 5.7 `TrackingDto`

`{ visible: bool, target: "PICKUP"|"DEST"|null, etaAt: Instant|null, km: double|null, updatedAt: Instant|null, stale: bool, lat, lon }`

### 5.8 `ProofDto`

`{ photos: [{ id, stage: LOADING|UNLOADING, lat, lon, createdAt }], signature: { receiverName, signed: bool, refusalReason, remark, createdAt } | null }`
— `signed: false` → alıcı imzalamayıb, səbəb `refusalReason`-dadır.

### 5.9 `RatingDto`, `InvoiceRow`

- `RatingDto`: `orderId, stars (1-5), comment, createdAt, updatedAt`
- `InvoiceRow`: `orderId, orderNo, invoiceNo, status, issuedOn (LocalDate), dueOn, amount, paid, remaining, currency, payer, customerId, customerName`
  - `status` dəyərləri: `UNPAID`, `PARTIAL`, `PAID`, `OVERDUE` (son tarix keçib), `NO_PRICE` (qiymət hələ yazılmayıb).
  - `amount` və `remaining` `null` ola bilər.

### 5.10 `CustomerTicket` (canlı dəstək)

`{ id, status: WAITING|ACTIVE|CLOSED, topic, stage, orderId, orderNo, summary, operatorName, queuePosition, operatorsOnline: bool, messages: MessageDto[], createdAt, closedAt, resolution }`

`MessageDto`: `{ id, sender: CUSTOMER|STAFF|SYSTEM, senderName, body, imageId, videoId, videoSize, voice: { id, seconds, peaks, transcript, transcriptStatus: PENDING|DONE|EMPTY|FAILED|OFF } | null, createdAt }`.
Şəkil, video və səs faylları `imageId` / `videoId` / `voice.id` ilə §1.7-dəki fayl ünvanlarından yüklənir.

---

## 6. Enum-lar

| Enum | Dəyərlər |
|---|---|
| `OrderStatus` | `CREATED`, `TRUCK_ASSIGNED`, `IN_TRANSIT`, `BREAKDOWN`, `DELIVERED`, `CANCELLED` |
| `CargoType` | `DRY_GOODS` (quru), `FROZEN_FOOD` (soyuq zəncir), `LIQUID` (sistern), `CONTAINER`, `HEAVY_MACHINERY` (ağır/uzun), `BULK_MATERIAL` (tökmə) |
| `PackageType` | `PALLET`, `BOX`, `BAG`, `BULK`, `DRUM`, `ROLL`, `OTHER` |
| `PaymentMethod` | `CASH`, `BANK_TRANSFER`, `CARD` |
| `Payer` | `SENDER`, `RECEIVER` |
| `CustomerType` / `CustomerStatus` | `COMPANY`, `INDIVIDUAL` / `PENDING`, `ACTIVE`, `BLOCKED` |
| `TruckType` | `TENT`, `REFRIGERATED`, `TANKER`, `CONTAINER`, `FLATBED`, `BOX`, `DUMP` |
| `TruckStatus` | `FREE`, `BUSY`, `MAINTENANCE` |
| `IncidentType` | `ENGINE`, `TIRES`, `BRAKES`, `ELECTRICAL`, `COOLING`, `FUEL`, `ACCIDENT`, `OTHER` |
| `PaymentStatus` (sifariş) | `UNPAID`, `PARTIAL`, `PAID` |
| `InvoiceStatus` | `UNPAID`, `PARTIAL`, `PAID`, `OVERDUE`, `NO_PRICE` |
| Dəstək `topic` / `stage` / `status` | `PRICE`, `DELIVERY`, `DAMAGE` / `LOADING`, `TRANSPORT`, `UNLOADING`, `EVACUATION` / `WAITING`, `ACTIVE`, `CLOSED` |
| Sübut `stage` | `LOADING`, `UNLOADING` |
| `OrderEventType` | `CREATED`, `ACCEPTED`, `ASSIGNED`, `STARTED`, `DELIVERED`, `CANCELLED`, `RELEASED`, `TRANSFERRED`, `BREAKDOWN`, `REPLACEMENT_SEARCH`, `REPLACEMENT_ASSIGNED`, `CARGO_PICKED_UP`, `NOTE` |

Naməlum enum dəyəri gəlsə tətbiq çökməsin (gələcəkdə əlavə oluna bilər): `unknown` kimi göstər.

---

## 7. Tipik axınlar

**Müştəri:**
1. Qeydiyyat → "Hesabınız yoxlanılır" ekranı (`PENDING`).
2. Giriş → `GET /me`: status `ACTIVE` olmalıdır → push tokeni göndər.
3. Sifariş yarat: forma ilə və ya köməkçi ilə (`pending` kartı → **Təsdiq et**).
4. Push `ASSIGNED` gəlir → `GET /orders/{id}` + `/events` + `/tracking` (xəritə).
5. Push `DELIVERED` gəlir → `/proof` (şəkillər və imza) → ⭐ rəy (`PUT /rating`).
6. Ödəniş: "Kartla ödə" (`/pay`) və ya "Hesablar" bölməsi.
7. Problem olanda köməkçi `support` təklif edir → `POST /support` → operatorla yazışma.

**Sürücü:** login → `GET /me` → push token → GPS göndərməyə başla → `GET /orders` (və `/orders/available`) → push `ASSIGNED` → `needsConfirm` → `confirm` → (yükləmə şəkilləri) → `start` → (boşaltma şəkilləri + imza) → `deliver`. Yolda problem → `breakdown`; təmirdən sonra → `truck/repaired`.

---

## 8. Test hesabları və yoxlama

- Serverdə (prod) demo məlumat yoxdur — hesabları dispetçer panelindən yaradın (sürücü: e-poçt + PİN; müştəri: qeydiyyat + dispetçer təsdiqi).
- Lokal `dev` profilində demo: müştərilər `demo.customer1…150@demo.az` / `Demo1234`, sürücülər `demo.driver1…45@demo.az` / PİN `1234`.
- Sürətli yoxlama (PowerShell / terminal):

```bash
curl -s -X POST https://app.51-20-59-167.sslip.io/api/driver/login \
  -H "Content-Type: application/json" -d '{"email":"surucu1@test.az","pin":"4821"}'
```

Sual və ya uyğunsuzluq olsa — backend komandasına yazın; kontrakt dəyişəndə bu faylın başındakı versiya tarixi yenilənir.
