import { readFileSync } from 'node:fs';
import { gzipSync } from 'node:zlib';

const dist = new URL('../target/classes/META-INF/resources/app/', import.meta.url);
const read = file => readFileSync(new URL(file, dist));
const manifest = JSON.parse(read('.vite/manifest.json'));
const sizes = new Map();
for (const { file, css = [] } of Object.values(manifest)) {
  for (const asset of [file, ...css]) {
    if (/\.(js|css)$/.test(asset)) sizes.set(asset, gzipSync(read(asset), { level: 9 }).length);
  }
}
const brandTheme = 'brand/theme.js';
sizes.set(brandTheme, gzipSync(readFileSync(new URL('../../api/src/main/resources/static/brand/theme.js', import.meta.url)), { level: 9 }).length);
console.table([...sizes].map(([chunk, gzipBytes]) => ({ chunk, gzipBytes })));

function closure(key, seen = new Set(), assets = new Set()) {
  if (seen.has(key)) return assets;
  seen.add(key);
  const { file, css = [], imports = [] } = manifest[key];
  for (const asset of [file, ...css]) assets.add(asset);
  for (const dependency of imports) closure(dependency, seen, assets);
  return assets;
}

const shell = closure('index.html');
shell.add(brandTheme);
const total = (files, ext) => [...files].filter(file => file.endsWith(ext)).reduce((sum, file) => sum + sizes.get(file), 0);
const budget = (name, bytes, limit) => {
  console.log(`${name}: ${bytes} / ${limit} B gzip`);
  if (bytes > limit) process.exitCode = 1;
};
const listingRoutes = Object.keys(manifest).filter(key => /\/screens\/listings\/index\.tsx$/.test(key));
const initial = new Set([...shell, ...listingRoutes.flatMap(key => [...closure(key)])]);
budget('Khung + Listing JS', total(initial, '.js'), 120_000);
budget('Khung + Listing CSS', total(initial, '.css'), 25_000);
for (const [key, chunk] of Object.entries(manifest)) {
  if (!chunk.isDynamicEntry || listingRoutes.includes(key)) continue;
  const route = closure(key);
  const extra = new Set([...route].filter(asset => !shell.has(asset)));
  if (key.includes('/listing-edit/')) {
    const all = new Set([...shell, ...route]);
    budget(key, total(all, '.js') + total(all, '.css'), 200_000);
  } else {
    budget(key, total(extra, '.js') + total(extra, '.css'), 60_000);
  }
}
