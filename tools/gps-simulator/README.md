# GPS simulyatoru (demo maşınlar)

Demo sürücüləri kimi API-yə daxil olur və real sürücü tətbiqi kimi davranır: maşınlar xəritədə real yollarla
(OSRM) hərəkət edir, sifarişləri icra edir, statusları dəyişir. Dispetçer tətbiqində hər şey canlı görünür.

| Vəziyyət | Maşın nə edir |
|---|---|
| Reys təyin olunub (TRUCK_ASSIGNED) | avtopilotun reysini qəbul edir → yükləmə yerinə gedir → 20 san "yüklənir" → **Yola çıxdım** |
| Yoldadır (IN_TRANSIT) | çatdırılma yerinə gedir → 20 san "boşaldılır" → **Çatdırdım** |
| Nasaz maşının yükü (rescue) | nasazlıq nöqtəsinə gedir → **Yükü götürdüm** |
| Reys yoxdur | evinin ətrafında (4 km) gəzir, arada dayanır; `--auto-accept` ilə hovuzdan yük götürür |

Asılılıq yoxdur: **Node 18+** kifayətdir (`node --version`).

## 1. Demo sürücüləri hazırlamaq (bir dəfə)

Simulyatorun sürücü PİN-lərini bilməsi lazımdır. Bunu iki yolla edə bilərsiniz:

**a) Avtomatik** — yalnız e-poçtu verilmiş hissəni ehtiva edən sürücülərin PİN-i dəyişir (real sürücülərə toxunmur):
```bash
node gps-simulator.mjs --setup --match @demo.az --pin 246810 --api https://app.51-20-59-167.sslip.io/api
```
Admin e-poçtu və parolu soruşulur (2FA açıqdırsa kod da), siyahı göstərilir, `yes` yazanda PİN-lər dəyişir və
`drivers.json` yaradılır.

**b) Əl ilə** — `drivers.example.json`-u `drivers.json` adı ilə kopyalayın və sürücülərin e-poçt + PİN-ini yazın.

> `drivers.json`-da PİN-lər var: git-ə əlavə etməyin (`.gitignore`-da var). Yalnız demo hesablar üçün istifadə edin.

## 2. İşə salmaq

```bash
node gps-simulator.mjs --api https://app.51-20-59-167.sslip.io/api
# lokal:
node gps-simulator.mjs --api http://localhost:8080/api
```
Dayandırmaq: **Ctrl+C**. Sonra dispetçer tətbiqində sifariş yaradın və maşın təyin edin (və ya avtopilotu yandırın) —
maşının yükləmə yerinə getdiyini, yola çıxdığını və çatdırdığını izləyin.

## Seçimlər

| Seçim | Standart | Mənası |
|---|---|---|
| `--kmh` | 150 | Sürət. Serverin GPS limitindən (GPS_MAX_SPEED_KMH, 200) aşağı olmalıdır |
| `--tick` | 5 | Neçə saniyədən bir mövqe göndərilir (server maşın başına saniyədə 1 qəbul edir) |
| `--dwell` | 20 | Yükləmə/boşaltma, saniyə |
| `--radius` | 4 | Boş maşın evinin ətrafında neçə km-də gəzir |
| `--auto-accept` | yox | Boş maşın hovuzdakı ən yaxın uyğun yükü özü götürür (tam avtomatik demo) |
| `--no-status` | yox | Yalnız hərəkət; statusları dəyişmir |
| `--no-wander` | yox | Boş maşınlar yerində dayanır |
| `--osrm` | router.project-osrm.org | Öz OSRM serveriniz varsa |

## Sürətli demo

150 km/saatla Bakı → Gəncə ~2.5 saatdır. Təqdimat üçün sürəti artırmaq istəyirsinizsə, **yalnız demo serverində**
`.env`-də `GPS_MAX_SPEED_KMH=2000` qoyun, backend-i yenidən başladın və `--kmh 1500` işlədin
(Bakı → Gəncə ~15 dəqiqə). Real istifadədə bu limiti qaldırmayın — saxta GPS-ə qarşı qorumadır.

## Qeydlər

- İctimai OSRM serveri (router.project-osrm.org) yalnız yüngül istifadə üçündür: simulyator saniyədə bir marşrut
  sorğusu göndərir. Cavab gəlməsə, düz xəttlə davam edir.
- Giriş limiti (IP-dən dəqiqədə 10) səbəbindən maşınlar 6-7 saniyə arayla qoşulur.
- Hər hərəkət real API-dən keçir: GPS yoxlaması, hüquqlar, audit jurnalı, bildirişlər — hamısı real işləyir.

## Demo sifarişləri yaratmaq

```bash
node create-orders.mjs --count 25 --api http://localhost:8080/api
```
Admin e-poçtu və parolu soruşulur (2FA açıqdırsa kod da). Yük növü və tonaj sistemdəki maşınlara uyğun seçilir ki,
hər sifariş təyin oluna bilsin. Təxminən 60%-i Bakı ətrafında qısa reyslərdir (`--local 0.6`), qalanı şəhərlərarası.
Müştəri adları uydurmadır, qeyddə "Demo sifariş" yazılır. Sonra dispetçerdə maşın təyin edin və ya avtopilotu
yandırın — simulyator onları icra edəcək.
