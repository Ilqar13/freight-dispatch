# Qiymət, endirim və ödəniş

## Qiymət

Server hər müştəri sifarişi üçün təxmini qiymət hesablayır (`pricing.*`, `application.yml`):

```
reys = sabit haqq + km × yük növünün tarifi        (km = düz xətt × 1.3)
     + ton × km × 0.03
     ≥ minimum (50 AZN)
     × (1 + ADR 25% + kövrək 10% + təcili 20%)
     + köməkçi (25 AZN/tərəf) + sığorta (dəyərin 0.5%-i)
```

- Müştəriyə ±10% aralıq deyilir.
- `pricing.auto-price=true` olanda sifarişin yekun qiyməti (`price`) avtomatik yazılır: təxmini qiymət, endirim çıxılmış.
  Dispetçer bu qiyməti dəyişə bilər: `PUT /api/order/{id}/price`.
- Müştəri qiyməti özü yaza bilmir. Portaldan və ya API-dən göndərilən `price` nəzərə alınmır.
- Dispetçerin yaratdığı sifarişdə qiyməti dispetçer qoyur. Təxmini qiymət (`estimatedPrice`) yalnız məlumat üçün yazılır.

## Endirim (müştərinin tarixçəsinə görə)

| Qayda | Endirim |
|---|---|
| İlk sifariş | 5% |
| Son 12 ayda 3+ / 10+ / 25+ / 50+ çatdırılmış sifariş | 3% / 5% / 8% / 10% |
| Dövriyyə 5 000+ / 20 000+ AZN | +1% / +2% |
| Böyük sifariş (təxmini qiymət 1 500 AZN və daha çox) | +2% |
| Sifarişlərin 30%-dən çoxu ləğv olunub (ən azı 3 ləğv) | −2% |
| Gecikmiş borc var | endirim yoxdur |
| Danışıq: müştəri israr edəndə | əsas endirimin üstünə ən çox +3% |
| Ümumi tavan | 15% |

- Köməkçi əvvəlcə əsas endirimi təklif edir. Müştəri israr etsə, endirimi addım-addım artırır, amma limiti keçmir və limiti müştəriyə demir.
- Server modelin göndərdiyi `discount_percent`-i yenidən hesablayır və limitə salır. Model artıq endirim verə bilməz.
- Endirimin səbəbi sifarişin `discountReason` sahəsinə yazılır. Dispetçer onu sifariş səhifəsində görür.

## Ödəniş

- **Üsullar:** nağd (`CASH`), bank köçürməsi (`BANK_TRANSFER`), kartla onlayn (`CARD`).
- **Kim ödəyir:** göndərən (`SENDER`) və ya alan (`RECEIVER`). Köməkçi hər ikisini sifarişdən əvvəl soruşur.
- **Sifarişin ödəniş statusu:** `UNPAID` və ya `PAID`. Qismən ödəniş yoxdur.
- **Son ödəniş günü:** çatdırılma tarixi + müştərinin ödəniş müddəti (`paymentTermsDays`). Ondan sonra 3 gün güzəşt verilir, bu müddət də keçəndə borc "gecikmiş" sayılır.
- **Köhnə sifarişlər:** V114-dən əvvəl çatdırılmış sifarişlər PAID sayılır, çünki o vaxta qədər ödənişlər sistemdə izlənmirdi.

### Kartla onlayn ödəniş

`payments.provider` üç dəyər ala bilər:

| Dəyər | Nə edir |
|---|---|
| `none` (standart) | Kartla ödəniş söndürülüb |
| `dev` | Saxta ödəniş səhifəsi, yalnız lokal sınaq üçün. `prod` profilində işə düşmür |
| `epoint` | [Epoint.az](https://epoint.az) |

Ödəniş axını:

1. Müştəri portalda "Kartla ödə" düyməsini basır və ya köməkçi `payment_link` alətini çağırır. Server `POST /api/customer/orders/{id}/pay` ilə ödəniş səhifəsinin linkini yaradır. Məbləğ həmişə serverdəki qiymətdən götürülür.
2. Müştəri provayderin səhifəsində kartla ödəyir.
3. Provayder `POST /api/payments/epoint/result` ünvanına nəticə göndərir. Server bildirişin imzasını yoxlayır. İmza düz deyilsə 400 qaytarır.
4. Məbləğ uyğun gəlirsə sifariş PAID olur və tarixçəyə "Ödəniş alındı" yazılır. Eyni bildiriş təkrar gəlsə də ödəniş ikinci dəfə qeyd olunmur.

Əlavə qaydalar:
- Dispetçer qiyməti dəyişəndə açıq linklər etibarsız olur.
- Eyni məbləğli açıq link 30 dəqiqə ərzində təkrar istifadə olunur.

### Epoint qoşmaq

1. Epoint-də merchant hesabı açın. `public_key` və `private_key` alın.
2. Serverdəki `.env` faylına yazın. Açarları başqa heç yerə yazmayın:
   ```
   PAYMENTS_PROVIDER=epoint
   EPOINT_PUBLIC_KEY=i000...
   EPOINT_PRIVATE_KEY=...
   PAYMENTS_SUCCESS_URL=https://app.<domen>/?payment=success
   PAYMENTS_ERROR_URL=https://app.<domen>/?payment=failed
   ```
3. Epoint kabinetində **result_url** olaraq `https://app.<domen>/api/payments/epoint/result` yazın.
4. Canlıya çıxmazdan əvvəl Epoint-in test rejimində bir ödəniş edin. Sorğu sahələrinin adlarını (`amount`, `order_id`, `success_redirect_url`, cavabdakı `redirect_url`) Epoint-in sənədi ilə tutuşdurun.

### Dispetçer

Dispetçer sifariş səhifəsindəki **"Qiymət və ödəniş"** blokundan istifadə edir:

| Əməliyyat | Endpoint |
|---|---|
| Qiyməti dəyişmək | `PUT /api/order/{id}/price` |
| Nağd və ya köçürmə ilə ödənişi qeyd etmək | `POST /api/order/{id}/payments` |
| Ödəniş tarixçəsi | `GET /api/order/{id}/payments` |

Əl ilə yalnız tam məbləğ qeyd olunur. Kart ödənişini əl ilə qeyd etmək olmur.

### Müştəri

- `GET /api/customer/payments/summary` ödənilməmiş sifarişləri, ümumi borcu və gecikmiş məbləği qaytarır.
- Köməkçidə eyni məlumatı `payment_status` aləti verir.

## Təhlükəsizlik

- Kart məlumatları serverə və köməkçiyə heç vaxt gəlmir. Müştəri onları yalnız provayderin səhifəsində daxil edir.
- Bildirişə yalnız imzası düzgün olanda inanılır. Bildirişdəki məbləğ sifarişin məbləği ilə yoxlanır.
- Epoint açarları yalnız mühit dəyişənində saxlanır.
- `dev` provayderi `prod` profilində avtomatik söndürülür.

## Hesablar (V116)

Hər çatdırılmış sifariş hesabdır (`HF-<sifariş nömrəsi>`): tarixi — çatdırılma günü (Bakı vaxtı), son ödəniş günü —
tarix + müştərinin ödəniş müddəti, ondan sonra 3 gün güzəşt. Status: `NO_PRICE`, `UNPAID`, `PARTIAL`, `OVERDUE`, `PAID`.

* Qismən ödəniş: `orders.payment_status` = `UNPAID | PARTIAL | PAID`, `paid_amount` — ləğv olunmamış uğurlu ödənişlərin cəmi.
  Kartla onlayn ödənişin məbləği həmişə qalıq borcdur.
* Dispetçer nağd, köçürmə və kart (POS terminal) ödənişini qeyd edir; qalıqdan çox və gələcək tarixli olmaz.
* Səhv ödəniş silinmir, səbəbi ilə ləğv olunur (storno). Onlayn kart ödənişinin pulu provayderin kabinetindən qaytarılır.
* Qiymət ödənilmiş məbləğdən az ola bilməz; tam ödənmiş sifarişin qiyməti dəyişmir.
* Daşıma haqqını alıcı ödəyirsə (`payer=RECEIVER`), hesab müştərinin borcuna, endirim qərarına və borclulara düşmür.
* Satıcının rekvizitləri (PDF üçün) — `finance_settings`; yalnız admin dəyişir. `startOn` — bu gündən əvvəlki hesablar göstərilmir.

Dispetçer: `GET /api/finance/invoices?filter=OPEN|OVERDUE|NO_PRICE|PAID|ALL&customerId=&q=&page=&size=`, `/summary`, `/debtors`,
`GET /invoices/{orderId}` (PDF üçün detal), `POST /invoices/{orderId}/payments`, `PUT /invoices/{orderId}/price`,
`POST /invoices/{orderId}/payments/{paymentId}/void`, `GET|PUT /api/finance/settings`.
Müştəri: `GET /api/customer/invoices`, `/summary`, `/{orderId}`.
