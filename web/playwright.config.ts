import { defineConfig } from '@playwright/test';

const baseURL = process.env.LG_WEB_E2E_URL ?? 'http://127.0.0.1:8099';
if (!['localhost', '127.0.0.1', '[::1]'].includes(new URL(baseURL).hostname)) {
  throw new Error('Run the app smoke tests against a local synthetic fixture.');
}

export default defineConfig({
  testDir: 'e2e',
  // the layout checks of the v3 sketches need no server: they have their own config
  testIgnore: 'v3/**',
  outputDir: '/tmp/lg-scratch/web-playwright',
  workers: 1,
  use: {
    baseURL,
    browserName: 'chromium',
    launchOptions: { executablePath: process.env.LG_CHROMIUM_PATH },
  },
});
