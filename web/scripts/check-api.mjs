import { execFileSync } from 'node:child_process';
import { mkdirSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

// Generates the types again and compares them with the committed file. A Windows checkout with autocrlf stores the
// committed file with CRLF, so the comparison ignores line endings (openapi-typescript --check compares the bytes).
const spec = fileURLToPath(new URL('../src/api/app-api.json', import.meta.url));
const committed = fileURLToPath(new URL('../src/api/app-api.d.ts', import.meta.url));
const scratch = fileURLToPath(new URL('../target/check/', import.meta.url));
const generated = scratch + 'app-api.d.ts';
mkdirSync(scratch, { recursive: true });
execFileSync(process.execPath, [
  fileURLToPath(new URL('../node_modules/openapi-typescript/bin/cli.js', import.meta.url)),
  spec, '--properties-required-by-default', '-o', generated,
], { stdio: 'ignore' });
const normal = file => readFileSync(file, 'utf8').replaceAll('\r\n', '\n');
if (normal(generated) !== normal(committed)) {
  console.error('Chạy npm run gen:api rồi commit app-api.d.ts.');
  process.exitCode = 1;
}
