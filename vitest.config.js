import { defineConfig } from 'vitest/config';

// 前端单测：只跑 tests/unit，与 Playwright E2E（npm test）互不干扰。
export default defineConfig({
  test: {
    environment: 'happy-dom',
    include: ['tests/unit/**/*.{test,spec}.{js,ts}'],
  },
});
