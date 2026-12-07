#!/usr/bin/env node
// Frontend ↔ backend kontrakt yoxlaması.
// İstifadə: node scripts/check-contract.mjs ../freight-dispatch-frontend
// Frontenddəki (apps/*, shared/) hər api/customerApi/driverApi/publicApi çağırışı backend controller-lərində
// eyni metod + yol ilə olmalıdır. Uyğunsuzluq varsa exit code 1.
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, resolve } from 'node:path';

const backend = resolve(new URL('..', import.meta.url).pathname);
const frontend = resolve(process.argv[2] || join(backend, '..', 'freight-dispatch-frontend'));

const walk = (dir, ext) => readdirSync(dir).flatMap((n) => {
  const p = join(dir, n);
  if (n === 'node_modules' || n === 'dist' || n === 'target') return [];
  return statSync(p).isDirectory() ? walk(p, ext) : ext.some((e) => p.endsWith(e)) ? [p] : [];
});

// ---- backend: @RequestMapping + @Get/Post/Put/Delete/PatchMapping
const routes = new Set();
for (const f of walk(join(backend, 'src/main/java'), ['Controller.java'])) {
  const src = readFileSync(f, 'utf8');
  const base = (src.match(/@RequestMapping\(\s*"([^"]*)"/) || [, ''])[1];
  for (const m of src.matchAll(/@(Get|Post|Put|Delete|Patch)Mapping(?:\(\s*(?:value\s*=\s*)?"([^"]*)"\s*\))?/g)) {
    const path = (base + (m[2] || '')).replace(/\{[^}]+\}/g, '{}');
    routes.add(`${m[1].toUpperCase()} ${path}`);
  }
}

// ---- frontend: client.method('/path' | `/path/${x}`)
const calls = [];
for (const f of ['apps', 'shared'].flatMap((d) => walk(join(frontend, d), ['.js', '.jsx']))) {
  const src = readFileSync(f, 'utf8');
  const re = /\b(api|customerApi|driverApi|publicApi|client)\.(get|post|put|delete|patch)\(\s*(['`])([^'`]+)\3/g;
  for (const m of src.matchAll(re)) {
    if (m[4].startsWith('/${scope}/')) continue;   // aşağıda ayrıca
    let path = m[4].replace(/\$\{[^}]+\}/g, '{}');
    // driverApi helper: post(`/driver/orders/${id}/${path}`) → yolları ayrıca yoxlayırıq
    if (path.endsWith('/{}/{}')) continue;
    calls.push({ key: `${m[2].toUpperCase()} /api${path}`, file: f.slice(frontend.length + 1) });
  }
  // DriverOrderDetail: post('accept') kimi qısa çağırışlar
  if (src.includes('/driver/orders/${id}/${path}')) {
    for (const m of src.matchAll(/post\('([a-z]+)'/g)) {
      calls.push({ key: `POST /api/driver/orders/{}/${m[1]}`, file: f.slice(frontend.length + 1) });
    }
  }
  // Bildirişlər və push: `/${scope}/notifications...`, `/${scope}/push/...` — hər üç tətbiq üçün ayrıca yoxlanır
  for (const m of src.matchAll(/client\.(get|post)\(\s*`\/\$\{scope\}(\/(?:notifications|push)[^`]*)`/g)) {
    for (const scope of ['staff', 'customer', 'driver']) {
      calls.push({ key: `${m[1].toUpperCase()} /api/${scope}${m[2]}`, file: f.slice(frontend.length + 1) });
    }
  }
  // OrderCreate: client.post(customerMode ? '/customer/orders' : '/order')
  for (const m of src.matchAll(/client\.post\(\s*\w+\s*\?\s*'([^']+)'\s*:\s*'([^']+)'/g)) {
    calls.push({ key: `POST /api${m[1]}`, file: f.slice(frontend.length + 1) });
    calls.push({ key: `POST /api${m[2]}`, file: f.slice(frontend.length + 1) });
  }
}

const missing = calls.filter((c) => !routes.has(c.key));
const used = new Set(calls.map((c) => c.key));
const unused = [...routes].filter((r) => !used.has(r)).sort();

console.log(`Backend route: ${routes.size}, frontend çağırışı: ${calls.length} (unikal ${used.size})`);
if (unused.length) {
  console.log('\nFrontenddə istifadə olunmayan backend route-ları (məlumat üçün):');
  unused.forEach((r) => console.log('  · ' + r));
}
if (missing.length) {
  console.error('\nXƏTA: backend-də olmayan frontend çağırışları:');
  missing.forEach((c) => console.error(`  ✗ ${c.key}  (${c.file})`));
  process.exit(1);
}
console.log('\n✓ Bütün frontend çağırışları backend-də var.');
