import { defineConfig } from 'vitest/config';
import tailwindcss from '@tailwindcss/vite';

const backend = 'http://localhost:8080';

export default defineConfig({
  base: '/app/',
  plugins: [tailwindcss()],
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
