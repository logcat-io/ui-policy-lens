import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    include: ['test/**/*.test.ts'],
    globalSetup: ['test/globalSetup.ts'],
    testTimeout: 60_000,
    hookTimeout: 120_000,
    // 검사 대기열이 하나라 run을 만드는 파일끼리 겹치면 안 된다.
    fileParallelism: false,
  },
});
