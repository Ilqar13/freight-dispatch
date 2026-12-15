# Xəritə və məhəllə səviyyəsində ünvanlar

Şəhərdaxili daşıma üçün ünvan şəhər mərkəzi yox, məhəllə, küçə və ya xəritədəki nöqtə ilə verilir.

## Dəqiqlik pillələri

| Pillə | Mənbə | Nə vaxt |
|---|---|---|
| `ADDRESS` | OSM Nominatim (küçə/bina) və ya xəritədə seçilmiş nöqtə | ən dəqiq |
| `AREA` | `geo/areas.json` (metro, rayon, qəsəbə, obyekt) və ya OSM-də tapılan məhəllə | məhəllə mərkəzi |
| `CITY` | şəhər mərkəzi | heç nə tapılmayanda |

Metro stansiyalarının koordinatları dəqiqdir. Rayon və qəsəbə nöqtələri təxminidir (`approx: true`), məhəllənin mərkəzini göstərir.
Bakıdan başqa şəhərlərin məhəllələri siyahıda yalnız adla verilib; koordinat OSM-dən götürülür.

## API

| Endpoint | Rol |
|---|---|
| `GET /api/geo/search?q=&city=` | DISPATCHER |
| `GET /api/geo/reverse?lat=&lon=` | DISPATCHER |
| `GET /api/geo/areas?city=` | DISPATCHER |
| `GET /api/customer/geo/...` | CUSTOMER (eyni üç endpoint) |

- Hər istifadəçiyə dəqiqədə 60 sorğu düşür, artıq olanda 429 qaytarılır.
- Cavab `GeoPlace` formasındadır: `label, address, lat, lon, city, area, precision, source`.

## OpenStreetMap Nominatim

- Pulsuzdur, amma qaydası saniyədə ən çox 1 sorğudur. Server sorğuları növbə ilə göndərir; gözləmə 3 saniyədən uzun olacaqsa OSM-ə getmir və yalnız məhəllə siyahısı ilə cavab verir.
- Nəticələr 7 gün keşdə saxlanır, tapılmayanlar 10 dəqiqə.
- `GEO_CONTACT_EMAIL` dəyişəni User-Agent-ə əlavə olunur. OSM qaydası bunu istəyir.
- Çox istifadə olunanda öz Nominatim serverinizi qurub `GEO_NOMINATIM_URL` ilə göstərin.
- `GEO_NOMINATIM_ENABLED=false` olanda internetə çıxılmır, yalnız `areas.json` işləyir. Testlərdə belədir.

## Frontend

- `LocationPicker` ünvanı bir neçə yolla seçdirir: şəhər → məhəllə siyahısı, ünvan axtarışı, xəritəyə klik, markeri sürüşdürmək, "Mənim yerim". Seçimdən sonra dəqiqlik nişanı göstərilir.
- Dispetçer panelində `/map` "Xəritə" səhifəsi var. Maşınlar statusa görə rənglənir, GPS-i 15 dəqiqədən köhnə olan nöqtələr solğun görünür. Səhifə TRUCK/ASSIGNMENT hadisələrində yenilənir.
- Sifariş detallarında A→B xəritəsi göstərilir; müştəri portalında bu xəritə "Xəritədə göstər" düyməsi ilə açılır.
- Plitələr standart olaraq OSM-dəndir. Başqa provayder üçün `VITE_MAP_TILES` və `VITE_MAP_ATTRIBUTION` dəyişənlərini verin. Çox trafik olanda OSM-in pulsuz plitə serverinə güvənməyin.

## Asistent

`create_order` və `check_fleet` alətləri `pickup_area` / `dest_area` sahələrini qəbul edir. Eyni şəhər daxilində sifariş qəbul olunur. Ünvan yalnız məhəllə və ya şəhər səviyyəsində tapılıbsa, müştəriyə bunu deyirik və qeyd əlavə edirik: dəqiq ünvanı sürücü və ya dispetçer zəngdə dəqiqləşdirəcək.
