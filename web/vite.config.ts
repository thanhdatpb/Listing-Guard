import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vitest/config';
import tailwindcss from '@tailwindcss/vite';
import type { Connect } from 'vite';

const backend = 'http://localhost:8080';
const page = (name: string) => fileURLToPath(new URL(name, import.meta.url));

/** The preview of a listing is a page of its own (ADR-121); Spring serves it at this address, and so do the servers of Vite. */
const previewFrame = ({ middlewares }: { middlewares: Connect.Server }) => {
  middlewares.use((request, _response, next) => {
    if (request.url === '/app/preview-frame') request.url = '/app/preview.html';
    next();
  });
};

export default defineConfig({
  base: '/app/',
  plugins: [tailwindcss(), { name: 'preview-frame-address', configureServer: previewFrame, configurePreviewServer: previewFrame }, {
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
    rollupOptions: { input: [page('index.html'), page('preview.html')] },
    target: ['chrome111', 'edge111', 'firefox128', 'safari16.4'],
  },
  test: { environment: 'jsdom', exclude: ['e2e/**', 'node_modules/**', 'target/**'] },
});
