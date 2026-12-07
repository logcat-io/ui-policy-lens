import react from '@vitejs/plugin-react';
import { playwright } from '@vitest/browser-playwright';
import { defineConfig } from 'vitest/config';

export default defineConfig({
  plugins: [react()],
  // CSP font-src/img-src가 data:를 허용하지 않는다. 작은 폰트도 파일로 낸다.
  build: { assetsInlineLimit: 0 },
  // Origin 검사를 통과하도록 Host를 바꾸지 않는다.
  server: { proxy: { '/api': { target: 'http://127.0.0.1:8080', changeOrigin: false } } },
  test: {
    include: ['src/**/*.test.{ts,tsx}'],
    browser: { enabled: true, headless: true, // 설치된 Google Chrome을 쓴다. Playwright 번들 chromium을 받았다면 LENS_BROWSER_CHANNEL=chromium.
      provider: playwright({ launchOptions: { channel: process.env.LENS_BROWSER_CHANNEL ?? 'chrome' } }), instances: [{ browser: 'chromium' }] },
  },
});
