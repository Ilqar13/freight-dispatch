# Monitorinq: Prometheus + Grafana

Backend metrikləri `/actuator/prometheus`-da verir: HTTP sorğuları (sayı, xətalar, p95/p99 gecikmə), JVM yaddaşı,
DB bağlantı hovuzu və biznes göstəriciləri. Lokalda token tələb olunmur; prod-da `METRICS_TOKEN` lazımdır.

| Metrik | Nə göstərir |
|---|---|
| `freight_orders{status}` | sifarişlər statusa görə |
| `freight_trucks{status}` | maşınlar statusa görə (FREE/BUSY/MAINTENANCE) |
| `freight_trucks_gps_stale` | işlək maşınlardan GPS-i 15 dəqiqədən köhnə olanlar |
| `freight_incidents_awaiting` | əvəz maşın gözləyən nasazlıqlar |
| `freight_sse_connections`, `freight_assistant_pending` | canlı bağlantılar, köməkçidə təsdiq gözləyənlər |
| `freight_security_events_total{type,realm}` | etibarsız token, icazəsiz giriş |
| `freight_geo_osm_requests_total{op,result}` | OpenStreetMap sorğuları: ok, empty, cache, skipped (limit), error |
| `freight_geo_osm_latency_seconds` | OpenStreetMap cavab müddəti |
| `freight_geo_resolved_total{precision}` | köməkçinin ünvanı hansı dəqiqliklə tapdığı (ADDRESS/AREA/CITY) |
| `freight_geo_throttled_total` | dəqiqədə 60-dan çox axtarış edən istifadəçilər (429) |

## Hazır panellər

Grafana açılanda data source-lar və iki panel özü yaranır (`infra/monitoring/grafana`), "Freight Dispatch" qovluğunda:

- **İcmal** (Prometheus): sifarişlər, maşınlar, GPS, xəritə axtarışı, API xətaları və gecikmə, JVM, baza bağlantıları.
- **Xəritə** (PostgreSQL): maşınların canlı mövqeyi, yükləmə və çatdırılma nöqtələrinin sıxlıq xəritəsi, Bakıda ən çox
  sifariş olan məhəllələr, GPS-i köhnə olan maşınlar. Grafana bazaya `grafana_reader` rolu ilə qoşulur: bu rol yalnız
  `analytics` görünüşlərini oxuyur (parol hash-ları, tokenlər, telefonlar orada yoxdur), yalnız oxuma rejimindədir,
  sorğu 10 saniyədən uzun çəkə bilməz.

Xəritə paneli üçün bir dəfə bazada (IntelliJ → Database konsolu):

1. `scripts/analytics/analytics-views.sql` faylını bütövlükdə işə salın.
2. `scripts/analytics/grafana-reader.sql` faylını işə salın.
3. Konsolda (fayla yazmadan): `ALTER ROLE grafana_reader PASSWORD 'güclü-parol';`

## Lokal (backend IntelliJ-də)

Layihə qovluğunda (PowerShell):

```powershell
docker run -d --name prometheus -p 9090:9090 -v "${PWD}\infra\monitoring\prometheus.yml:/etc/prometheus/prometheus.yml" prom/prometheus:v2.54.1

# grafana_reader parolu (ekranda görünmür, faylda qalmır)
$s = Read-Host -AsSecureString "grafana_reader parolu"
$pw = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($s))

docker rm -f grafana 2>$null
docker run -d --name grafana -p 127.0.0.1:3000:3000 `
  -e PROMETHEUS_URL=http://host.docker.internal:9090 `
  -e GRAFANA_DB_HOST=host.docker.internal:5432 `
  -e GRAFANA_DB_PASSWORD=$pw `
  -v "${PWD}\infra\monitoring\grafana\provisioning:/etc/grafana/provisioning:ro" `
  -v "${PWD}\infra\monitoring\grafana\dashboards:/etc/grafana/dashboards:ro" `
  grafana/grafana:11.2.0
Remove-Variable pw, s
```

- Prometheus: http://localhost:9090 → Status → Targets → `freight` **UP** olmalıdır.
- Grafana: http://localhost:3000 (admin / admin, ilk girişdə dəyişin) → Dashboards → Freight Dispatch.
- Əlavə hazır panellər: Dashboards → New → Import → ID **4701** (JVM Micrometer), **11378** (Spring Boot).
- Xəritə paneli "password authentication failed" deyirsə: parol səhvdir (3-cü addımı təkrarlayın, Grafana-nı yenidən yaradın).
  "no pg_hba.conf entry" deyirsə: Windows-dakı PostgreSQL Docker-dən gələn bağlantını qəbul etmir —
  `pg_hba.conf`-a `host freight grafana_reader 172.16.0.0/12 scram-sha-256` və `... 192.168.65.0/24 ...` sətirlərini əlavə edib
  PostgreSQL xidmətini yenidən başladın. Port 5432-ni internetə açmayın.

## Server

```bash
cd ~/freight-dispatch
T=$(openssl rand -hex 32)
echo "METRICS_TOKEN=$T" >> .env
mkdir -p secrets && printf '%s' "$T" > secrets/metrics_token && chmod 600 secrets/metrics_token
echo "GRAFANA_ADMIN_PASSWORD=$(openssl rand -hex 12)" >> .env   # sonra: grep GRAFANA .env
docker compose --profile app --profile stt --profile monitoring up -d
```

Portlar yalnız serverin özünə açıqdır (127.0.0.1). Kompüterdən baxmaq üçün SSH tuneli:

```powershell
ssh -i C:\keys\freight-key.pem -L 3000:localhost:3000 -L 9090:localhost:9090 ubuntu@<server-ip>
```

Tunel açıq olduqca: http://localhost:3000 (Grafana), http://localhost:9090 (Prometheus). Data source-lar və panellər özü yaranır.

### Grafana: xəritə paneli (serverdə bir dəfə)

```bash
cd ~/freight-dispatch
docker compose exec -T db psql -U freight -d freight < scripts/analytics/analytics-views.sql
docker compose exec -T db psql -U freight -d freight < scripts/analytics/grafana-reader.sql
read -rsp "grafana_reader parolu: " PW; echo
printf "ALTER ROLE grafana_reader PASSWORD :'pw';\n" | docker compose exec -T db psql -U freight -d freight -v pw="$PW"
echo "GRAFANA_DB_PASSWORD=$PW" >> .env && unset PW
docker compose --profile monitoring up -d grafana
```

Faydalı sorğular:

| Nə | PromQL |
|---|---|
| Dəqiqədə sorğu | `sum(rate(http_server_requests_seconds_count[1m]))*60` |
| 5xx xətalar | `sum(rate(http_server_requests_seconds_count{status=~"5.."}[5m]))` |
| Köməkçi p95 gecikmə | `histogram_quantile(0.95, sum by (le) (rate(http_server_requests_seconds_bucket{uri="/api/customer/assistant"}[5m])))` |
| Gözləyən sifarişlər | `freight_orders{status="CREATED"}` |
| JVM yaddaşı | `sum(jvm_memory_used_bytes{area="heap"})` |
