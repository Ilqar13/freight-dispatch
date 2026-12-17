# Təhlükəsizlik (Spring Security)

Kod: `src/main/java/az/freight/security/`. API müqaviləsi dəyişməyib: eyni başlıqlar, eyni tokenlər, eyni
`{success, message, data}` formatı. Mobil və veb tətbiqlərdə heç nə dəyişmək lazım deyil.

## Arxitektura

Hər istifadəçi dünyası (realm) üçün ayrıca `SecurityFilterChain`:

| Sıra | Ünvan | Başlıq | Səlahiyyət | Açıq ünvanlar |
|---|---|---|---|---|
| 1 | `/actuator/**` | `Authorization: Bearer METRICS_TOKEN` | `ROLE_METRICS` | `health`, `info` |
| 2 | `/api/customer/**` | `X-Customer-Token` | `ROLE_CUSTOMER` | `POST login`, `register`, `password/forgot`, `password/reset` |
| 3 | `/api/driver/**` | `X-Driver-Token` | `ROLE_DRIVER` | `POST login` |
| 4 | `/api/**` | `X-Staff-Token` | rol iyerarxiyası (aşağıda) | `POST /api/staff/login`, `GET /api/site` |
| 5 | qalan hər şey | — | **bağlı** (deny by default) | `/error`, Swagger (yalnız dev) |

Bir realmın tokeni digərində keçmir: müştəri tokeni dispetçer API-sində, işçi tokeni sürücü portalında 401 alır.

### Rol iyerarxiyası (dispetçer tətbiqi)

```
SUPER_ADMIN > ADMIN > DISPATCHER > STAFF
                    > EDITOR     > STAFF
```

| Ünvan | Tələb | Kimlər |
|---|---|---|
| `/api/staff/me`, `/logout`, `/password`, `/2fa/**` | `STAFF` | hamı |
| `/api/staff/users/**` | `ADMIN` | ADMIN, SUPER_ADMIN (kimi idarə edə biləcəyini `StaffService` əlavə yoxlayır) |
| `PUT /api/site` | `EDITOR` | EDITOR, ADMIN, SUPER_ADMIN |
| qalan `/api/**` | `DISPATCHER` | DISPATCHER, ADMIN, SUPER_ADMIN |

İki qat: URL qaydaları (`SecurityConfig`) + controller-lərdə `@PreAuthorize` (biri səhvən dəyişsə, digəri saxlayır).

### Token: niyə JWT deyil

Tokenlər opaque-dir (256 bit təsadüfi), bazada yalnız SHA-256 hash saxlanır. Logout, parol dəyişikliyi, 2FA
sıfırlaması və hesabın bloklanması tokeni **dərhal** ləğv edir. JWT-də oğurlanan token müddəti bitənə qədər işləyir
və ləğv üçün onsuz da "qara siyahı" cədvəli lazım olur. Yoxlama `*AuthService.authenticate` → Spring
`AuthenticationProvider` → `SecurityContext`; controller-lər hesabı `@AuthenticationPrincipal` ilə alır.

## Xətalar

| Hal | Status | Cavab |
|---|---|---|
| Token yoxdur | 401 | `{"success":false,"message":"Giriş tələb olunur"}` |
| Token etibarsız / vaxtı bitib / hesab bloklanıb | 401 | mesaj səbəbi deyir |
| Rol çatmır | 403 | `{"success":false,"message":"Bu bölməyə icazəniz yoxdur"}` |
| SSE (`/stream`) | 401/403 | gövdəsiz (EventSource JSON oxumur) |

Açıq ünvanlara köhnə token göndərilsə, nəzərə alınmır (giriş səhifəsi köhnə tokenlə də işləyir).

## Başlıqlar və digər

- `STATELESS`: sessiya, cookie yoxdur → CSRF qorunması lazım deyil (söndürülüb).
- CORS: yalnız `app.cors.allowed-origins` (`CORS_ALLOWED_ORIGINS`), yalnız lazım olan başlıqlar.
- Cavab başlıqları: `Strict-Transport-Security`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`,
  `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`, `Referrer-Policy: no-referrer`,
  `Permissions-Policy`, `Cache-Control: no-store`.
- Parol/PIN: BCrypt. Giriş cəhdləri: hesab kilidi (`LoginSupport`) + IP limiti (`RateLimitInterceptor`).
- Dispetçer: TOTP 2FA (`StaffTwoFactorService`).

## Audit və monitorinq

`security.audit` logger-i: `AUTH_FAILED realm=… METHOD path ip=… reason=…` və
`ACCESS_DENIED realm=… user=… path`. Token və parol heç vaxt yazılmır.

Prometheus: `freight_security_events_total{type="auth_failed|access_denied", realm="STAFF|CUSTOMER|DRIVER"}`.
Qrafana xəbərdarlığı nümunəsi: `increase(freight_security_events_total{type="auth_failed"}[5m]) > 50`.

## Testlər

- `security/SecurityUnitTest` — iyerarxiya köhnə qaydalarla eynidir, provider tokeni silir, realm qarışmır.
- `it/SecurityIntegrationTest` — 401/403 JSON, realm izolyasiyası, iyerarxiya, logout ləğvi, başlıqlar, CORS, SSE,
  deny by default.
- `it/StaffAuthIntegrationTest`, `CustomerFlowIntegrationTest` — köhnə davranış dəyişməyib.
