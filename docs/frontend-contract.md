# Freight Dispatch — Frontend ↔ Backend kontraktı

> Mobil tətbiqlər (müştəri, sürücü) üçün ayrıca, daha qısa kontrakt: [`mobile-contract.md`](mobile-contract.md).

Bu sənəd `freight-dispatch-frontend`in backend-dən nə gözlədiyini və backend-in nə verdiyini təsvir edir.
Mənbə kimi kod götürülüb: `controller/*`, `dto/*`, `enums/*` (backend) və `apps/*/src`, `shared/` (frontend).

Frontend üç ayrı tətbiqdir (bir repo, ortaq kod `shared/`):

| Tətbiq | Port (dev) | Kim üçün | API müştərisi | Giriş |
|---|---|---|---|---|
| `apps/dispatcher` | 5173 | işçilər: super admin, admin, dispetçer, redaktor | `api` (`shared/api/axios.js`) | e-poçt + parol → `X-Staff-Token` |
| `apps/customer` | 5174 | ictimai sayt + müştəri kabineti | `publicApi`, `customerApi` | e-poçt + parol → `X-Customer-Token` |
| `apps/driver` | 5175 | sürücülər | `driverApi` | e-poçt + PİN → `X-Driver-Token` |

Avtomatik yoxlama:

```bash
node scripts/check-contract.mjs ../freight-dispatch-frontend
```

Frontenddəki hər `api` / `publicApi` / `customerApi` / `driverApi` çağırışının backend-də eyni metod + yolla olduğunu yoxlayır; olmayan varsa exit code 1.

Son yoxlama: **2026-12-04** — bütün frontend çağırışları backend-də var (bildirişlər və Firebase push daxil).

Dev rejimində (`npm run dev`) hər tətbiq `/api` sorğularını Vite proxy ilə `http://localhost:8080`-ə ötürür (`VITE_API_PROXY`),
`Origin` başlığını silir: brauzer üçün API eyni ünvandadır, CORS lazım deyil. Tətbiqlər şəbəkədən IP ilə
(`http://<kompüterin IP-si>:5173`) və Cloudflare/ngrok tuneli ilə də açılır (`shared/vite.base.js`).

---

## 1. Ümumi qaydalar

| Mövzu | Qayda |
|---|---|
| Base URL | `VITE_API_URL` və ya `/api` (dev-də Vite proxy → `http://localhost:8080`) |
| Content-Type | `application/json` |
| Tarix-vaxt | `Instant` → ISO-8601 UTC (`2026-12-02T08:30:00Z`); `LocalDate` → `YYYY-MM-DD` |
| Enum-lar | böyük hərflə sətir (`TRUCK_ASSIGNED`); siyahı §5-də |
| Rəqəmlər | `double` sahələr göndərilməlidirsə `Number(...)`; boş sahə `null`, boş sətir yox |

### Cavab zərfi (`ApiResponse`)

Hər cavab — uğurlu və xəta — eyni formadadır:

```json
{ "success": true, "message": "Success", "data": { }, "page": 0, "size": 50, "total": 123 }
```

* `data` — obyekt, siyahı və ya `null`. Frontend: `unwrap(res) = res.data.data`.
* `page`, `size`, `total` yalnız səhifələnmiş siyahılarda var (`res.data.total` → `Pagination`).
* Xəta: `{ "success": false, "message": "…", "data": null }`. Frontend: `errMsg(err)` → `message`.

### Səhifələmə

`?page=0&size=50&sort=field,asc|desc`

* `size` 1–100 arasına sıxılır (`PageRequestFactory.MAX_SIZE = 100`) — 100-dən çox istəsəniz 100 gəlir.
* `sort` yalnız icazəli sahələrlə işləyir; tanınmayan sahə **xəta vermir**, default sıralama tətbiq olunur.

| Endpoint | Default size | İcazəli `sort` | Default |
|---|---|---|---|
| `GET /order` | 50 | id, createdAt, tons, status | createdAt,desc |
| `GET /truck` | 50 | id, plate, capacityTons, status, brand, manufactureYear, insuranceExpiry, techInspectionExpiry | id,asc |
| `GET /drivers` | 50 | id, fullName, createdAt | id,desc |
| `GET /customers` | 100 | id, name, createdAt, status | createdAt,desc |
| `GET /incident` | 50 | id, createdAt, status | id,desc |
| `GET /customers/{id}/orders`, `GET /customer/orders` | 50 | — | createdAt,desc |

### Xəta statusları

| Status | Nə vaxt | `message` nümunəsi |
|---|---|---|
| 400 | validasiya (`@Valid`) | `tons: must be greater than 0, cargoType: must not be null` — `sahə: mesaj`, vergüllə |
| 400 | səhv JSON / parametr tipi | `Sorğunun JSON formatı səhvdir`, `Parametrin dəyəri yanlışdır: status` |
| 401 | portal tokeni yox/bitib/hesab passiv | `Giriş tələb olunur`, `Sessiya bitib, yenidən daxil olun` |
| 404 | qeyd yoxdur | `Sifariş tapılmadı: 12` |
| 409 | status keçidi icazəsiz, maşın artıq məşğul, eyni anda redaktə, dublikat | `Status dəyişikliyi icazəli deyil: CREATED → IN_TRANSIT` |
| 422 | uyğun maşın yoxdur / maşın yükə uyğun deyil | `Seçilən maşın bu yükə uyğun deyil` |
| 429 | bir IP-dən çox giriş/qeydiyyat cəhdi (`Retry-After` başlığı, saniyə) və ya hesab müvəqqəti bloklanıb | `Çox cəhd. N saniyədən sonra yenidən yoxlayın` |
| 500 | gözlənilməz | `Serverdə gözlənilməz xəta baş verdi, ...` |
| 405 / 415 | yanlış metod / Content-Type | `Bu ünvan GET metodunu qəbul etmir (gözlənilən: [POST])` |

### Başlıqlar (headers)

| Başlıq | Kim göndərir | Harada lazımdır |
|---|---|---|
| `X-Staff-Token` | dispetçer tətbiqi (`api`), `localStorage.staffToken` | `/api/**` — driver, customer portalları, `POST /api/staff/login` və `GET /api/site` xaric |
| `X-Customer-Token` | müştəri portalı (`customerApi`) | `/api/customer/**` (login və register xaric) |
| `X-Driver-Token` | sürücü portalı (`driverApi`) | `/api/driver/**` (login xaric) |

401 gələndə token silinir və `staff-unauthorized` / `customer-unauthorized` / `driver-unauthorized` hadisəsi ilə giriş səhifəsinə yönləndirilir (login sorğusunun öz 401-i istisnadır).

Əvvəlki `X-User` başlığı **ləğv olunub**: sifariş tarixçəsində "kim etdi" (`assignedBy`, `actor`) artıq sessiyadakı işçidən yazılır — `Ad Soyad <email>`.

### Rollar (dispetçer tətbiqi)

Backend Spring Security-də yoxlayır (`az.freight.security.SecurityConfig`, rol iyerarxiyası + `@PreAuthorize`); frontend menyunu və marşrutları eyni qaydaya görə gizlədir (`StaffContext.can`).

| Bölmə / endpoint | SUPER_ADMIN | ADMIN | DISPATCHER | EDITOR |
|---|:-:|:-:|:-:|:-:|
| `/api/staff/me`, `/logout`, `/password` (öz hesabı) | ✓ | ✓ | ✓ | ✓ |
| `/api/order`, `/truck`, `/drivers`, `/customers`, `/incident` | ✓ | ✓ | ✓ | 403 |
| `PUT /api/site` (saytın məzmunu) | ✓ | ✓ | 403 | ✓ |
| `/api/staff/users` (istifadəçilər) | ✓ hamını | ✓ yalnız DISPATCHER, EDITOR | 403 | 403 |

Əlavə qaydalar (`StaffService`): heç kim özünü silə, passiv edə, rolunu dəyişə bilməz; sonuncu aktiv SUPER_ADMIN silinə/endirilə bilməz (409).
İlk SUPER_ADMIN-i `StaffBootstrap` yaradır: `STAFF_ADMIN_EMAIL` (default `admin@freight.local`), `STAFF_ADMIN_PASSWORD`; yalnız `dev` profilində parol verilməyibsə `Admin1234`.

---

## 2. Dispetçer tətbiqi (`api`, `X-Staff-Token`)

### Giriş və istifadəçilər

| Metod / yol | Gövdə | Cavab `data` | Rol |
|---|---|---|---|
| `POST /staff/login` | `{ email, password }` | `{ token, expiresAt, user: StaffDto }` | — |
| `POST /staff/logout` | — | `null` | hamı |
| `GET /staff/me` | — | `StaffDto` | hamı |
| `PUT /staff/password` | `{ currentPassword, newPassword }` | `null` (digər sessiyalar bağlanır) | hamı |
| `GET /staff/users?role&page&size&sort` | — | `StaffDto[]` | SUPER_ADMIN, ADMIN |
| `POST /staff/users` | `{ fullName, email, role, active, password }` (parol məcburi) | `StaffDto` (201) | SUPER_ADMIN, ADMIN |
| `PUT /staff/users/{id}` | eyni; `password` boş/null = dəyişmir | `StaffDto` | SUPER_ADMIN, ADMIN |
| `DELETE /staff/users/{id}` | — | `null` | SUPER_ADMIN, ADMIN |

`StaffDto` — `id, fullName, email, role, active, createdAt`. Sessiya `staff.session-hours` (12 saat); 5 uğursuz cəhd → 5 dəq blok (429).

### Saytın məzmunu

| Metod / yol | Gövdə | Cavab | Kim |
|---|---|---|---|
| `GET /site` | — | `SiteContentDto` (bazada yoxdursa standart mətn) | hamı, girişsiz (müştəri saytı `publicApi`) |
| `PUT /site` | `SiteContentDto` | `SiteContentDto` | SUPER_ADMIN, ADMIN, EDITOR |

`SiteContentDto` — `companyName*` (≤100), `heroTitle*` (≤150), `heroSubtitle` (≤400), `about` (≤3000), `services[]` (≤12; `{ title*, description }`), `phone`, `email`, `address`, `workingHours`; yalnız cavabda `updatedAt`, `updatedBy`.


### Sifarişlər

| Metod / yol | Gövdə | Cavab `data` | Səhifə |
|---|---|---|---|
| `GET /order?page&size&sort` | — | `OrderDto[]` | Orders, Dashboard |
| `GET /order/{id}` | — | `OrderDto` | OrderDispatch |
| `POST /order` | `OrderDto` | `OrderDto` | OrderCreate |
| `PUT /order/{id}/status` | `{ status, reason? }` | `OrderDto` | OrderDispatch → **OrderActions** (yeni) |
| `GET /order/{id}/events` | — | `OrderEventDto[]` | OrderDispatch |
| `POST /order/{id}/dispatch` | — | `Candidate[]` (heç nə dəyişmir) | OrderDispatch |
| `GET /order/{id}/dispatch/diagnose` | — | `TruckDiagnosis[]` | OrderDispatch |
| `POST /order/{id}/assign` | `{ truckId }` və ya boş (avtomatik ən yaxşı) | `AssignmentDto` | OrderDispatch |
| `POST /order/{id}/transfer` | `{ truckId, outOfService, reason? }` | `AssignmentDto` | OrderDispatch → **OrderActions** (yeni) |

**Status keçidləri** (`PUT /order/{id}/status`, `OrderService.isAllowed`):

| Hazırkı | İcazəli hədəf |
|---|---|
| CREATED | CANCELLED |
| TRUCK_ASSIGNED | IN_TRANSIT, CANCELLED, CREATED (hovuza qaytar) |
| IN_TRANSIT | DELIVERED, CANCELLED, CREATED |
| BREAKDOWN | CANCELLED |
| DELIVERED, CANCELLED | — (409) |

Eyni statusa keçid xəta vermir, sifarişi olduğu kimi qaytarır. `CREATED/CANCELLED/DELIVERED` maşını boşaldır və açıq nasazlığı bağlayır.

**Transfer**: yalnız `TRUCK_ASSIGNED`/`IN_TRANSIT` (yoxsa 409); yeni maşın `FREE` olmalıdır (409); yükə uyğun olmalıdır (422); eyni maşın — 400.

### Maşınlar

| Metod / yol | Gövdə | Cavab | Səhifə |
|---|---|---|---|
| `GET /truck?status&page&size&sort` | — | `TruckDto[]` | Trucks, Dashboard, Drivers, Incidents |
| `GET /truck/{id}` | — | `TruckDto` | TruckDetail, TruckForm |
| `POST /truck` | `TruckDto` | `TruckDto` | TruckForm |
| `PUT /truck/{id}` | `TruckDto` | `TruckDto` | TruckForm |
| `PUT /truck/{id}/position` | `{ lat, lon }` | `TruckDto` | Trucks |
| `PUT /truck/{id}/status` | `{ status: FREE \| MAINTENANCE }` | `TruckDto` | TruckDetail (**yeni düymə**) |
| `GET /truck/{id}/orders` | — | `OrderDto[]` | TruckDetail |

`BUSY` əl ilə verilmir (400); reysdəki maşının statusu dəyişmir (409).

### Sürücülər

| Metod / yol | Gövdə | Cavab |
|---|---|---|
| `GET /drivers?page&size&sort` | — | `DriverDto[]` |
| `POST /drivers` | `DriverCreateDto` (profil + `phone`, `pin`; `email` məcburi, unikal) | `DriverDto` |
| `PUT /drivers/{id}` | `DriverUpdateDto` (profil + `active`) | `DriverDto` |
| `PUT /drivers/{id}/pin` | `{ pin }` — 4–8 rəqəm | `null` |

### Müştərilər

| Metod / yol | Gövdə | Cavab |
|---|---|---|
| `GET /customers?status&page&size&sort` | — | `CustomerDto[]` |
| `GET /customers/pending-count` | — | `{ count }` |
| `GET /customers/{id}` | — | `CustomerDto` |
| `POST /customers` | `CustomerRegisterDto` (profil + `phone`, `password`; `email` məcburi, unikal) | `CustomerDto` |
| `PUT /customers/{id}` | `CustomerAdminUpdateDto` (profil + `status`, `contractNo`, `paymentTermsDays`, `creditLimit`, `notes`) | `CustomerDto` |
| `PUT /customers/{id}/password` | `{ password }` — ≥8, hərf + rəqəm | `null` |
| `GET /customers/{id}/orders?page&size` | — | `OrderDto[]` |

### Nasazlıqlar

| Metod / yol | Gövdə | Cavab |
|---|---|---|
| `GET /incident?status&page&size&sort` | — | `IncidentDto[]` |
| `GET /incident/{id}` | — | `IncidentDto` (frontenddə istifadə olunmur) |
| `POST /incident/{id}/assign` | `{ truckId }` | `IncidentDto` |

---

## 3. Müştəri portalı (`customerApi`, `X-Customer-Token`)

| Metod / yol | Gövdə | Cavab |
|---|---|---|
| `POST /customer/register` | `CustomerRegisterDto` | `CustomerDto` (status `PENDING` — dispetçer aktivləşdirənə qədər giriş yoxdur) |
| `POST /customer/login` | `{ email, password }` | `{ token, expiresAt, customer }` |
| `POST /customer/logout` | — | `null` |
| `GET /customer/me` / `PUT /customer/me` | — / `CustomerProfileDto` | `CustomerDto` |
| `GET /customer/orders?page&size` | — | `OrderDto[]` (yalnız özününkülər) |
| `POST /customer/orders` | `OrderDto` (`customerId`, `customerName` serverdə müştəridən götürülür) | `OrderDto` |
| `GET /customer/orders/{id}` | — | `OrderDto` (frontenddə istifadə olunmur) |
| `GET /customer/orders/{id}/events` | — | `OrderEventDto[]` |
| `POST /customer/orders/{id}/cancel` | `{ reason? }` və ya `{}` | `OrderDto` |
| `POST /customer/assistant` | `{ messages: [{ role: user\|assistant, content }] }` (≤30 mesaj, hər biri ≤2000) | `{ reply, order, ordersChanged, pending }` — `pending` təsdiq gözləyən layihədir (bax: mobile-contract.md §1.4) |
| `POST /customer/password/forgot` | `{ email }` (token lazım deyil) | həmişə eyni mesaj; e-poçta `<CUSTOMER_APP_URL>/portal?reset=<token>` linki (30 dəq) |
| `POST /customer/password/reset` | `{ token, password }` (token lazım deyil) | parol dəyişir, bütün sessiyalar bağlanır; köhnə/işlənmiş link → 400 |
| `GET /customer/assistant/pending` | — | `PendingAction` və ya `null` |
| `POST /customer/assistant/actions/{id}/confirm` | — | `{ reply, order, ordersChanged, pending }`; köhnə `id` → 409 |
| `DELETE /customer/assistant/actions/{id}` | — | `{ reply, ... }`: layihə silinir |

Sessiya `customer.session-hours` (24 saat).

**Giriş identifikatoru e-poçtdur** (V104). Telefon yalnız əlaqə üçündür.
* E-poçt kiçik hərflə saxlanılır və müqayisə olunur: `Info@Firma.AZ` = `info@firma.az`.
* Qeydiyyatda, dispetçerin yaratmasında və profil redaktəsində (`PUT /customer/me`, `PUT /customers/{id}`) `email` məcburidir; başqa müştəridə varsa 409 `Bu e-poçt ilə müştəri artıq qeydiyyatdadır`.
* V104-dən əvvəl e-poçtsuz yaradılmış müştərilər daxil ola bilmir — dispetçer **Müştərilər → Redaktə** ilə e-poçt əlavə etməlidir.
* Səhv e-poçt/parol → 401; 5 uğursuz cəhddən sonra müvəqqəti blok → 429; BLOCKED hesab → 403.

## 4. Sürücü portalı (`driverApi`, `X-Driver-Token`)

| Metod / yol | Gövdə | Cavab |
|---|---|---|
| `POST /driver/login` | `{ email, pin }` | `{ token, expiresAt, driver }` |
| `POST /driver/logout` | — | `null` |
| `GET /driver/me` | — | `DriverDto` (`truck` daxil) |
| `GET /driver/orders` | — | `DriverOrderDto[]` (aktiv reysləri) |
| `GET /driver/orders/available` | — | `DriverOrderDto[]` (hovuz) |
| `GET /driver/orders/{id}` | — | `DriverOrderDto` (`order`, `assignment`, `incident`, `rescue`, `mine`, `distanceKm`, `events`) |
| `POST /driver/orders/{id}/accept` | — | `AssignmentDto` |
| `POST /driver/orders/{id}/start` | — | `null` |
| `POST /driver/orders/{id}/pickup` | — | `null` (nasazlıq yerində yükü götürdü) |
| `POST /driver/orders/{id}/deliver` | — | `null` |
| `POST /driver/orders/{id}/release?reason=` | — | `null` (hovuza qaytarır) |
| `POST /driver/orders/{id}/breakdown` | `{ type, description?, lat?, lon? }` | `IncidentDto` |
| `POST /driver/truck/repaired` | — | `null` (maşın yenidən `FREE`) |

Sessiya `driver.session-hours` (12 saat).

**Giriş: e-poçt + PİN** (V104). E-poçt kiçik hərflə saxlanılır, sürücülər arasında unikaldır (409 `Bu e-poçt ilə sürücü artıq var`), `POST /drivers` və `PUT /drivers/{id}`-də məcburidir. E-poçtsuz köhnə sürücü daxil ola bilmir — dispetçer **Sürücülər → Redaktə** ilə əlavə edir. Dev profilində test sürücüləri: `driver1@test.az` … `driverN@test.az`, PİN `1234`.

---

## 5. DTO-lar və enum-lar

### OrderDto (sorğu və cavab)

Məcburi: `customerName` (≤200), `cargoType`, `tons` (>0), `lat`, `lon` (təyinat koordinatı).

| Qrup | Sahələr |
|---|---|
| Müştəri | `customerId`, `customerName`, `contactName`, `contactPhone`, `contactEmail`, `taxId` (10 rəqəm və ya boş), `referenceNo` |
| Yükləmə | `pickupAddress`, `pickupLat`, `pickupLon`, `pickupContactName`, `pickupContactPhone`, `pickupFrom`, `pickupTo` |
| Təyinat | `destAddress`, `lat`, `lon`, `destContactName`, `destContactPhone`, `deliveryFrom`, `deliveryTo` |
| Yük | `cargoType`, `tons`, `cargoDescription`, `volumeM3`, `packagesCount`, `packageType`, `declaredValue`, `hazardous`, `unNumber`, `tempMin`, `tempMax`, `fragile`, `stackable` (default true), `urgent` |
| Xidmət | `needsLoadingHelp`, `needsUnloadingHelp`, `needsInsurance`, `specialInstructions` |
| Ödəniş | `price`, `currency` (3 böyük hərf, default AZN), `paymentMethod`, `payer`, `invoiceRequired` |
| Yalnız cavab | `id`, `orderNo`, `status`, `createdAt` |

### Digər cavab DTO-ları

* **TruckDto** — `id, plate, type, capacityTons, costPerKm, lat, lon, brand, model, manufactureYear, vin, bodyLengthM, bodyWidthM, bodyHeightM, volumeM3, axles, fuelType, ownerType, hasTailLift, adrCertified, tempMin, tempMax, gpsDeviceId, insuranceExpiry, techInspectionExpiry, lastServiceDate, odometerKm, notes`; yalnız cavab: `status, positionUpdatedAt, driverId, driverName, driverPhone`.
* **DriverDto** — `id, fullName, phone, active, truckId, truckPlate, truck, nationalId, birthDate, licenseNumber, licenseCategories, licenseExpiry, experienceYears, address, email, emergencyContactName, emergencyContactPhone, hireDate, medicalExpiry, adrCertified, notes, createdAt`.
* **CustomerDto** — `id, customerType, name, taxId, legalAddress, contactName, phone, email, bankName, bankAccount, contractNo, paymentTermsDays, creditLimit, status, notes, createdAt, orderCount`.
* **AssignmentDto** — `id, orderId, truckId, distanceKm, etaHours, cost, score, reason, assignedBy, createdAt, kind, incidentId, pickupLat, pickupLon, pickupKm, pickupEtaHours`.
* **Candidate** — `truckId, plate, type, capacityTons, distanceKm, etaHours, cost, score, reasons[]`.
* **TruckDiagnosis** — `truckId, plate, type, capacityTons, status, suitable, problems[]`.
* **IncidentDto** — `id, orderId, type, description, lat, lon, status, attempts, lastAttemptAt, createdAt, replacementAssignedAt, closedAt, truckId, truckPlate, driverName, driverPhone, replacementTruckId, replacementPlate, replacementDriverName, replacementDriverPhone, pickupKm, pickupEtaHours`.
* **OrderEventDto** — `id, orderId, type, message, actor, createdAt`.

### Validasiya (frontend formalarına uyğun)

| Sahə | Qayda |
|---|---|
| Giriş e-poçtu `email` (müştəri, sürücü) | məcburi, e-poçt formatı, ≤200, unikal, kiçik hərfə çevrilir |
| VÖEN `taxId` | 10 rəqəm və ya boş |
| IBAN `bankAccount` | `AZ` + 2 rəqəm + 4 hərf + 20 simvol |
| Müştəri parolu | 8–64, ən azı bir hərf və bir rəqəm |
| Sürücü PİN | 4–8 rəqəm |
| FİN `nationalId` | 7 hərf/rəqəm |
| Vəsiqə nömrəsi | 6–12 hərf/rəqəm |
| Vəsiqə kateqoriyası | `B, BE, C, CE, C1, D` vergüllə |
| Dövlət nömrəsi `plate` | böyük hərf/rəqəm, 5–16 simvol (məs. `10-AA-166`) |
| VIN | 17 simvol, I/O/Q yox; və ya boş |
| `manufactureYear` | 1990 – cari il |

### Enum-lar (frontend `utils/labels.js` ilə eynidir)

| Enum | Dəyərlər |
|---|---|
| OrderStatus | CREATED, TRUCK_ASSIGNED, IN_TRANSIT, BREAKDOWN, DELIVERED, CANCELLED |
| TruckStatus | FREE, BUSY, MAINTENANCE |
| TruckType | TENT, REFRIGERATED, TANKER, CONTAINER, FLATBED, BOX, DUMP |
| CargoType → uyğun maşın | DRY_GOODS → TENT/CONTAINER/BOX · FROZEN_FOOD → REFRIGERATED · LIQUID → TANKER · CONTAINER → CONTAINER/FLATBED · HEAVY_MACHINERY → FLATBED · BULK_MATERIAL → DUMP |
| PackageType | PALLET, BOX, BAG, BULK, DRUM, ROLL, OTHER |
| PaymentMethod / Payer | CASH, BANK_TRANSFER, CARD / SENDER, RECEIVER |
| IncidentType | ENGINE, TIRES, BRAKES, ELECTRICAL, COOLING, FUEL, ACCIDENT, OTHER |
| IncidentStatus | AWAITING_TRUCK, REPLACEMENT_ASSIGNED, CLOSED |
| OrderEventType | CREATED, ACCEPTED, ASSIGNED, STARTED, DELIVERED, CANCELLED, RELEASED, TRANSFERRED, BREAKDOWN, REPLACEMENT_SEARCH, REPLACEMENT_ASSIGNED, CARGO_PICKED_UP, NOTE |
| CustomerType / CustomerStatus | COMPANY, INDIVIDUAL / PENDING, ACTIVE, BLOCKED |
| FuelType / OwnerType | DIESEL, PETROL, LPG, CNG, ELECTRIC / COMPANY, OWNER_OPERATOR, LEASED |
| AssignmentKind | INITIAL, REPLACEMENT |

Yeni enum dəyəri əlavə olunsa `labels.js`-də ad verilməlidir, yoxsa UI-də boş görünür.

---

## 6. Bu yoxlamada düzəldilənlər və qalan risklər

### Düzəldildi (2026-12-02)

| # | Problem | Düzəliş |
|---|---|---|
| F1 | `PUT /order/{id}/status` backend-də var, UI-də yox idi — dispetçer sifarişi ləğv edə / hovuza qaytara bilmirdi | `components/OrderActions.jsx`: "Ləğv et", "Hovuza qaytar" (səbəb soruşulur), yalnız icazəli statuslarda |
| F2 | `POST /order/{id}/transfer` UI-də yox idi | OrderActions → "Başqa maşına ötür" modalı: boş maşın siyahısı, "köhnə maşın xidmətdən çıxsın", səbəb |
| F3 | `PUT /truck/{id}/status` UI-də yox idi | TruckDetail: "Xidmətdən çıxar" / "Xidmətə qaytar" |
| F4 | `application.yml`-də real DB parolu default dəyər kimi yazılmışdı | `${DB_PASSWORD:postgres}`; real parol yalnız mühit dəyişənində |
| F5 | Kontrakt sənədi və avtomatik yoxlama yox idi | bu sənəd + `scripts/check-contract.mjs` |
| F7 | Dispetçer API-si girişsiz idi, `X-User` saxtalaşdırıla bilərdi; bütün rollar bir tətbiqdə idi | V105: `staff_user`/`staff_session`, `StaffAuthInterceptor` (4 rol), `/api/staff/**`, `/api/site`; frontend 3 tətbiqə bölündü |
| F6 | Sürücü və müştəri telefonla daxil olurdu | Giriş e-poçtla: V104 (unikal indeks), `findByEmail`, login DTO-ları `email`, profil DTO-larında `email` məcburi, frontend giriş formaları |

Yoxlanıldı, uyğundur: frontendin oxuduğu bütün sahələr DTO-larda var; göndərilən bütün gövdələr DTO sahə adları ilə üst-üstə düşür; bütün enum-lar `labels.js`-də var; 62 unikal frontend çağırışının hamısı backend-də var.

### Qalan risklər

| # | Risk | Tövsiyə |
|---|---|---|
| R1 | ~~Dispetçer API-si autentifikasiyasızdır~~ — F7 ilə həll olundu. ~~Login-ə IP rate limit yoxdur~~ — həll olundu (429) | — |
| R2 | Siyahılar 100 ilə məhduddur: Dashboard son 100 sifarişdən hesablayır; Drivers/Incidents/OrderCreate/Transfer maşın-müştəri seçimində ilk 100-ü görür | Dashboard üçün `/order/stats` endpoint-i; seçimlər üçün axtarışlı (`?q=`) select |
| R3 | Müştəri portalı `size=100` istəyir, səhifələmə yoxdur — 100-dən çox sifarişi olan müştəri köhnələri görmür | Portalda `Pagination` |
| R4 | Validasiya mesajı `sahə: mesaj` formasındadır, sahə adı ingiliscə (`tons:`) | `errors: { field: msg }` əlavə edib formada sahənin yanında göstərmək |
| R5 | Bilinməyən `sort` sahəsi səssizcə default-a düşür | Qəsdən belədir; sənəddə qeyd olunub |
| R6 | Backend-in `GET /incident/{id}`, `GET /customer/orders/{id}` istifadə olunmur | Zərərsiz; saxlanılır |

---

## 7. Bildirişlər (hər üç tətbiq)

`{scope}` = `staff` (`X-Staff-Token`, yalnız SUPER_ADMIN/ADMIN/DISPATCHER — redaktora 403), `customer` (`X-Customer-Token`), `driver` (`X-Driver-Token`).

| Metod | Yol | Gövdə / cavab |
|---|---|---|
| GET | `/api/{scope}/notifications` | `{ items: NotificationDto[] (son 30), unread: number, seenId: number }` |
| POST | `/api/{scope}/notifications/seen` | `{ lastId }` — bu id-yə qədər hamısı oxunmuş sayılır; cavab `data: null` |
| GET | `/api/{scope}/notifications/stream` | `text/event-stream`: əvvəl `event: ready`, sonra hər yeni bildiriş `event: notification`, `id: <id>`, `data: NotificationDto` (JSON); hər 25 s şərh sətri (`:`) bağlantını saxlayır |

`NotificationDto`: `{ id, orderId, orderNo, kind, title, body, createdAt }`. `kind` = `OrderEventType` (`CREATED`, `ASSIGNED`, `ACCEPTED`, `STARTED`, `CARGO_PICKED_UP`, `DELIVERED`, `CANCELLED`, `RELEASED`, `TRANSFERRED`, `BREAKDOWN`, `REPLACEMENT_ASSIGNED`).

| Kim alır | Hansı hadisələr |
|---|---|
| Dispetçerlər (hamısı birlikdə) | CREATED, ACCEPTED, RELEASED, BREAKDOWN, REPLACEMENT_ASSIGNED, CANCELLED, DELIVERED |
| Müştəri (öz sifarişləri) | ASSIGNED, ACCEPTED, STARTED, BREAKDOWN, REPLACEMENT_ASSIGNED, CARGO_PICKED_UP, DELIVERED, CANCELLED, TRANSFERRED |
| Sürücü (öz maşınının reysi) | ASSIGNED, TRANSFERRED, REPLACEMENT_ASSIGNED, CANCELLED — sürücünün özünün etdiyi hərəkət özünə gəlmir |

Frontend: `EventSource` başlıq göndərə bilmədiyi üçün axın `fetch` + `ReadableStream` ilə oxunur (`shared/notifications.js`), token URL-ə yazılmır.
Bağlantı qopanda 1 s → 30 s artan fasilə ilə yenidən qoşulur. Zəng ikonu `shared/components/NotificationBell.jsx`.
Nginx arxasında `/notifications/stream` üçün `proxy_buffering off;` və `proxy_read_timeout 1h;` lazımdır.

Swagger (`/swagger-ui.html`) yalnız `dev` profilində açıqdır.

### Səslə sifariş (Whisper → köməkçi)

| Metod | Yol | Cavab |
|---|---|---|
| GET | `/api/customer/assistant/speech` | `{ "enabled": true }`: serverdə Whisper qoşuludur |
| POST | `/api/customer/assistant/transcribe` | multipart, sahə `audio` (webm/ogg/m4a/wav, ≤ 5 MB, ≤ 120 san) → `{ "text": "..." }` |
| POST | `/api/customer/assistant/speak` | `{ "text": "..." }` → `audio/mpeg` (Azure, `az-AZ-BanuNeural`). Markdown/emoji təmizlənir, ≤ 1500 simvol |

`GET .../speech` cavabında həm də `tts` (səsləndirmə qoşuludurmu) və `voice` var. `speak` dəqiqədə 20 sorğu ilə məhdudlaşır, eyni mətn yaddaşdan qaytarılır (pul xərcləmir).

- `enabled: false` olanda frontend brauzerin öz tanımasına (`SpeechRecognition`, `az-AZ`) qayıdır.
- Alınan mətn adi mesaj kimi `POST /api/customer/assistant`-a gedir: DeepSeek oxuyur, çatışmayanı soruşur, təsdiqdən sonra sifarişi yaradır.
- Limit: istifadəçi başına dəqiqədə 10 səs. Xətalar: 413 (çox uzun), 422 (səs oxunmadı/eşidilmədi), 429, 503 (servis işləmir).
- Köməkçi mesajı indi ən çox 4000 simvoldur (uzun zəng mətnləri üçün).

### Canlı yeniləmə (`change` hadisəsi)

Eyni SSE axını (`/api/{scope}/notifications/stream`) bildirişlərdən əlavə **`event: change`** göndərir. Bu, lentə yazılmır, yalnız "bu dəyişdi, yenilə" siqnalıdır:

```json
{ "entity": "ORDER", "id": 42, "orderId": 42, "truckId": null, "action": "UPDATED" }
```

| entity | nə vaxt | kim alır |
|---|---|---|
| `ORDER` | sifariş yarandı / status / ləğv | dispetçer, sifarişin müştərisi, **bütün sürücülər** (boş sifarişlər siyahısı) |
| `ASSIGNMENT` | təyinat, qəbul, imtina, buraxma | dispetçer, müştəri, həmin maşının sürücüsü |
| `ORDER_EVENT` | sifariş tarixçəsinə yeni qeyd | dispetçer, müştəri, sürücü |
| `INCIDENT` | nasazlıq | dispetçer, müştəri, sürücü |
| `TRUCK` | maşın dəyişdi (GPS mövqeyi daxil) | yalnız dispetçer |
| `DRIVER` | sürücü profili / maşın bağlantısı | dispetçer, həmin sürücü |
| `CUSTOMER` | qeydiyyat, təsdiq, profil | dispetçer, həmin müştəri |
| `AUTOPILOT` | avtopilotun qərarı, qeyd, "əl ilə" | yalnız dispetçer |

- Göndərmə tranzaksiya **uğurla bitəndən sonra** olur; geri qaytarılan dəyişiklik getmir.
- Gövdədə şəxsi məlumat yoxdur. Səhifə təzə məlumatı öz tokeni ilə REST-dən çəkir (icazə orada yoxlanılır).
- Frontend: `shared/live.js` → `useLiveRefresh(load, { entities, match, delay })`. Hadisələr `delay` (ms) pəncərəsində bir yükləməyə yığılır.
- Bağlantı qopub yenidən qurulanda frontend özü `{ entity: '*' }` yayır: açıq səhifələrin hamısı yenilənir.

### Push bildirişləri (Firebase)

| Metod | Yol | Gövdə / cavab |
|---|---|---|
| GET | `/api/{scope}/push/config` | `{ enabled, apiKey, authDomain, projectId, messagingSenderId, appId, vapidKey, devices }`; Firebase söndürülübsə `enabled: false`, qalanları `null` |
| POST | `/api/{scope}/push/token` | `{ token, platform?, deviceId? }` (FCM tokeni ≤512; platform `WEB` (default) / `ANDROID` / `IOS`) — bu cihazı qeyd edir. Eyni token başqa hesabdan gəlsə, yeni sahibə keçir; eyni `deviceId`-nin köhnə tokeni silinir. 10-dan çox cihaz → 409 |
| DELETE | `/api/{scope}/push/token` | `{ token }` — `unregister` ilə eyni (mobil klientlər üçün) |
| GET | `/api/{scope}/notifications/unread-count` | `{ unread }` |
| POST | `/api/{scope}/push/unregister` | `{ token }` — yalnız öz tokenini silir. **Çıxışdan əvvəl** çağırılır (`shared/push.js → unregisterPush`) |

Vebə push mesajı "yalnız data"dır (mobilə notification + data — `docs/mobile-push.md`): `{ id, kind, title, body, orderId?, url }` (hamısı mətn). `url` — klikdə açılan nisbi yol:
dispetçer və sürücüdə `/orders/{id}`, müştəridə `/portal`. Bildirişi `public/push-sw.js` göstərir; tətbiqin görünən pəncərəsi varsa göstərmir.

## 8. Avtopilot

Dispetçer tətbiqi (`api`, `X-Staff-Token`). Baxmaq: SUPER_ADMIN, ADMIN, DISPATCHER. `PUT /api/autopilot` — yalnız SUPER_ADMIN, ADMIN (başqasına 403).

| Metod | Yol | Gövdə / cavab |
|---|---|---|
| GET | `/api/autopilot` | `{ settings, stats, canEdit, zone }` |
| PUT | `/api/autopilot` | `{ settings, includePending }` → eyni cavab. `includePending`: söndürülmüş halından yandırılanda artıq gözləyən sifarişlərə də baxılsın |
| POST | `/api/autopilot/run` | indi yoxla (fonda) |
| GET | `/api/autopilot/decisions?orderId=&limit=50` | `Decision[]`, yenidən köhnəyə |
| PUT | `/api/order/{id}/manual` | `{ manualOnly }` — avtopilot bu sifarişə toxunmasın / yenidən toxunsun |

`settings`: `{ mode: OFF|SUGGEST|AUTO, maxPickupKm, confirmMinutes (1–240), maxAttempts (1–20), maxTons, skipHazardous, urgentAuto, workFrom "HH:mm[:ss]", workTo, leadHours (0–168), activeSince, updatedBy, updatedAt }` (son üçü yalnız cavabda).
`workFrom == workTo` → bütün gün; `workFrom > workTo` → gecəni keçən aralıq.

`stats` (son 24 saat): `{ counts: {ASSIGNED, SUGGESTED, SKIPPED, TIMEOUT, DECLINED, HANDED_BACK, WARNED, OVERDUE}, topReasons: [{reason, count}], suggestionsTaken, suggestionsTotal, confirmed, timedOut, declined, avgConfirmSeconds, pending }`.

`Decision`: `{ id, orderId, action, truckId, plate, score, reason, createdAt }`.

`OrderDto`-ya əlavə (yalnız cavabda): `manualOnly`, `autopilotNote` (məs. "🤖 Tövsiyə: 10-AB-331 · yükləməyə 12 km" və ya niyə təyin olunmadığı).
`AssignmentDto`-ya: `confirmDeadline`, `confirmedAt`. Tarixçədə avtopilotun addımlarının `actor` = `"AVTOPILOT"`.

Sürücü portalı:

| Metod | Yol | |
|---|---|---|
| POST | `/api/driver/orders/{id}/confirm` | avtopilotun reysini qəbul et. Müddət bitibsə 409. İmtina — mövcud `/release` |

`DriverOrderDto.needsConfirm = true` → sürücüyə geri sayım və "Qəbul et / İmtina" göstərilir (`assignment.confirmDeadline`-a qədər). "Yola çıx" da qəbul sayılır.

Bildiriş: dispetçerlərə `kind: "AUTOPILOT"` (maşın tapılmır, vaxtı keçib, dispetçerə qaytarıldı, rejim dəyişdi).

## Hesab bərpası və iki mərhələli giriş (xülasə)

| Kim | Parol/PİN unudulanda | İki mərhələli giriş |
|---|---|---|
| Müştəri | Özü: `POST /customer/password/forgot` → e-poçtda link → `POST /customer/password/reset` (SMTP lazımdır). Dispetçer də `PUT /customers/{id}/password` ilə sıfırlaya bilər | Yoxdur |
| Sürücü | Dispetçer yeni PİN verir (`PUT /drivers/{id}/pin`, 6–8 rəqəm) | Yoxdur |
| İşçi (dispetçer/admin) | Admin yeni parol təyin edir (İstifadəçilər) | Var (TOTP): `POST /staff/2fa/setup` → `{ secret, otpauthUrl }` (QR), `POST /staff/2fa/enable { code }`, `POST /staff/2fa/disable { password, code }`; admin: `POST /staff/users/{id}/2fa/reset`. Girişdə 2FA açıqdırsa və `code` yoxdursa **428** → kod sahəsini göstərib `POST /staff/login { email, password, code }` |

