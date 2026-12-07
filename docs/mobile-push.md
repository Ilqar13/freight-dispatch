# Mobil tətbiq (Flutter): push bildirişləri — backend kontraktı

Bu sənəd Flutter developer üçündür. Backend Firebase Admin SDK ilə hazırdır; mobil tətbiq yalnız **FCM tokenini alıb backend-ə göndərir**
və gələn bildirişi göstərir. Push-u **yalnız backend** göndərir (Flutter-dən birbaşa göndərmək yoxdur).

Təklif olunan `/api/v1/devices/fcm-token` sxemi mövcud arxitekturaya uyğunlaşdırılıb: hər rolun öz yolu və öz tokeni var
(dispetçer, müştəri, sürücü ayrı tətbiqlərdir). Bildiriş sistemi artıq mövcuddur (veb tətbiqlər işlədir) — mobil eyni API-ni işlədir.

## 1. Kim nə verir

| Kimdən → kimə | Nə |
|---|---|
| Firebase → Flutter | `google-services.json` (Android), `GoogleService-Info.plist` (iOS). Firebase layihəsi: `freight-dispatch-927a4` |
| Firebase → Backend | Service account JSON (**yalnız serverdə**, mobil tətbiqə və GitHub-a düşmür) |
| Backend → Flutter | bu sənəd: endpoint-lər, payload, ekranlar |
| Flutter → Backend | FCM token, platform (`ANDROID` / `IOS`), `deviceId` |

Android paket adı və iOS Bundle ID Firebase-də qeyd olunan ilə **eyni** olmalıdır.

## 2. Autentifikasiya

Bütün sorğular adi giriş tokeni ilə (başlıqda). Cavab formatı hər yerdə eynidir: `{ "success": true, "message": "...", "data": ... }`.

| Rol | Giriş | Başlıq | Yol prefiksi (`{scope}`) |
|---|---|---|---|
| Sürücü | `POST /api/driver/login` `{ "email", "pin" }` | `X-Driver-Token` | `driver` |
| Müştəri | `POST /api/customer/login` `{ "email", "password" }` | `X-Customer-Token` | `customer` |
| Dispetçer | `POST /api/staff/login` `{ "email", "password" }` | `X-Staff-Token` | `staff` |

Giriş cavabında `data.token`. 401 = sessiya bitib → yenidən giriş. Girişdə 429 = çox cəhd (`Retry-After` saniyə).

## 3. Cihaz tokeni

### Qeydiyyat / yeniləmə — girişdən sonra və `onTokenRefresh`-də

```
POST /api/{scope}/push/token
X-Driver-Token: <giriş tokeni>
Content-Type: application/json

{
  "token": "<FCM registration token>",
  "platform": "ANDROID",          // ANDROID | IOS  (böyük/kiçik hərf fərq etmir)
  "deviceId": "3f2a9c1e-..."       // cihazın sabit ID-si (aşağıya bax), tövsiyə olunur
}
```

Cavab: `200 { "success": true, "data": null }`.

- Eyni token yenidən göndərilsə — yenilənir (dublikat olmur).
- `deviceId` verilibsə, həmin cihazın bu istifadəçidəki **köhnə tokeni avtomatik silinir** (Firebase tokeni yeniləyəndə).
- Eyni telefonda başqa hesabla giriş edilsə — token yeni sahibinə keçir.
- Bir istifadəçinin bir neçə cihazı ola bilər (ən çox 10).
- `deviceId`: tətbiq ilk açılışda UUID yaradıb `shared_preferences`-də saxlasın (və ya `device_info_plus`). Tətbiq silinəndə dəyişməsi normaldır.

Xətalar: `400` — boş token / səhv platforma; `401` — giriş yoxdur; `403` — rolun bildiriş hüququ yoxdur (dispetçer tətbiqində redaktor); `409` — 10-dan çox cihaz.

### Silmə — çıxışda (giriş tokeni hələ etibarlıyken, logout sorğusundan ƏVVƏL)

```
DELETE /api/{scope}/push/token
{ "token": "<FCM token>" }
```

Yalnız öz tokenini silir. Sonra `FirebaseMessaging.instance.deleteToken()`.
(Gövdəli DELETE problem yaradarsa, eyni əməliyyat: `POST /api/{scope}/push/unregister`.)

## 4. Push mesajı

Mobil cihazlara **notification + data** gedir: tətbiq fonda və ya bağlı olanda sistem bildirişi özü göstərir.

```json
{
  "notification": { "title": "Yeni reys · 166-2026-00312", "body": "Bakı → Gəncə, 15 t" },
  "data": {
    "id": "8812",
    "type": "ASSIGNED",
    "kind": "ASSIGNED",
    "scope": "driver",
    "orderId": "312",
    "orderNo": "166-2026-00312",
    "screen": "order_details",
    "title": "Yeni reys · 166-2026-00312",
    "body": "Bakı → Gəncə, 15 t",
    "url": "/orders/312"
  }
}
```

Bütün `data` dəyərləri **mətndir** (`"312"`, rəqəm yox). `orderId`/`orderNo` sifarişsiz bildirişdə olmaya bilər.

Android: `priority: HIGH`, kanal **`freight_orders`** (tətbiq bu ID ilə kanal yaratmalıdır, yoxsa Android 8+ standart kanala atır),
`tag` = `n-<id>` (eyni bildiriş iki dəfə gəlsə əvəz olunur), `click_action: FLUTTER_NOTIFICATION_CLICK`.
iOS: `apns-priority: 10`, səs `default`, `thread-id: orders`.

### Növlər (`type`) və ekran

| type | Kimə | Mənası | screen |
|---|---|---|---|
| `ASSIGNED` | sürücü, müştəri | reys təyin olundu (avtopilotdandırsa — sürücü vaxtında "Qəbul et" basmalıdır) | `order_details` |
| `REPLACEMENT_ASSIGNED` | sürücü, müştəri, dispetçer | nasazlıqda əvəzedici maşın | `order_details` |
| `TRANSFERRED` | sürücü, müştəri | reys başqa maşına keçdi | `order_details` |
| `CANCELLED` | sürücü, müştəri, dispetçer | sifariş ləğv olundu | `order_details` |
| `ACCEPTED`, `STARTED`, `CARGO_PICKED_UP`, `DELIVERED`, `BREAKDOWN` | müştəri (bəziləri dispetçer) | status dəyişdi | `order_details` |
| `CREATED`, `RELEASED` | dispetçer | yeni sifariş / sifariş hovuza qayıtdı | `order_details` |
| `AUTOPILOT` | dispetçer | avtopilot xəbərdarlığı (maşın tapılmır, vaxtı keçib) | `order_details` və ya `notifications` |

Naviqasiya: `screen == "order_details"` → `orderId` ilə sifariş ekranı; `notifications` → bildirişlər siyahısı.
Sürücüdə sifariş detalı: `GET /api/driver/orders/{orderId}`; cavabda `needsConfirm: true` olarsa geri sayım
(`assignment.confirmDeadline`, ISO-8601 UTC) və iki düymə: `POST /api/driver/orders/{id}/confirm` (qəbul), `POST /api/driver/orders/{id}/release?reason=` (imtina).

## 5. Bildirişlər siyahısı

| Metod | Yol | Cavab |
|---|---|---|
| GET | `/api/{scope}/notifications` | `{ items: [{ id, orderId, orderNo, kind, title, body, createdAt }] (son 30), unread, seenId }` |
| GET | `/api/{scope}/notifications/unread-count` | `{ unread }` — ikon üstündəki rəqəm |
| POST | `/api/{scope}/notifications/seen` | `{ lastId }` — bu id-yə qədər **hamısı** oxunmuş (siyahını açanda ən yeni id-ni göndərin) |

Oxunma "son görülən id" prinsipi ilə işləyir (ayrı-ayrı bildirişi oxunmuş etmək yoxdur): siyahı açılanda hamısı oxunmuş sayılır.
Bildirişlər 90 gün saxlanır.

## 6. Flutter tərəfi (qısa)

Paketlər: `firebase_core`, `firebase_messaging`, `flutter_local_notifications`.

```dart
const channel = AndroidNotificationChannel(
  'freight_orders', 'Reyslər',
  description: 'Yeni reys, ləğv, nasazlıq',
  importance: Importance.high,
);

Future<void> initPush(Api api) async {
  final fm = FirebaseMessaging.instance;
  await fm.requestPermission();                       // Android 13+ və iOS
  await FlutterLocalNotificationsPlugin()
      .resolvePlatformSpecificImplementation<AndroidFlutterLocalNotificationsPlugin>()
      ?.createNotificationChannel(channel);

  final token = await fm.getToken();
  if (token != null) await api.registerPush(token);   // POST /api/driver/push/token
  fm.onTokenRefresh.listen(api.registerPush);

  // Tətbiq açıqdır: sistem göstərmir — özümüz göstəririk (və ya ekrandakı siyahını yeniləyirik)
  FirebaseMessaging.onMessage.listen((m) => showLocal(m));

  // Bildirişə toxundu (fon)
  FirebaseMessaging.onMessageOpenedApp.listen((m) => openFromData(m.data));
  // Tətbiq bağlı idi, bildirişlə açıldı
  final initial = await fm.getInitialMessage();
  if (initial != null) openFromData(initial.data);
}

void openFromData(Map<String, dynamic> d) {
  if (d['screen'] == 'order_details' && d['orderId'] != null) {
    navigator.pushNamed('/orders', arguments: int.parse(d['orderId']));
  } else {
    navigator.pushNamed('/notifications');
  }
}

// api.registerPush:
//   POST /api/driver/push/token  { token, platform: Platform.isAndroid ? 'ANDROID' : 'IOS', deviceId }
// Çıxış:
//   DELETE /api/driver/push/token { token }  →  fm.deleteToken()  →  POST /api/driver/logout
```

## 7. Test

1. Backend-də `FIREBASE_ENABLED=true` və service account (README → "Telefona push bildirişləri").
2. Tətbiqdə sürücü kimi daxil olun → `push_token` cədvəlində `platform = ANDROID` sətri yaranmalıdır.
3. Tətbiqi fona keçirin; dispetçer tətbiqində həmin sürücünün maşınına sifariş təyin edin → telefonda "Yeni reys" bildirişi.
4. Bildirişə toxunun → sifariş ekranı açılmalıdır.
