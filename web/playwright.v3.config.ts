import { defineConfig } from '@playwright/test';

/**
 * The layout checks of the v3 sketches: the built bundle served by Vite, every /app-api answer made up in the test. No server, database or sign-in.
 * Build first (`npm run build`), then `npm run e2e:v3`. `LG_V3_SHOTS=1` also writes the pictures of docs/ui-baseline/2026-12-v3-alignment/.
 */
const port = Number(process.env.LG_V3_PORT ?? 4179);

export default defineConfig({
  testDir: 'e2e/v3',
  outputDir: 'target/v3-playwright',
  workers: 1,
  use: {
    baseURL: `http://127.0.0.1:${port}`,
    browserName: 'chromium',
    locale: 'en-US',
    timezoneId: 'UTC',
    reducedMotion: 'reduce',
    serviceWorkers: 'block',
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
    launchOptions: { executablePath: process.env.LG_CHROMIUM_PATH },
  },
  webServer: { command: `npx vite preview --host 127.0.0.1 --port ${port} --strictPort`, url: `http://127.0.0.1:${port}/app/`, reuseExistingServer: false },
});
