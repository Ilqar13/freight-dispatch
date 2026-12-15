# Canlı danışıq (Gemini Live) — əlavə rejim

Yazılı köməkçiyə əlavədir. Whisper (səs → mətn) və Azure (mətn → səs) əvvəlki kimi işləyir; canlı rejim
söndürülsə və ya Google əlçatan olmasa, tətbiq köhnə yolla davam edir.

> Bu sənəd serverə deploy olunana qədər `mobile-contract.md`-yə əlavə olunmur.

## Server

`.env` (açarı heç yerə yazmayın, yalnız serverdəki `.env`):

```
ASSISTANT_LIVE_ENABLED=true
GEMINI_API_KEY=...                 # AI Studio → Get API key
GEMINI_LIVE_MODEL=gemini-3.8-live  # AI Studio-dakı Live modelinin dəqiq adı
GEMINI_LIVE_VOICE=                 # boş = standart; məs. Kore, Puck, Charon
```

Pulsuz Gemini planında danışıqlar Google-un modellərini öyrətmək üçün istifadə oluna bilər — real müştəri
məlumatı üçün pullu plan (billing) aktiv olmalıdır.

## Necə işləyir

```
tətbiq ──POST /api/customer/assistant/live/session──▶ backend ──POST v1alpha/auth_tokens──▶ Gemini
tətbiq ◀── qısa ömürlü token (1 sessiya; 1 dəqiqə ərzində açılmalı; 15 dəqiqə yaşayır)
tətbiq ══ WebSocket: mikrofon (PCM 16-bit) ▶ / ◀ səs (PCM 16-bit, 24 kHz) ══ Gemini
Gemini ── toolCall ──▶ tətbiq ──POST /api/customer/assistant/live/tool──▶ backend ──▶ nəticə ──▶ Gemini (toolResponse)
```

- API açarı serverdən çıxmır. Model, təlimat (system prompt), alətlər və səs **tokenə serverdə kilidlənir** —
  tətbiqin göndərdiyi konfiqurasiya nəzərə alınmır.
- Alətlər (`check_fleet`, `create_order`, `list_my_orders`, `cancel_order`, `service_catalog`) yazılı köməkçinin
  eyniləridir və serverdə müştərinin öz tokeni ilə icra olunur.
- **`confirm_action` canlı rejimdə yoxdur.** Sifariş/ləğv yalnız ekrandakı "Təsdiq et" düyməsi ilə:
  `POST /api/customer/assistant/actions/{id}/confirm` (yazılı köməkçidəki kimi).
- Limit: müştəri başına saatda 10 sessiya (`GEMINI_LIVE_SESSIONS_PER_HOUR`), dəqiqədə 30 alət çağırışı.

## API

### `GET /api/customer/assistant/speech`
`data.live: true` — canlı rejim qoşuludur (düyməni göstərin).

### `POST /api/customer/assistant/live/session`
Gövdəsiz. Cavab:
```json
{ "success": true, "data": {
  "token": "auth_tokens/…",
  "model": "models/gemini-3.8-live",
  "apiVersion": "v1alpha",
  "websocketUrl": "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContentConstrained?access_token=auth_tokens/…",
  "startBefore": "2026-12-14T08:01:00Z",
  "expiresAt": "2026-12-14T08:15:00Z" } }
```
Xətalar: 503 qoşulmayıb, 429 limit, 502 Google cavab vermədi.

### `POST /api/customer/assistant/live/tool`
```json
{ "name": "create_order", "args": { "pickup_city": "Bakı", "dest_city": "Gəncə", "cargo_type": "DRY_GOODS", "tons": 18 } }
```
Cavab:
```json
{ "success": true, "data": {
  "result": "LAYİHƏ HAZIRDIR: …",   // Gemini-yə qaytarılır
  "error": false,
  "order": null,                    // sifariş dəyişibsə
  "pending": { "id": "…", "kind": "CREATE_ORDER", "summary": "…", "expiresAt": "…" } } }
```
`pending` gəlibsə — təsdiq kartını göstərin ("Təsdiq et" / "İmtina").

## Mobil tətbiq (WebSocket protokolu, SDK-sız)

1. `websocketUrl`-ə qoşulun.
2. İlk mesaj:
   ```json
   { "setup": { "model": "<data.model>" } }
   ```
   `{"setupComplete": {}}` gələnə qədər səs göndərməyin.
3. Mikrofon: mono, 16-bit little-endian PCM (16 kHz tövsiyə olunur), ~100 ms-lik parçalar, base64:
   ```json
   { "realtimeInput": { "audio": { "data": "<base64>", "mimeType": "audio/pcm;rate=16000" } } }
   ```
   Mikrofon söndürüləndə: `{ "realtimeInput": { "audioStreamEnd": true } }`
4. Serverdən gələnlər:
   - `serverContent.modelTurn.parts[].inlineData.data` — səs (base64, PCM 16-bit, **24 kHz**, mono): növbə ilə oxudun.
   - `serverContent.interrupted: true` — müştəri sözü kəsdi: oxunan və növbədəki səsi **dərhal** dayandırın.
   - `serverContent.inputTranscription.text` / `outputTranscription.text` — müştərinin və köməkçinin sözləri
     (parça-parça gəlir, birləşdirin); `serverContent.turnComplete` — növbə bitdi.
   - `toolCall.functionCalls[]` — `{ id, name, args }`: hər biri üçün `/live/tool`-u çağırın və cavab verin:
     ```json
     { "toolResponse": { "functionResponses": [ { "id": "<id>", "name": "<name>", "response": { "result": "<data.result>" } } ] } }
     ```
     `data.error = true` olanda `"response": { "error": "<data.result>" }`. Model cavabı gözləyir — gecikdirməyin.
   - `goAway` — sessiya tezliklə bağlanacaq; istifadəçiyə deyin, lazımsa yeni sessiya açın.
5. Echo: dinamikdən çıxan səs mikrofona düşməsin — platformanın echo cancellation-ını yandırın
   (Android: `VOICE_COMMUNICATION` audio source; iOS: `.voiceChat` mode). Qulaqlıqla ən yaxşı işləyir.

Veb tətbiqdə bunlar `apps/customer/src/components/LiveCall.jsx`-dədir (`@google/genai` SDK ilə).
