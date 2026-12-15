# Freight Dispatch — Mobil API kontraktı (müştəri və sürücü tətbiqləri)

Versiya: 2026-12-11 (09:20) · Backend: Spring Boot 3, `main` branch

**Son dəyişikliklər:**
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

### 1.3 Sifarişlər

| Metod | Yol | Qeyd |
|---|---|---|
| GET | `/customer/orders?page=0&size=50` | Yalnız öz sifarişləri, yenidən köhnəyə. `total` cəmi göstərir |
| GET | `/customer/orders/{id}` | `OrderDto` |
| GET | `/customer/orders/{id}/events` | Tarixçə: `OrderEventDto[]` (§5.6) |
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

### 1.4 AI köməkçi (çat)

`POST /customer/assistant` — söhbət **tətbiqdə** saxlanılır, hər dəfə son mesajlar göndərilir (server yadda saxlamır).

```json
{ "messages": [
  { "role": "user", "content": "Sabah Bakıdan Gəncəyə 12 ton un lazımdır" },
  { "role": "assistant", "content": "Yükləmə ünvanı dəqiq haradır?" },
  { "role": "user", "content": "Binəqədi bazarı" }
] }
```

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

---|---|---|
| GET | `/customer/assistant/speech` | `{ "enabled": bool, "tts": bool, "voice": "az-AZ-BanuNeural" }` — `enabled` = serverdə Whisper var; `tts` = cavabı səsləndirmək olar |
| POST | `/customer/assistant/transcribe` | `multipart/form-data`, sahə adı **`audio`** (m4a/aac, webm/opus, ogg, wav; ≤ 5 MB, ≤ 120 san) → `{ "text": "..." }`. Dəqiqədə 10 |
| POST | `/customer/assistant/speak` | `{ "text": "..." }` → **mp3 baytları** (`audio/mpeg`). ≤ 1500 simvol oxunur. Dəqiqədə 20 |

Axın: səs yaz (Flutter `record` paketi, AAC/m4a, mono) → `transcribe` → mətni çat sahəsinə qoy (istifadəçi düzəldə bilsin) → `assistant` → `reply`-ı göstər və `tts: true` isə `speak` ilə oxu (`just_audio` / `audioplayers`).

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

- `change` = "bu dəyişdi, ekranı yenilə" (məlumat yoxdur): `entity` ∈ `ORDER`, `ASSIGNMENT`, `ORDER_EVENT`, `INCIDENT`, `DRIVER`, `CUSTOMER`. Açıq ekranda `orderId` uyğun gəlirsə həmin sifarişi yenidən yüklə.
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
- `NotificationDto`: `id, orderId, orderNo, kind, title, body, createdAt`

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
| `OrderEventType` | `CREATED`, `ACCEPTED`, `ASSIGNED`, `STARTED`, `DELIVERED`, `CANCELLED`, `RELEASED`, `TRANSFERRED`, `BREAKDOWN`, `REPLACEMENT_SEARCH`, `REPLACEMENT_ASSIGNED`, `CARGO_PICKED_UP`, `NOTE` |

Naməlum enum dəyəri gəlsə tətbiq çökməsin (gələcəkdə əlavə oluna bilər): `unknown` kimi göstər.

---

## 7. Tipik axınlar

**Müştəri:** register → (PENDING ekranı) → login → `GET /me` (ACTIVE?) → push token → sifariş yarat (forma və ya köməkçi) → push `ASSIGNED` → `GET /orders/{id}` + `/events` → push `DELIVERED`.

**Sürücü:** login → `GET /me` → push token → GPS göndərməyə başla → `GET /orders` (və `/orders/available`) → push `ASSIGNED` → `needsConfirm` → `confirm` → `start` → `deliver`. Yolda problem → `breakdown`; təmirdən sonra → `truck/repaired`.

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
