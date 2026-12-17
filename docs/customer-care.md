# Canlı dəstək, rəylər, izləmə, təhvil sübutu

Bütün fayllar (şəkil, video, səs, imza) diskdə saxlanılır: `media.dir` (`MEDIA_DIR`, standart `uploads/media`).
Docker-də `media` volume-u. Faylın növü adına görə yox, ilk baytlarına görə yoxlanılır (HTML/SVG şəkil kimi yüklənə bilməz).
Fayllar tokenlə qorunur: brauzer `<img src>` yox, sorğu ilə endirir.

| Növ | Formatlar | Ən çox |
|---|---|---|
| Şəkil | JPEG, PNG, WebP (brauzer əvvəlcə kiçildir) | 8 MB |
| İmza | PNG, JPEG, WebP | 2 MB |
| Video | MP4, MOV, WebM, 3GP | 50 MB |
| Səs | WAV (16-bit PCM), WebM, Ogg, M4A | 6 MB |

## Canlı dəstək

Köməkçi problemi həll edə bilmədikdə `live_support` alətini çağırır: cavabda `support` təklifi gəlir
(`{topic, stage, orderId, orderNo, summary, ask}`), müştəri "Canlı dəstəyə qoşul" düyməsini basanda müraciət yaranır.

* Mövzu: `PRICE`, `DELIVERY`, `DAMAGE`; zərərdə mərhələ: `LOADING`, `TRANSPORT`, `UNLOADING`, `EVACUATION`.
* Müştərinin eyni anda bir açıq müraciəti, operatorun bir aktiv söhbəti olur (bazada unikal indeks).
* Operator: admin işçini "Operatorlar" pəncərəsində işarələyir. Tətbiq hər 20 saniyə `POST /api/support/presence` göndərir;
  90 saniyə siqnal yoxdursa oflayn sayılır. "Boşam / Fasilə" — `PUT /api/support/availability`.
* Paylama: müraciət boş operatora (bir neçəsi boşdursa təsadüfi) düşür, yoxdursa növbədə gözləyir və dispetçerlərə bildiriş gedir.
* Avtomatik işlər (hər 15 s, `SupportScheduler`, ShedLock ilə bir instansda):
  * operator `SUPPORT_REPLY_TIMEOUT` (3 dəq) ərzində yazmasa — fasiləyə keçir, müraciət növbəyə qayıdır;
  * operator son yazıb, müştəri `SUPPORT_IDLE_CLOSE` (10 dəq) susursa — söhbət bağlanır ("Müştəri gözləsin" işarəsi bunu dayandırır).
* Müştəri söhbətdə deyilsə (son 30 s aktiv olmayıb), operatorun ilk oxunmamış cavabı bildiriş + push olur.
* Səs mesajı: müddət və dalğa forması serverdə WAV-dan hesablanır; STT qoşuludursa mətnə çevrilir (`transcriptStatus`:
  `PENDING → DONE | EMPTY | FAILED`, qoşulmayıbsa `OFF`).
* Qiymət müraciəti bağlananda (operator qiyməti söhbətdə özü dəyişməyibsə) yazışma AI ilə yoxlanılır:
  əminlik ≥ 0.85 — qiymət yazılır (`APPLIED`, "Səhvdir, geri qaytar" ilə `REVERT`), az əminlik və ya AI qoşulmayıbsa —
  `REVIEW` (operator təsdiqləyir: `APPROVE` / `DISMISS`), razılaşma yoxdursa — `DISMISSED`.

Müştəri: `POST /api/customer/support`, `GET /current`, `GET|POST /{id}`, `/{id}/seen|messages|images|videos|voices|close`,
`GET /{id}/images|videos|voices/{mediaId}`.
İşçi: `GET /api/support?closed=&page=&size=`, `/summary`, `/operators`, `PUT /operators/{staffId}` (admin),
`GET /{id}`, `POST /{id}/seen|accept[?takeover=true]|messages|images|videos|voices|close|price-decision`, `PUT /{id}/auto-close|price`,
`POST /presence`, `POST /presence/leave`, `PUT /availability`.

## Rəylər

`PUT /api/customer/orders/{id}/rating {stars 1-5, comment}` — yalnız çatdırılmış öz sifarişinə; dəyişmək olar.
Rəy çatdıran sürücüyə bağlanır. 2 və aşağı ulduz — dispetçerlərə `RATING` bildirişi. Müştərinin "Çatdırıldı"
bildirişində `rating` sahəsi gəlir (ulduzları yenidən göstərmək üçün).
Dispetçer: `GET /api/order/{id}/rating`, `GET /api/ratings?maxStars=&driverId=&page=&size=`, `GET /api/ratings/summary`
(`count, average, stars[5], drivers[{driverId, name, average, count, low}]`).

## Sifarişi izləmə

`GET /api/customer/orders/{id}/tracking` → `{visible, target: PICKUP|DEST|null, etaAt, km, updatedAt, stale, lat, lon}`.
Yalnız öz aktiv sifarişinin maşınının yeri; nömrə, sürücü, digər maşınlar verilmir. GPS 15 dəqiqədən köhnədirsə `stale`,
çatma vaxtı göstərilmir. Məsafə: düz xətt × `routing.road-factor`, sürət `routing.average-speed-kmh`.

## Təhvil sübutu

Sürücü: `POST /api/driver/orders/{id}/proof/photos` (multipart `stage`=`LOADING|UNLOADING`, `image`), `DELETE .../photos/{pid}`,
`POST .../proof/signature` (`receiverName`, `image` və ya `refusalReason`, `remark`). Şəklə maşının o anki GPS yeri yazılır.
Baxmaq: sürücü `/api/driver/orders/{id}/proof`, müştəri `/api/customer/orders/{id}/proof`, dispetçer `/api/order/{id}/proof`
(+ `/photos/{pid}`, `/signature` fayl kimi).
`PROOF_REQUIRED=true` olanda sürücü yükləmə şəklisiz yola çıxa, boşaltma şəkli və imzasız "çatdırdım" deyə bilməz
(standart `false`: GPS simulyatoru şəkil çəkmir).
