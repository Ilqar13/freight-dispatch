#!/usr/bin/env node
/**
 * Demo sifarişləri yaradır (dispetçer API-si ilə, admin hesabından).
 *
 *   node create-orders.mjs --count 25 --api http://localhost:8080/api
 *
 * - Yük növü və tonaj sistemdəki real maşınlara uyğun seçilir (maşınların siyahısına baxılır) — təyin oluna bilsin.
 * - Sifarişlərin çoxu Bakı ətrafında qısa reyslərdir (demo tez görünsün), qalanı şəhərlərarası.
 * - Hər sifarişdə "Idempotency-Key" var: skript yenidən işlədilsə belə eyni sifariş iki dəfə yaranmır.
 * - Müştəri adları və telefonlar uydurmadır (demo).
 */
import { createInterface } from 'node:readline/promises';
import { randomUUID } from 'node:crypto';
import { stdin, stdout, argv, env, exit } from 'node:process';

const args = {};
for (let i = 2; i < argv.length; i += 1) {
  if (!argv[i].startsWith('--')) continue;
  const [k, v] = argv[i].slice(2).split('=');
  if (v !== undefined) args[k] = v;
  else if (argv[i + 1] && !argv[i + 1].startsWith('--')) { args[k] = argv[i + 1]; i += 1; } else args[k] = true;
}
const API = (args.api || env.API_URL || 'http://localhost:8080/api').replace(/\/+$/, '');
const COUNT = Math.max(1, Math.min(200, Number(args.count || 25)));
const LOCAL_SHARE = Math.max(0, Math.min(1, Number(args.local ?? 0.6)));   // Bakı ətrafı qısa reyslərin payı

const fail = (m) => { console.error(`✖ ${m}`); exit(1); };
const pick = (a) => a[Math.floor(Math.random() * a.length)];
const rnd = (a, b) => a + Math.random() * (b - a);

// Bakı və ətrafı: rayonlar (qısa reyslər)
const BAKU = [
  ['Bakı, Nərimanov r., anbar', 40.4093, 49.8671], ['Bakı, Xətai r., ticarət mərkəzi', 40.3810, 49.9480],
  ['Bakı, Binəqədi r., anbar kompleksi', 40.4650, 49.8270], ['Bakı, Sabunçu r., zavod', 40.4430, 49.9480],
  ['Bakı, Qaradağ r., tikinti sahəsi', 40.3200, 49.6600], ['Bakı, Suraxanı r., anbar', 40.4170, 50.0130],
  ['Xırdalan, sənaye zonası', 40.4483, 49.7556], ['Sumqayıt, kimya sənaye parkı', 40.5897, 49.6686],
  ['Bakı, Yasamal r., market', 40.3900, 49.8100], ['Bakı, Nizami r., distribusiya mərkəzi', 40.4000, 49.9350],
];
// Şəhərlərarası
const CITIES = [
  ['Gəncə', 40.6828, 46.3606], ['Şəki', 41.1919, 47.1706], ['Mingəçevir', 40.7703, 47.0496],
  ['Şirvan', 39.9318, 48.9201], ['Lənkəran', 38.7529, 48.8475], ['Şamaxı', 40.6314, 48.6414],
  ['Qəbələ', 40.9981, 47.8458], ['Quba', 41.3611, 48.5133], ['Xaçmaz', 41.4591, 48.8020],
  ['Şəmkir', 40.8297, 46.0167], ['Yevlax', 40.6197, 47.1500], ['Salyan', 39.5927, 48.9786],
];
const CUSTOMERS = ['Abşeron Logistika MMC', 'Gəncə Aqro MMC', 'Xəzər Tikinti MMC', 'Şirvan Qida MMC', 'Qafqaz Ticarət MMC',
  'Lənkəran Meyvə MMC', 'Bakı Elektronika MMC', 'Sumqayıt Kimya MMC', 'Quba Bağları MMC', 'Mingəçevir Enerji MMC'];
const STREETS = ['Nizami küç.', 'Heydər Əliyev pr.', 'Füzuli küç.', 'Atatürk pr.', 'Səməd Vurğun küç.', 'Azadlıq pr.'];

// Yük növü → maşın növləri (backend-dəki CargoType ilə eyni)
const CARGO = {
  DRY_GOODS: { trucks: ['TENT', 'CONTAINER', 'BOX'], text: ['Qida məhsulları, paletlə', 'Məişət texnikası', 'Tekstil məhsulları', 'Un, kisələrdə', 'Tikinti materialı, kisədə sement'] },
  FROZEN_FOOD: { trucks: ['REFRIGERATED'], text: ['Dondurulmuş ət', 'Dondurulmuş tərəvəz', 'Dondurma'], temp: [-20, -15] },
  LIQUID: { trucks: ['TANKER'], text: ['Bitki yağı', 'İçməli su', 'Süd'] },
  CONTAINER: { trucks: ['CONTAINER', 'FLATBED'], text: ['20 futluq konteyner', '40 futluq konteyner'] },
  HEAVY_MACHINERY: { trucks: ['FLATBED'], text: ['Ekskavator', 'Generator', 'Sənaye avadanlığı'] },
  BULK_MATERIAL: { trucks: ['DUMP'], text: ['Qum', 'Çınqıl', 'Torpaq'] },
};

async function http(method, path, { token, body, headers = {} } = {}) {
  const res = await fetch(`${API}${path}`, {
    method,
    headers: { 'Content-Type': 'application/json', ...(token ? { 'X-Staff-Token': token } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(20_000),
  });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { /* JSON deyil */ }
  if (!res.ok) { const e = new Error(json?.message || `${res.status}`); e.status = res.status; throw e; }
  return { data: json?.data, total: json?.total };
}

const near = ([name, lat, lon], km) => ({ name, lat: lat + rnd(-km, km) / 111, lon: lon + rnd(-km, km) / 85 });

function makeOrder(cargoType, maxTons, i) {
  const c = CARGO[cargoType];
  const local = Math.random() < LOCAL_SHARE;
  let from;
  let to;
  if (local) {
    from = near(pick(BAKU), 1.5);
    do { to = near(pick(BAKU), 1.5); } while (Math.abs(to.lat - from.lat) + Math.abs(to.lon - from.lon) < 0.03);
  } else if (Math.random() < 0.5) {
    from = near(pick(BAKU), 1.5);
    const city = pick(CITIES);
    to = { ...near(city, 2), name: `${city[0]}, ${pick(STREETS)} ${Math.ceil(rnd(1, 120))}` };
  } else {
    const city = pick(CITIES);
    from = { ...near(city, 2), name: `${city[0]}, ${pick(STREETS)} ${Math.ceil(rnd(1, 120))}` };
    to = near(pick(BAKU), 1.5);
  }
  const tons = Math.max(1, Math.round(rnd(0.25, 0.9) * maxTons));
  const pickupFrom = new Date(Date.now() + rnd(10, 180) * 60_000);
  pickupFrom.setSeconds(0, 0);
  const o = {
    customerName: pick(CUSTOMERS),
    contactName: pick(['Elvin', 'Aysel', 'Rəşad', 'Nigar', 'Tural', 'Günay']) + ' (demo)',
    contactPhone: `+99450${String(1000000 + Math.floor(Math.random() * 8999999)).slice(0, 7)}`,
    referenceNo: `DEMO-${Date.now().toString(36).toUpperCase()}-${i + 1}`,
    pickupAddress: from.name, pickupLat: +from.lat.toFixed(5), pickupLon: +from.lon.toFixed(5),
    destAddress: to.name, lat: +to.lat.toFixed(5), lon: +to.lon.toFixed(5),
    pickupFrom: pickupFrom.toISOString(),
    cargoType, tons, cargoDescription: pick(c.text),
    urgent: Math.random() < 0.15,
    specialInstructions: 'Demo sifariş (create-orders.mjs)',
  };
  if (c.temp) { o.tempMin = c.temp[0]; o.tempMax = c.temp[1]; }
  return o;
}

async function main() {
  const rl = createInterface({ input: stdin, output: stdout });
  const email = env.ADMIN_EMAIL || await rl.question('Admin e-poçtu: ');
  const password = env.ADMIN_PASSWORD || await rl.question('Admin parolu: ');
  let token;
  try {
    token = (await http('POST', '/staff/login', { body: { email, password } })).data.token;
  } catch (e) {
    if (e.status !== 428) fail(`giriş alınmadı: ${e.message}`);
    const code = await rl.question('2FA kodu: ');
    token = (await http('POST', '/staff/login', { body: { email, password, code } })).data.token;
  }
  rl.close();

  // Sistemdəki maşınlar: hansı yük növləri və tonajlar daşına bilər
  const trucks = [];
  for (let page = 0; page < 20; page += 1) {
    const { data } = await http('GET', `/truck?page=${page}&size=100`, { token });
    if (!data?.length) break;
    trucks.push(...data);
    if (data.length < 100) break;
  }
  const usable = trucks.filter((t) => t.status !== 'OUT_OF_SERVICE');
  if (!usable.length) fail('sistemdə maşın yoxdur');
  const options = Object.entries(CARGO)
    .map(([type, c]) => {
      const fits = usable.filter((t) => c.trucks.includes(t.type));
      return fits.length ? { type, count: fits.length, maxTons: Math.min(...fits.map((t) => t.capacityTons)) } : null;
    })
    .filter(Boolean);
  // Çəki: maşın sayına görə (quru yük maşını çoxdursa, quru yük də çox olur)
  const weighted = options.flatMap((o) => Array(o.count).fill(o));
  console.log(`\n${usable.length} maşın · yük növləri: ${options.map((o) => `${o.type} (${o.count})`).join(', ')}`);
  console.log(`${COUNT} sifariş yaradılır (≈${Math.round(LOCAL_SHARE * 100)}% Bakı ətrafı) → ${API}\n`);

  let ok = 0;
  for (let i = 0; i < COUNT; i += 1) {
    const o = pick(weighted);
    const body = makeOrder(o.type, o.maxTons, i);
    try {
      const { data } = await http('POST', '/order', { token, body, headers: { 'Idempotency-Key': randomUUID() } });
      ok += 1;
      console.log(`✓ ${String(data.orderNo || data.id).padEnd(16)} ${o.type.padEnd(15)} ${String(body.tons).padStart(3)} t · ${body.pickupAddress} → ${body.destAddress}`);
    } catch (e) {
      console.log(`✖ ${i + 1}: ${e.message}`);
    }
  }
  console.log(`\nHazırdır: ${ok}/${COUNT} sifariş. Dispetçer tətbiqində maşın təyin edin və ya avtopilotu yandırın.`);
}

main().catch((e) => fail(e.message));
