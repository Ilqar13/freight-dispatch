# freight-dispatch

Yük sifarişini qəbul edən, bazadan ən optimal yük maşınını seçən və müştərinin ünvanına yönləndirən Spring Boot layihəsi (modul monolit).

## İşə salmaq
Tələblər: Java 21, Maven 3.9+, Docker.

```bash
docker compose up -d db
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```
`dev` profili 8 demo maşın yükləyir. Swagger (yalnız `dev`): http://localhost:8080/swagger-ui.html, nümunə sorğular: `requests.http`.

Hamısını Docker-də (prod profili ilə): `cp .env.example .env`, `.env`-də `STAFF_ADMIN_PASSWORD` və `DB_PASSWORD` yazın, sonra `docker compose --profile app up --build`.

Testlər: `mvn verify`. İnteqrasiya testləri (`src/test/java/az/freight/it`) Docker-də PostGIS konteyneri qaldırır; Docker yoxdursa avtomatik atlanır. CI (GitHub Actions) hər push və PR-da testləri və Docker image-i yığır.

### Profillər

| Profil | Nə üçün | Fərq |
|---|---|---|
| `dev` | lokal iş | demo seed (V100), Swagger və metrics açıq, `admin@freight.local / Admin1234`, köhnə GPS mövqeyi də qəbul olunur |
| (profilsiz) | lokal, demo datasız | Swagger bağlı, super admin parolu mühit dəyişənindən |
| `prod` | server | bütün DB parametrləri məcburi mühit dəyişənidir, Swagger bağlı, yalnız `/actuator/health`, Flyway yalnız miqrasiyalar, `CORS_ORIGINS` məcburi |

### Mühit dəyişənləri (sirlər yalnız burada, heç vaxt `application*.yml`-də)

| Dəyişən | Məcburi | İzah |
|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | prod | PostgreSQL + PostGIS |
| `STAFF_ADMIN_EMAIL`, `STAFF_ADMIN_PASSWORD` | ilk işə salma | boş bazada ilk SUPER_ADMIN |
| `CORS_ORIGINS` | prod | 3 frontend tətbiqinin ünvanı, vergüllə |
| `TRUSTED_PROXIES` | nginx arxasında | `X-Forwarded-For`-a yalnız bu IP-lərdən inanılır (rate limit üçün real IP) |
| `MAIL_ENABLED`, `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM` | yox | müştəriyə e-poçt bildirişləri |
| `ASSISTANT_PROVIDER`, `ASSISTANT_API_KEY` | yox | müştəri köməkçisi |
| `SWAGGER_ENABLED` | yox | `true` = Swagger profildən asılı olmayaraq açılır |

GitHub-da sirləri **Settings → Secrets and variables → Actions**-da saxlayın. Sızmış parolu dəyişin (rotasiya edin) — git tarixçəsindən silmək kifayət deyil.

### Rate limit

Bir IP-dən: `/api/*/login` dəqiqədə 10, `/api/customer/register` saatda 5 (`rate-limit.*`). Aşanda `429` və `Retry-After` başlığı.
Sayğac yaddaşdadır (bir instans); bir neçə instans üçün Redis — `docs/roadmap.md`.

### Bildirişlər

Sifariş hadisələri (yeni sifariş, təyinat, yola çıxma, nasazlıq, əvəzedici, çatdırılma, ləğv) `notification` cədvəlinə yazılır və
SSE ilə canlı ötürülür: `GET /api/{staff|customer|driver}/notifications[/stream]`, `POST .../notifications/seen`.
`MAIL_ENABLED=true` olanda müştəriyə əsas mərhələlər e-poçtla da gedir. Oxunmuş bildirişlər 90 gün saxlanır.

### Avtopilot (avtomatik təyinat)

Dispetçer tətbiqinin başlığında **🤖 Avtopilot** açarı. Rejimlər:

| Rejim | Nə edir |
|---|---|
| **Söndürülüb** | hər şey əl ilə (default) |
| **Təklif** | hər gözləyən sifariş üçün maşın tövsiyə edir, dispetçer sifariş səhifəsində "Təsdiqlə" basır |
| **Avtomatik** | özü təyin edir; sürücü `confirm-minutes` ərzində "Qəbul et" basmasa və ya imtina etsə — növbəti maşın; `max-attempts` cəhddən sonra dispetçerə qaytarır |

Maşın seçimi "Avtomatik təyin et" düyməsi ilə eyni alqoritmdir (`DispatchService`). Avtopilot üstündən qaydalar əlavə edir:
yükləmə nöqtəsinə məsafə limiti, ADR və ağır yüklər dispetçerə, təcililər (ayara görə), aktiv olmayan müştəri, iş saatları,
yükləmədən N saat əvvəl təyin. Sifarişi **ləğv etmir**, müştəri təsdiqləmir, dispetçerin əl ilə qərarını dəyişmir.
Dispetçer avtopilotun təyinatını geri alsa, sifariş "əl ilə idarə"yə keçir. Yükləməyə 1 saat qalıb maşın yoxdursa və vaxt keçəndə dispetçerə bildiriş gedir.
Hər qərar səbəbi ilə `autopilot_decision`-a yazılır (sifariş səhifəsində "Qərarlar tarixçəsi", dashboard-da son 24 saat).

Rejimi və ayarları yalnız SUPER_ADMIN/ADMIN dəyişir. Ayarlar bazadadır (V108); `application.yml`-də yalnız `autopilot.zone` və `autopilot.tick-seconds`.
Tövsiyə: əvvəl 1–2 həftə **Təklif** rejimi; tövsiyələrin 90%-dən çoxu olduğu kimi qəbul olunursa — **Avtomatik**.

### Telefona push bildirişləri (Firebase)

Tətbiq bağlı, telefon kilidli olanda da bildiriş gəlsin deyə. Firebase söndürülübsə (`FIREBASE_ENABLED=false`, default) hər şey əvvəlki kimi işləyir.

1. https://console.firebase.google.com → **Add project** (Google Analytics lazım deyil).
2. **Project settings → General → Your apps → Web (`</>`)** — tətbiq əlavə edin (Hosting lazım deyil). Göstərilən `firebaseConfig`-dən:
   `apiKey` → `FIREBASE_WEB_API_KEY`, `projectId` → `FIREBASE_PROJECT_ID`, `messagingSenderId` → `FIREBASE_SENDER_ID`, `appId` → `FIREBASE_APP_ID`.
3. **Project settings → Cloud Messaging → Web Push certificates → Generate key pair** → açıq açar → `FIREBASE_VAPID_KEY`.
4. **Project settings → Service accounts → Generate new private key** → JSON faylı yüklənir.
   **Bu fayl tam girişdir: repoya, söhbətə, ekran şəklinə qoymayın.** Repodan kənarda saxlayın (Docker-də `./secrets/firebase.json`, gitignore-dadır)
   və yolunu verin: `FIREBASE_CREDENTIALS=C:\keys\firebase.json` (Windows) və ya `/run/secrets/firebase.json` (Docker).
5. `FIREBASE_ENABLED=true` və backend-i yenidən başladın. Logda `Firebase push qoşuldu` görünməlidir.
6. Tətbiqdə zəng ikonu → siyahının altında **Telefon bildirişləri → Aç** → brauzerin icazə sualına "Allow".

Veb konfiqurasiya (2–3-cü addım) gizli deyil — brauzerə onsuz da gedir; frontend onu `GET /api/{scope}/push/config`-dən alır, frontendə ayrıca `.env` lazım deyil.
Gizli olan yalnız 4-cü addımdakı JSON-dur.

Şərtlər:
- **HTTPS** (və ya kompüterdə `http://localhost`). `http://10.40.0.100` kimi ünvanda brauzer push-a icazə vermir.
- **Android Chrome**: HTTPS-də dərhal işləyir.
- **iPhone (iOS 16.4+)**: yalnız Safari → Paylaş → **Ana ekrana əlavə et** ilə quraşdırılmış saytda; tətbiq ana ekrandakı ikondan açılmalıdır.
- Tətbiq ekranda açıqdırsa push göstərilmir (orada bildiriş canlı axınla gəlir, təkrar olmur).

**Mobil tətbiq (Flutter, Android/iOS):** eyni Firebase layihəsi və eyni endpoint-lər, `platform: ANDROID|IOS` ilə. Mobilə notification + data gedir (tətbiq bağlı olsa da görünür). Flutter developer üçün tam kontrakt: [`docs/mobile-push.md`](docs/mobile-push.md).

Necə işləyir: `NotificationService` bildirişi bazaya yazır → SSE ilə açıq tətbiqlərə → `PushService` həmin alıcının cihaz tokenlərinə Firebase ilə göndərir
(dispetçerlərdə: aktiv SUPER_ADMIN/ADMIN/DISPATCHER-lərin hamısı). Etibarsız tokenlər avtomatik silinir, 60 gün yenilənməyənlər gecəlik təmizlənir.
Brauzerdə `public/push-sw.js` (service worker) bildirişi göstərir və klikdə sifarişi açır. Çıxışda cihaz tokeni silinir.

### Giriş (dev)

| Tətbiq | Giriş |
|---|---|
| Dispetçer (super admin) | `admin@freight.local` / `Admin1234` — yalnız `dev` profilində, ilk işə salmada avtomatik yaranır |
| Sürücü | `driver1@test.az` … / PİN `1234` (dev, hər maşına bir) |
| Müştəri | dispetçer tətbiqində **Müştərilər → Yeni müştəri** ilə yaradın |

Produksiyada super admin yalnız mühit dəyişənləri ilə yaranır: `STAFF_ADMIN_EMAIL`, `STAFF_ADMIN_PASSWORD`
(parolu heç vaxt `application.yml`-ə yazmayın). Frontend tətbiqlərinin ünvanları CORS üçün: `CORS_ORIGINS`.

### Windows-da PostGIS DLL xətası (lokal PostgreSQL)
```
ERROR: could not load library "C:/Program Files/PostgreSQL/17/lib/postgis-3.dll":
       The specified module could not be found.
```
Bu, PostGIS-in özünün deyil, asılılığının çatışmamasıdır: `postgis-3.dll` → `libgeos_c.dll` → `libwinpthread-1.dll`. PostGIS paketi `libwinpthread-1.dll`-i `bin\postgisgui\` qovluğuna qoyur, `bin\`-ə qoymur, ona görə `postgres.exe` onu tapa bilmir. Düzəliş (Administrator lazımdır, skript özü UAC açır):

```powershell
powershell -ExecutionPolicy Bypass -File scripts\fix-postgis-windows.ps1
# başqa versiya: ... -PgRoot 'C:\Program Files\PostgreSQL\16'
```

Skript DLL-i `bin\`-ə kopyalayır, servisi yenidən başladır; sonra `CREATE EXTENSION postgis` (Flyway `V1__init.sql`) işləyir.

Qeyd: quraşdırma zamanı sistem diskinə yer az olsa, PostGIS paketi natamam qurula bilər — bu halda Stack Builder ilə PostGIS-i yenidən quraşdırın. Alternativ: `docker compose up -d db` (lokal 5432 portu boş olmalıdır).

## Seçim necə işləyir
1. `TruckRepository.findNearestFree`: PostGIS ilə yükə uyğun tipli, tutumu kifayət edən boş maşınlardan təyinat nöqtəsinə ən yaxın `dispatch.candidate-limit` qədərini seçir.
2. `filter/TruckFilter` bean-ləri: sərt şərtlər (indi GPS yaşı). Yeni qayda üçün yeni `@Component`.
3. `client/RouteClient`: marşrut məsafəsi və vaxtı. `routing.provider=haversine` (defolt, təxmini) və ya `osrm` (real yol).
4. `ScoringService`: xal (aşağı = yaxşı). Normal rejimdə xərc + tutum itkisi, təcilidə gəliş vaxtı. Çəkilər `application.yml`-dədir.
5. `assign`: sətir kilidi ilə maşın `BUSY` olur, `assignment` səbəblə yazılır, `TruckAssignedEvent` yayımlanır.

## Paket strukturu (16gusta-admin-backend ilə eyni laylı üslub)
```
az.freight
├── FreightApplication
├── config/             DispatchProperties, RoutingProperties (@ConfigurationProperties)
├── controller/         TruckController, OrderController, DispatchController
├── service/            TruckService, OrderService, DispatchService, ScoringService, NotificationService
├── repository/         TruckRepository (PostGIS sorğusu), OrderRepository, AssignmentRepository
├── entity/             Truck, Order, Assignment
├── enums/              TruckType, TruckStatus, OrderStatus, CargoType
├── dto/                ApiResponse, TruckDto, OrderDto, AssignmentDto, AssignRequest, PositionUpdateDto, Candidate, RouteInfo
├── mapper/             TruckMapper, OrderMapper, AssignmentMapper (əllə yazılmış @Component)
├── client/             RouteClient, HaversineRouteClient, OsrmRouteClient
├── filter/             TruckFilter, PositionFreshnessFilter (sərt şərtlər)
├── event/              TruckAssignedEvent
├── exception/          ResourceNotFoundException, ApiException
├── exceptionHandler/   GlobalExceptionHandler (hamısı ApiResponse qaytarır)
├── factory/            PageRequestFactory (page/size/sort icazə siyahısı ilə)
└── util/               GeoUtils
```
Test paketləri də eyni qaydadadır: `serviceTest/`, `utilTest/`.

## API (gusta ilə eyni cavab formatı)
Bütün cavablar `ApiResponse` ilə gəlir: `{ "success": true, "message": "...", "data": ..., "page", "size", "total" }`.
Xəta: `{ "success": false, "message": "..." }`.

| Method | Path | Təsvir |
|--------|------|--------|
| GET | `/api/truck?status=&page=0&size=50&sort=id` | Maşın siyahısı (səhifələnmiş) |
| GET | `/api/truck/{id}` | Bir maşın |
| POST | `/api/truck` | Yeni maşın |
| PUT | `/api/truck/{id}/position` | GPS yeniləməsi |
| GET | `/api/order?page=0&size=50&sort=createdAt,desc` | Sifariş siyahısı |
| GET | `/api/order/{id}` | Bir sifariş |
| POST | `/api/order` | Yeni sifariş |
| POST | `/api/order/{id}/dispatch` | Namizəd maşınlar (heç nə dəyişmir) |
| POST | `/api/order/{id}/assign` | Təyinat (body boş = avtomatik, `{"truckId": 3}` = operator seçimi; "kim etdi" sessiyadan yazılır) |

Əvvəlki `/api/v1/trucks` və `/api/v1/orders` yolları `/api/truck` və `/api/order` ilə əvəz olunub.

## Növbəti addımlar

Böyük modulların planı (parol bərpası, sənəd yükləmə, GPS tarixçəsi, maliyyə, arxivləşdirmə, geokodlama, OSRM Table API,
Spring Security/Keycloak, loglar və metriklər, Redis): [`docs/roadmap.md`](docs/roadmap.md).

## Sürücü portalı və texniki problem axını

**Giriş:** `POST /api/driver/login` (e-poçt + PİN) → token. Sonrakı sorğular `X-Driver-Token` başlığı ilə gedir
(`/api/driver/**`). Token bazada yalnız SHA-256 hash kimi saxlanır, 5 uğursuz cəhddən sonra hesab 5 dəqiqə bloklanır.
Sürücünü dispetçer yaradır: `POST /api/drivers` (PİN-i sıfırlamaq: `PUT /api/drivers/{id}/pin`).
`dev` profilində hər maşına test sürücü yaranır (`driver1@test.az`, `driver2@test.az`, ... / PİN `1234`).

**Sürücü əməliyyatları:** `GET /api/driver/orders`, `/orders/available`, `POST /orders/{id}/accept | start | deliver | release | breakdown | pickup`,
`POST /api/driver/truck/repaired`.

**Texniki problem (breakdown):**
1. Sürücü `breakdown` bildirir → maşın `MAINTENANCE`, sifariş `BREAKDOWN`, nasazlıq (`incident`) yaranır.
2. Sistem nasazlıq nöqtəsinə ən yaxın BOŞ və uyğun maşını seçir (PostGIS KNN, `FOR UPDATE SKIP LOCKED`, xal = nasazlıq nöqtəsinə çatma vaxtı).
   Təyinat `REPLACEMENT` növündədir: maşın əvvəl nasazlıq nöqtəsinə, sonra təyinata gedir.
3. Boş maşın yoxdursa nasazlıq `AWAITING_TRUCK` qalır, planlaşdırıcı hər `dispatch.replacement-retry-seconds` (30) saniyədə yenidən axtarır.
   Dispetçer `POST /api/incident/{id}/assign` ilə əllə də seçə bilər.
4. Əvəzedici sürücü yükü götürəndə `pickup` edir → nasazlıq `CLOSED`, sonra adi qaydada `start` / `deliver`.
5. Əvəzedici maşın da nasaz olsa, yük hələ götürülməyibsə axtarış ilk nasazlıq nöqtəsindən davam edir.

Sifariş tarixçəsi serverdə saxlanır: `GET /api/order/{id}/events`. Miqrasiya: `V101__driver_portal.sql`.

> Qeyd: bu mühitdə Maven repozitoriyalarına çıxış olmadığına görə Java kodu kompilyasiya/test edilməyib.
> SQL miqrasiyası və KNN sorğusu real PostGIS-də yoxlanıb. İlk işə salanda `mvn clean verify` edin.

## Sifarişin tam məlumatı (V102)

Sifariş indi real logistika məlumatını saxlayır: sifarişçi (VÖEN, əlaqə), **yükləmə nöqtəsi** (ünvan, koordinat, kontakt, vaxt pəncərəsi),
çatdırılma (ünvan, qəbul edən şəxs, deadline), yük (təsvir, həcm, qablaşdırma, dəyər, ADR/UN nömrəsi, temperatur, kövrək/yığılmaz),
xidmətlər (yükləmə/boşaltma köməyi, sığorta, sürücü üçün qeydlər), ödəniş (qiymət, valyuta, üsul, kim ödəyir, qaimə) və
sifariş nömrəsi (`166-2026-00005`). Köhnə sifarişlər qorunur (yeni sütunlar boş ola bilər, nömrələri avtomatik verilir).

Dispetç məntiqi: yükləmə nöqtəsi verilibsə ən yaxın boş maşın **yükləmə nöqtəsinə** görə seçilir, məsafə və xərc
maşın → yükləmə → çatdırılma üzrə hesablanır. Yükləmə nöqtəsi yoxdursa köhnə qayda (birbaşa çatdırılma ünvanı) işləyir.
Yükləməyə gedərkən maşın nasaz olsa, əvəzedici maşın yükləmə nöqtəsinə çağırılır.
Backend yoxlamaları: koordinatlar cüt olmalıdır, vaxt pəncərələri ardıcıl olmalıdır, ADR üçün UN nömrəsi və dondurulmuş qida üçün temperatur məcburidir.

## Reyestr: maşın pasportu, sürücü və müştəri qeydiyyatı (V103)

**Maşın** (`/api/truck`, `PUT /api/truck/{id}`): tip (tentli, soyuducu, sistern, konteyner, platforma, furqon, özüboşaldan),
yükgötürmə (ton), marka/model/il, VIN, kuzov ölçüləri və həcm (m³), ox sayı, yanacaq, mülkiyyət, hidravlik rampa,
ADR, temperatur diapazonu, GPS cihaz, sığorta və texniki baxış bitmə tarixi, son servis, yürüş.

**Dispetç süzgəcləri** (sərt qaydalar): tutum, tip, `DocumentsValidFilter` (müddəti bitmiş sığorta/baxış),
`CargoRequirementsFilter` (ADR, həcm, temperatur), `DriverReadyFilter` (aktiv sürücü, etibarlı vəsiqə və tibbi arayış,
ADR yükü üçün ADR sürücü). Sürücü şərtini söndürmək üçün: `dispatch.require-driver: false`.

**Sürücü** (`/api/drivers`): FİN, doğum tarixi, vəsiqə nömrəsi/kateqoriyaları/bitmə tarixi (yük üçün C, CE, C1 və ya D),
təcrübə, tibbi arayış, ADR, təcili əlaqə, maşın bağlantısı. Yaş ≥ 21.

**Müştəri**: 
- Portal (`/api/customer/**`, `X-Customer-Token`): `register` (status PENDING, e-poçt məcburi), `login` (e-poçt + parol), `me`, `orders`, `orders/{id}/cancel`.
  Sifariş yalnız ACTIVE müştəri verə bilər; ləğv yalnız maşın təyin olunmamış (CREATED) sifarişdə.
- Dispetçer (`/api/customers`): siyahı (status filtri), təsdiq/blok, müqavilə, ödəniş müddəti, kredit limiti, parol sıfırlama.
- Sifariş `customerId` ilə müştəriyə bağlanır.

## Müştəri köməkçisi (Claude)

Müştəri portalındakı "Köməkçi" tabı: müştəri sifarişi sərbəst mətnlə yazır, köməkçi çatışmayan sahələri soruşur,
xülasəni təsdiqlədəndən sonra `create_order` aləti ilə sifarişi sistemə göndərir. Həmçinin sifariş statusunu deyir və
maşın təyin olunmamış sifarişi ləğv edir. Alətlər yalnız daxil olmuş müştərinin adından, adi servislərlə (eyni yoxlamalar) işləyir.

İşə salmaq: Claude üçün `ANTHROPIC_API_KEY`; DeepSeek üçün `ASSISTANT_PROVIDER=deepseek` və `DEEPSEEK_API_KEY`
(açarı koda yazmayın). Model: `ASSISTANT_MODEL` (default `claude-sonnet-5-5` / `deepseek-chat`). Endpoint: `POST /api/customer/assistant`, dəqiqədə ən çox 12 mesaj.
Dəstəklənən şəhərlər `AssistantService.CITIES`-dədir; ünvan şəhər mərkəzinə bağlanır, dəqiq koordinatı dispetçer dəqiqləşdirir.

## İşçilər, rollar və saytın məzmunu (V105)

Dispetçer tətbiqi (`/api/**`, driver/customer portalları xaric) `X-Staff-Token` ilə qorunur — `POST /api/staff/login` (e-poçt + parol).

| Rol | Nə edə bilər |
|---|---|
| SUPER_ADMIN | hər şey + bütün istifadəçiləri (adminlər daxil) idarə edir |
| ADMIN | hər şey + dispetçer və redaktorları idarə edir |
| DISPATCHER | sifariş, maşın, sürücü, müştəri, nasazlıq |
| EDITOR | yalnız müştəri saytının məzmunu (`PUT /api/site`) |

Saytın məzmunu `GET /api/site` ilə girişsiz oxunur (müştəri tətbiqinin ana səhifəsi). Ətraflı: `docs/frontend-contract.md`.

## Analitika üçün demo data

Dev bazasına ~12 000 realist sifariş, 40 maşın, 45 sürücü, 150 müştəri, nasazlıqlar və tam hadisə tarixçəsi əlavə edir:
`scripts/analytics/demo-data.sql` (silmək: `demo-data-cleanup.sql`). Datanın içindəki qanunauyğunluqlar və başlanğıc sorğular:
[`docs/analytics-demo-data.md`](docs/analytics-demo-data.md). Produksiya bazasında işlətməyin.

## Frontend kontraktı

Bütün endpoint-lər, DTO sahələri, status keçidləri, xəta kodları və başlıqlar: [`docs/frontend-contract.md`](docs/frontend-contract.md).

Frontend çağırışlarının backend-də olduğunu yoxlamaq:

```bash
node scripts/check-contract.mjs ../freight-dispatch-frontend
```
