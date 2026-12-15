#!/usr/bin/env node
/**
 * Freight Dispatch — demo maşınlar üçün GPS simulyatoru.
 *
 * Hər demo sürücü kimi API-yə daxil olur və real sürücü tətbiqi kimi davranır:
 *   - sifarişi varsa: yükləmə yerinə gedir → "Yola çıxdım" → çatdırılma yerinə gedir → "Çatdırdım";
 *   - nasaz maşının yükünü götürməlidirsə (rescue): nasazlıq nöqtəsinə gedir → "Yükü götürdüm";
 *   - avtopilotun verdiyi reysi qəbul edir (confirm);
 *   - sifarişi yoxdursa: evinin ətrafında (radius km) yavaş gəzir;
 *   - yollar OSRM ilə (real yol xəritəsi); OSRM cavab vermirsə düz xətt.
 *
 * Mövqelər POST /api/driver/position ilə gedir — serverdəki GPS yoxlaması (GpsGuard) da işləyir:
 * sürət serverin limitindən (GPS_MAX_SPEED_KMH, standart 200) aşağı olmalıdır.
 *
 * Asılılıq yoxdur, Node 18+ kifayətdir. İstifadə: README.md.
 */
import { readFileSync, writeFileSync, existsSync } from 'node:fs';
import { createInterface } from 'node:readline/promises';
import { stdin, stdout, argv, env, exit } from 'node:process';

// ------------------------------------------------------------------ parametrlər

const args = parseArgs(argv.slice(2));
const API = (args.api || env.API_URL || 'http://localhost:8080/api').replace(/\/+$/, '');
const OSRM = (args.osrm || env.OSRM_URL || 'https://router.project-osrm.org').replace(/\/+$/, '');
const KMH = num(args.kmh, 150);                 // simulyasiya sürəti (server limitindən aşağı saxlayın)
const TICK_S = num(args.tick, 5);               // neçə saniyədən bir mövqe göndərilir (≥ 2)
const DWELL_S = num(args.dwell, 20);            // yükləmə/boşaltma vaxtı
const REFRESH_S = num(args.refresh, 15);        // sifarişlərə neçə saniyədən bir baxılır
const WANDER_KM = num(args.radius, 4);          // boş maşın evinin ətrafında bu radiusda gəzir
const ARRIVE_KM = 0.15;                         // bu məsafədə "çatdı" sayılır
const FILE = args.drivers || 'drivers.json';
const NO_STATUS = !!args['no-status'];          // yalnız hərəkət, statusları dəyişmə
const AUTO_ACCEPT = !!args['auto-accept'];      // boş maşın hovuzdakı ən yaxın yükü özü götürsün
const NO_WANDER = !!args['no-wander'];

if (args.help || args.h) { usage(); exit(0); }
if (TICK_S < 2) fail('--tick ən azı 2 saniyə olmalıdır (server saniyədə 1 yeniləmə qəbul edir)');
if (KMH > 190) console.warn(`⚠ --kmh ${KMH}: serverin GPS limiti standart 200 km/saatdır, mövqelər rədd oluna bilər.`);

// ------------------------------------------------------------------ köməkçilər

function parseArgs(list) {
  const out = {};
  for (let i = 0; i < list.length; i += 1) {
    const a = list[i];
    if (!a.startsWith('--')) continue;
    const [k, v] = a.slice(2).split('=');
    if (v !== undefined) out[k] = v;
    else if (list[i + 1] && !list[i + 1].startsWith('--')) { out[k] = list[i + 1]; i += 1; }
    else out[k] = true;
  }
  return out;
}

function num(v, d) {
  const n = Number(v);
  return v === undefined || v === true || Number.isNaN(n) ? d : n;
}

function fail(msg) {
  console.error(`✖ ${msg}`);
  exit(1);
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const now = () => new Date().toLocaleTimeString('az-AZ', { hour12: false });

function km(a, b) {
  const R = 6371;
  const dLat = ((b.lat - a.lat) * Math.PI) / 180;
  const dLon = ((b.lon - a.lon) * Math.PI) / 180;
  const x = Math.sin(dLat / 2) ** 2
    + Math.cos((a.lat * Math.PI) / 180) * Math.cos((b.lat * Math.PI) / 180) * Math.sin(dLon / 2) ** 2;
  return 2 * R * Math.asin(Math.sqrt(x));
}

function lerp(a, b, t) {
  return { lat: a.lat + (b.lat - a.lat) * t, lon: a.lon + (b.lon - a.lon) * t };
}

/** Mərkəzdən radius km daxilində təsadüfi nöqtə. */
function randomAround(c, radiusKm) {
  const r = radiusKm * Math.sqrt(Math.random());
  const t = Math.random() * 2 * Math.PI;
  const dLat = (r / 111.32) * Math.cos(t);
  const dLon = (r / (111.32 * Math.cos((c.lat * Math.PI) / 180))) * Math.sin(t);
  return { lat: c.lat + dLat, lon: c.lon + dLon };
}

// ------------------------------------------------------------------ HTTP

async function http(method, path, { token, header = 'X-Driver-Token', body } = {}) {
  for (let attempt = 0; attempt < 4; attempt += 1) {
    let res;
    try {
      res = await fetch(`${API}${path}`, {
        method,
        headers: { 'Content-Type': 'application/json', Accept: 'application/json', ...(token ? { [header]: token } : {}) },
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: AbortSignal.timeout(20_000),
      });
    } catch (e) {
      if (attempt === 3) throw new Error(`şəbəkə xətası: ${e.message}`);
      await sleep(2000 * (attempt + 1));
      continue;
    }
    if (res.status === 429) {   // giriş limiti (IP-dən dəqiqədə 10): gözlə və təkrar et
      const wait = Number(res.headers.get('Retry-After') || 10);
      await sleep(Math.min(wait, 60) * 1000);
      continue;
    }
    const text = await res.text();
    let json = null;
    try { json = text ? JSON.parse(text) : null; } catch { /* JSON deyil */ }
    if (!res.ok) {
      const err = new Error(json?.message || `${res.status} ${res.statusText}`);
      err.status = res.status;
      throw err;
    }
    return json?.data;
  }
  throw new Error('çox sayda təkrar (429)');
}

// ------------------------------------------------------------------ marşrut (OSRM)

let osrmFree = 0;   // ictimai OSRM serveri: saniyədə ən çox bir sorğu
let osrmDown = false;

async function route(from, to) {
  if (!osrmDown) {
    const wait = osrmFree - Date.now();
    osrmFree = Math.max(Date.now(), osrmFree) + 1100;
    if (wait > 0) await sleep(wait);
    try {
      const url = `${OSRM}/route/v1/driving/${from.lon},${from.lat};${to.lon},${to.lat}?overview=full&geometries=geojson`;
      const res = await fetch(url, { signal: AbortSignal.timeout(15_000), headers: { 'User-Agent': 'freight-dispatch-gps-simulator' } });
      if (res.ok) {
        const j = await res.json();
        const coords = j.routes?.[0]?.geometry?.coordinates;
        if (coords?.length > 1) return coords.map(([lon, lat]) => ({ lat, lon }));
      }
    } catch (e) {
      osrmDown = true;
      console.warn(`${now()} ⚠ OSRM cavab vermədi (${e.message}) — düz xətt ilə davam edilir`);
      setTimeout(() => { osrmDown = false; }, 5 * 60_000);
    }
  }
  // Ehtiyat: düz xətt, hər ~0.5 km bir nöqtə
  const n = Math.max(2, Math.ceil(km(from, to) / 0.5));
  return Array.from({ length: n + 1 }, (_, i) => lerp(from, to, i / n));
}

// ------------------------------------------------------------------ bir maşın

class Truck {
  constructor({ email, pin }) {
    this.email = email;
    this.pin = String(pin);
    this.token = null;
    this.plate = email;
    this.pos = null;
    this.home = null;
    this.path = [];          // qalan marşrut nöqtələri
    this.goal = null;        // { key, kind: 'pickup'|'deliver'|'rescue'|'wander', orderId, lat, lon }
    this.waitUntil = 0;
    this.nextRefresh = 0;
    this.confirmed = new Set();
    this.blocked = new Map();   // server rədd etdi: bu hədəfi bir müddət təkrarlama (sonsuz dövrə olmasın)
    this.busy = false;
  }

  log(msg) {
    console.log(`${now()} [${this.plate}] ${msg}`);
  }

  async login() {
    const d = await http('POST', '/driver/login', { body: { email: this.email, pin: this.pin } });
    this.token = d.token;
    const me = await http('GET', '/driver/me', { token: this.token });
    if (!me?.truck) throw new Error('sürücüyə maşın bağlanmayıb');
    this.plate = me.truck.plate;
    this.pos = { lat: me.truck.lat, lon: me.truck.lon };
    this.home = this.home || { ...this.pos };
    this.log(`daxil oldu · ${this.pos.lat.toFixed(4)}, ${this.pos.lon.toFixed(4)}`);
  }

  async call(method, path, body) {
    try {
      return await http(method, path, { token: this.token, body });
    } catch (e) {
      if (e.status === 401) {   // token vaxtı bitib (12 saat): yenidən daxil ol
        await this.login();
        return http(method, path, { token: this.token, body });
      }
      throw e;
    }
  }

  /** Sifarişlərə baxır və hədəfi seçir. */
  async decide() {
    const list = (await this.call('GET', '/driver/orders')) || [];
    // Rescue: yalnız nasazlıq hələ açıqdırsa nasazlıq nöqtəsinə gedilir. Yük götürüləndən sonra nasazlıq bağlanır,
    // reys isə hələ "əvəzedici" görünür — o halda növbəti addım "Yola çıxdım"-dır.
    const openIncident = (o) => o.incident && o.incident.status !== 'CLOSED';
    const rescue = list.find((o) => o.rescue && openIncident(o) && o.order.status === 'TRUCK_ASSIGNED');
    const active = list.find((o) => o.mine && ['TRUCK_ASSIGNED', 'IN_TRANSIT'].includes(o.order.status));
    const job = rescue || active;

    if (!rescue && active?.rescue && active.order.status === 'TRUCK_ASSIGNED' && !NO_STATUS) {
      const key = `start:${active.order.id}`;
      if (!this.isBlocked(key)) {
        const label = active.order.orderNo || `#${active.order.id}`;
        try {
          await this.call('POST', `/driver/orders/${active.order.id}/start`);
          this.log(`${label}: yük artıq götürülüb, yola çıxdı`);
        } catch (e) {
          this.block(key, e);
        }
        this.goal = null;
        this.path = [];
        this.nextRefresh = 0;
      }
      return;
    }

    if (!job) {
      if (AUTO_ACCEPT) await this.tryAccept();
      if (this.goal && this.goal.kind !== 'wander') {
        this.log('aktiv reys yoxdur');
        this.goal = null;
        this.path = [];
      }
      return;
    }

    const o = job.order;
    if (!NO_STATUS && job.needsConfirm && !this.confirmed.has(o.id)) {
      try {
        await this.call('POST', `/driver/orders/${o.id}/confirm`);
        this.log(`#${o.orderNo || o.id}: avtopilotun reysini qəbul etdi`);
      } catch (e) {
        this.log(`#${o.id}: qəbul alınmadı — ${e.message}`);
      }
      this.confirmed.add(o.id);
    }

    let goal;
    if (job === rescue) {
      goal = { kind: 'rescue', lat: job.incident.lat, lon: job.incident.lon };
    } else if (o.status === 'TRUCK_ASSIGNED') {
      goal = { kind: 'pickup', lat: o.pickupLat ?? o.lat, lon: o.pickupLon ?? o.lon };
    } else {
      goal = { kind: 'deliver', lat: o.lat, lon: o.lon };
    }
    goal.orderId = o.id;
    goal.label = o.orderNo || `#${o.id}`;
    goal.key = `${goal.kind}:${o.id}`;
    if (this.isBlocked(goal.key)) {
      if (this.goal?.key === goal.key) { this.goal = null; this.path = []; }
      return;
    }
    if (this.goal?.key !== goal.key) {
      await this.setGoal(goal);
    }
  }

  /** Server bu addımı rədd etdi (409 və s.): 5 dəqiqə təkrarlanmır, log bir dəfə yazılır. */
  block(key, e) {
    this.blocked.set(key, Date.now() + 5 * 60_000);
    this.log(`${key}: server qəbul etmədi — ${e.message} (5 dəq gözlənilir)`);
  }

  isBlocked(key) {
    const until = this.blocked.get(key);
    if (!until) return false;
    if (Date.now() < until) return true;
    this.blocked.delete(key);
    return false;
  }

  async tryAccept() {
    const pool = (await this.call('GET', '/driver/orders/available')) || [];
    const first = pool[0];
    if (!first) return;
    try {
      await this.call('POST', `/driver/orders/${first.order.id}/accept`);
      this.log(`hovuzdan yük götürdü: ${first.order.orderNo || first.order.id} (${first.distanceKm?.toFixed(1)} km)`);
    } catch (e) {
      this.log(`yük götürülmədi — ${e.message}`);
    }
  }

  async setGoal(goal) {
    this.goal = goal;
    this.path = await route(this.pos, goal);
    const total = this.path.reduce((s, p, i) => (i ? s + km(this.path[i - 1], p) : 0), 0);
    const what = { pickup: 'yükləmə yerinə', deliver: 'çatdırılma yerinə', rescue: 'nasaz maşının yanına', wander: 'gəzinti' }[goal.kind];
    if (goal.kind !== 'wander') {
      this.log(`${goal.label}: ${what} · ${total.toFixed(1)} km · ~${Math.round((total / KMH) * 60)} dəq`);
    }
  }

  /** Marşrut üzrə bir addım: bu tick-də gedilən məsafə qədər irəliləyir. */
  move() {
    let left = (KMH * TICK_S) / 3600;
    while (left > 0 && this.path.length) {
      const next = this.path[0];
      const d = km(this.pos, next);
      if (d <= left) {
        this.pos = next;
        this.path.shift();
        left -= d;
      } else {
        this.pos = lerp(this.pos, next, left / d);
        left = 0;
      }
    }
  }

  async arrive() {
    const g = this.goal;
    if (g.kind === 'wander') {
      this.goal = null;
      this.waitUntil = Date.now() + (30 + Math.random() * 60) * 1000;   // bir az dayan
      return;
    }
    const action = { pickup: 'start', deliver: 'deliver', rescue: 'pickup' }[g.kind];
    const text = { pickup: 'yüklənir', deliver: 'boşaldılır', rescue: 'yük köçürülür' }[g.kind];
    this.log(`${g.label}: çatdı, ${text} (${DWELL_S} san)`);
    await sleep(DWELL_S * 1000);
    if (NO_STATUS) {
      this.log(`${g.label}: --no-status: status dəyişmədi`);
    } else {
      try {
        await this.call('POST', `/driver/orders/${g.orderId}/${action}`);
        if (action === 'pickup') {
          this.log(`${g.label}: yükü götürdü`);
          await this.call('POST', `/driver/orders/${g.orderId}/start`);
          this.log(`${g.label}: yola çıxdı`);
        } else {
          this.log(`${g.label}: ${action === 'start' ? 'yola çıxdı' : 'çatdırdı ✓'}`);
        }
      } catch (e) {
        this.block(g.key, e);
      }
    }
    this.goal = null;
    this.path = [];
    this.nextRefresh = 0;
  }

  async tick() {
    if (this.busy) return;
    this.busy = true;
    try {
      if (!this.token) await this.login();
      if (Date.now() >= this.nextRefresh) {
        this.nextRefresh = Date.now() + REFRESH_S * 1000;
        await this.decide();
      }
      if (!this.goal && !NO_WANDER && Date.now() >= this.waitUntil) {
        const p = randomAround(this.home, WANDER_KM);
        await this.setGoal({ kind: 'wander', key: `wander:${Date.now()}`, lat: p.lat, lon: p.lon });
      }
      if (this.goal) {
        this.move();
        await this.call('POST', '/driver/position', { lat: +this.pos.lat.toFixed(6), lon: +this.pos.lon.toFixed(6) });
        if (!this.path.length || km(this.pos, this.goal) < ARRIVE_KM) await this.arrive();
      }
    } catch (e) {
      this.log(`xəta: ${e.message}`);
      if (e.status === 401 || e.status === 403) this.token = null;
    } finally {
      this.busy = false;
    }
  }
}

// ------------------------------------------------------------------ demo sürücüləri hazırlamaq (--setup)

async function setup() {
  const match = args.match;
  const pin = String(args.pin || '');
  if (!match || match === true) fail('--setup üçün --match lazımdır (məs. --match @demo.az): yalnız bu e-poçtlu sürücülərin PİN-i dəyişir');
  if (!/^\d{6,8}$/.test(pin)) fail('--pin 6-8 rəqəm olmalıdır (məs. --pin 246810)');

  const rl = createInterface({ input: stdin, output: stdout });
  const email = env.ADMIN_EMAIL || await rl.question('Admin e-poçtu: ');
  const password = env.ADMIN_PASSWORD || await rl.question('Admin parolu (ekranda görünəcək; ADMIN_PASSWORD ilə də vermək olar): ');
  let token;
  try {
    token = (await http('POST', '/staff/login', { body: { email, password } })).token;
  } catch (e) {
    if (e.status !== 428) throw e;
    const code = await rl.question('2FA kodu: ');
    token = (await http('POST', '/staff/login', { body: { email, password, code } })).token;
  }
  const staff = { token, header: 'X-Staff-Token' };

  const drivers = [];
  for (let page = 0; page < 20; page += 1) {
    const list = await http('GET', `/drivers?page=${page}&size=100`, staff);
    if (!list?.length) break;
    drivers.push(...list);
    if (list.length < 100) break;
  }
  const picked = drivers.filter((d) => d.active && d.truckId && (d.email || '').toLowerCase().includes(String(match).toLowerCase()));
  if (!picked.length) fail(`"${match}" uyğun aktiv, maşına bağlı sürücü tapılmadı`);

  console.log(`\nBu ${picked.length} sürücünün PİN-i "${pin}" olacaq:`);
  picked.forEach((d) => console.log(`  - ${d.fullName} <${d.email}> · ${d.truckPlate || d.truckId}`));
  const ok = await rl.question('\nDavam edilsin? (yes yazın): ');
  rl.close();
  if (ok.trim().toLowerCase() !== 'yes') fail('ləğv edildi');

  for (const d of picked) {
    await http('PUT', `/drivers/${d.id}/pin`, { ...staff, body: { pin } });
  }
  writeFileSync(FILE, `${JSON.stringify(picked.map((d) => ({ email: d.email, pin })), null, 2)}\n`);
  console.log(`✓ ${picked.length} sürücü hazırdır → ${FILE}\n  İndi: node gps-simulator.mjs --api ${API}`);
}

// ------------------------------------------------------------------ başlat

function usage() {
  console.log(`
Freight Dispatch GPS simulyatoru (demo maşınlar)

  node gps-simulator.mjs [--api URL] [--drivers drivers.json] [seçimlər]
  node gps-simulator.mjs --setup --match @demo.az --pin 246810 [--api URL]

Seçimlər:
  --api URL        API ünvanı (standart http://localhost:8080/api; mühit: API_URL)
  --kmh 150        sürət, km/saat (serverin GPS limitindən aşağı: standart 200)
  --tick 5         neçə saniyədən bir mövqe göndərilir (≥ 2)
  --dwell 20       yükləmə/boşaltma, saniyə
  --radius 4       boş maşın evinin ətrafında neçə km-də gəzir
  --auto-accept    boş maşın hovuzdakı ən yaxın yükü özü götürür
  --no-status      yalnız hərəkət: "yola çıxdım/çatdırdım" göndərmə
  --no-wander      boş maşınlar yerində dayansın
  --osrm URL       OSRM serveri (standart router.project-osrm.org; mühit: OSRM_URL)
`);
}

async function main() {
  if (args.setup) return setup();
  if (!existsSync(FILE)) fail(`${FILE} tapılmadı. Nümunə: drivers.example.json, və ya --setup ilə yaradın`);
  let list;
  try {
    list = JSON.parse(readFileSync(FILE, 'utf8'));
  } catch (e) {
    fail(`${FILE} oxunmadı: ${e.message}`);
  }
  if (!Array.isArray(list) || !list.length) fail(`${FILE} boşdur`);

  console.log(`GPS simulyatoru · ${list.length} maşın · ${KMH} km/saat · hər ${TICK_S} san · ${API}`);
  console.log(`Statuslar: ${NO_STATUS ? 'dəyişmir' : 'avtomatik'} · Gəzinti: ${NO_WANDER ? 'yox' : `${WANDER_KM} km`} · Yük götürmə: ${AUTO_ACCEPT ? 'avtomatik' : 'yox'}`);
  console.log('Dayandırmaq: Ctrl+C\n');

  const trucks = list.map((d) => new Truck(d));
  // Girişlər pilləli: serverin giriş limiti IP-dən dəqiqədə 10-dur
  trucks.forEach((t, i) => {
    setTimeout(() => {
      t.tick();
      setInterval(() => t.tick(), TICK_S * 1000);
    }, i * 6500 + Math.random() * 500);
  });
}

process.on('SIGINT', () => { console.log('\nDayandırıldı.'); exit(0); });
main().catch((e) => fail(e.message));
