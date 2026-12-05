import { defineConfig } from 'vitest/config';
import tailwindcss from '@tailwindcss/vite';

const backend = 'http://localhost:8080';

export default defineConfig({
  base: '/app/',
  plugins: [tailwindcss(), {
    name: 'keep-variant-grid-lazy',
    apply: 'build',
    generateBundle(_options, bundle) {
      const visited = new Set<string>();
      const check = (file: string) => {
        if (visited.has(file)) return;
        visited.add(file);
        const chunk = bundle[file];
        if (chunk?.type !== 'chunk') return;
        const gridModule = Object.keys(chunk.modules).find(id =>
          id.endsWith('/ui/VariantGrid.tsx') || /\/@tanstack\/(react-table|table-core)\//.test(id));
        if (gridModule) this.error(`VariantGrid must stay outside the initial bundle (${file})`);
        chunk.imports.forEach(check);
      };
      for (const output of Object.values(bundle)) {
        if (output.type === 'chunk' && (output.isEntry || output.facadeModuleId?.endsWith('/screens/listings/index.tsx'))) {
          check(output.fileName);
        }
      }
    },
  }],
  // Files such as fonts are served by Spring at their canonical same-origin URLs.
  publicDir: false,
  server: {
    proxy: Object.fromEntries(['/app-api', '/login', '/logout', '/console', '/brand'].map(path => [path, backend])),
  },
  build: {
    outDir: 'target/classes/META-INF/resources/app',
    emptyOutDir: true,
    manifest: true,
    target: ['chrome111', 'edge111', 'firefox128', 'safari16.4'],
  },
  test: { environment: 'jsdom', exclude: ['e2e/**', 'node_modules/**', 'target/**'] },
});
