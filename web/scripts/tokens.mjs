import { readFileSync, writeFileSync } from 'node:fs';

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8');
const design = JSON.parse(read('../../docs/design/tokens.json'));
const brand = read('../../api/src/main/resources/static/brand/tokens.css');
const colors = design.color.tokens;
const themed = [...colors, ...design.shadow.tokens, ...design.overlay.tokens];
const common = [
  ...design.spacing.tokens,
  ...design.radius.tokens,
  ...Object.entries(design.type.families).map(([key, value]) => ({ name: `font-${key}`, value })),
];
const declaration = (name, value) => `  --${name}: ${value};`;

const fonts = [...brand.matchAll(/@font-face \{[^}]+\}/g)]
  .map(match => match[0])
  .filter(rule => /font-weight: (400|600);/.test(rule))
  .map(rule => rule.replaceAll("url('fonts/", "url('/brand/fonts/"));
const block = (selector, tokens) => `${selector} {\n${tokens.join('\n')}\n}`;
const darkTokens = ['  color-scheme: dark;', ...themed.map(({ name, value }) => declaration(name, value.dark))];
const css = [
  '/* Sinh từ docs/design/tokens.json bằng npm run gen:tokens. */',
  ...fonts,
  block(':root', [
    '  color-scheme: light;',
    ...themed.map(({ name, value }) => declaration(name, value.light)),
    ...common.map(({ name, value }) => declaration(name, value)),
  ]),
  `@media (prefers-color-scheme: dark) {
${block(':root', darkTokens)}
}`,
  block('@theme inline', colors.map(({ name }) => declaration(`color-${name}`, `var(--${name})`))),
].join('\n\n') + '\n';

const output = new URL('../src/styles/tokens.css', import.meta.url);
if (process.argv.includes('--check')) {
  // A Windows checkout with autocrlf stores the file with CRLF; the content is what the check compares.
  if (readFileSync(output, 'utf8').replaceAll('\r\n', '\n') !== css) throw new Error('Chạy npm run gen:tokens rồi commit tokens.css.');
  const light = brand.match(/:root\s*\{([^}]+)\}/)?.[1];
  const dark = brand.match(/@media screen and \(prefers-color-scheme: dark\)\s*\{\s*:root\s*\{([^}]+)\}/)?.[1];
  for (const { name, value } of common) {
    if (!light?.includes(declaration(name, value).trim())) {
      throw new Error(`Token lệch static/brand/tokens.css: ${name}`);
    }
  }
  for (const { name, value } of themed) {
    if (!light?.includes(declaration(name, value.light).trim()) ||
        !dark?.includes(declaration(name, value.dark).trim())) {
      throw new Error(`Token lệch static/brand/tokens.css: ${name}`);
    }
  }
} else {
  writeFileSync(output, css);
}
