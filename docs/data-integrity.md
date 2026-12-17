# Məlumat bütövlüyü: eyni anda edilən əməliyyatlar

| Proses | Qorunma |
|---|---|
| Maşın təyini (dispetçer, avtopilot, sürücü, ötürmə) | DB kilidi (`FOR UPDATE`), id sırası ilə |
| Nasazlıqda əvəz maşın | `FOR UPDATE SKIP LOCKED` |
| Sifariş statusu | sifariş + maşın kilidi |
| Maşın, sürücü, müştəri, işçi redaktəsi | `@Version` (optimistic locking) — 409 |
| Sifariş yaradılması (iki dəfə basmaq, təkrar sorğu) | `Idempotency-Key` |
| Uğursuz giriş sayğacı | bazada atomik `UPDATE … + 1` |
| Avtopilot, planlı işlər | ShedLock |
| Unikal dəyərlər (e-poçt, telefon, nömrə, VIN, FİN) | unikal indeks — 409 |
| Kim nəyi dəyişdi | `audit_log` (Tarixçə səhifəsi, yalnız admin) |

## Klientlər üçün (veb və mobil)

### Redaktə: `version`
`GET` cavabında (`/api/truck/{id}`, `/api/drivers`, `/api/customers/{id}`, `/api/staff/users`, `/api/customer/me`)
`version` gəlir. `PUT`-da onu geri göndərin. Bu arada başqası dəyişibsə:
```
409 {"success":false,"message":"Bu məlumat başqası tərəfindən dəyişdirilib. Səhifəni yeniləyin və yenidən cəhd edin"}
```
`version` göndərilməsə yoxlama atlanır (köhnə klientlər işləyir). GPS və maşın statusu versiyanı artırmır.

### Sifariş: `Idempotency-Key`
`POST /api/customer/orders` və `POST /api/order` — başlıq istəyə bağlıdır, amma tövsiyə olunur:
```
Idempotency-Key: 3f1c2a9e-…   (8–100 simvol: hərf, rəqəm, . _ : -)
```
Forma açılanda bir dəfə yaradın (UUID), həmin formadan bütün təkrar cəhdlərdə eynisini göndərin. Eyni açarla ikinci
sorğu yeni sifariş yaratmır — birinci sifariş qaytarılır (200). Açar 24 saat saxlanır.

### Sürücü GPS: `POST /api/driver/position`
- `lat` və `lon` məcburidir (yoxdursa 400).
- Maşın başına saniyədə 1 yeniləmə; artığı sakitcə atılır (cavab yenə 200).
- Sürücünün əvvəlki nöqtəsindən 200 km/saatdan sürətli və 1 km-dən uzaq sıçrayış rədd olunur (cavab 200, mövqe
  dəyişmir, admin Tarixçədə görür). Eyni yeni yer 10 dəqiqədə 3 dəfə gəlsə qəbul olunur.

## Audit jurnalı
`GET /api/audit?entityType=&entityId=&actor=&action=&from=&to=&page=&size=` — yalnız ADMIN/SUPER_ADMIN.
Yazılır: maşın, sürücü, müştəri, işçi, sayt məzmunu (avtomatik, Hibernate hadisələri), avtopilot ayarları,
GPS rəddləri. Yazılmır: GPS koordinatları, versiya, giriş sayğacları. Parol/PİN/2FA açarı — yalnız "dəyişdi".
Saxlanma: `AUDIT_KEEP_DAYS` (365).
