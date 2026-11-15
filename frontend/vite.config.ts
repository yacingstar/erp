/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    // Calls to /api are forwarded to the Spring Boot backend.
    proxy: { '/api': 'http://localhost:8080' },
  },
  test: {
    // a simulated browser (window, document, localStorage) for the tests
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    // Windows: when the terminal is in "d:\..." (lower-case drive letter, e.g. VS Code opened on d:\CODE\erp), the
    // default pool ('forks') loads Vitest twice and every test file fails with "Vitest failed to find the runner".
    // The 'vmThreads' pool does not have this problem (checked with Vitest 5.1.0, from d:\ and D:\).
    pool: 'vmThreads',
    // The first test of a file that renders antd (Table, Drawer, Tabs...) is slow in jsdom, and slower when all the
    // test files run in parallel: 5 s (the default) was sometimes not enough.
    testTimeout: 30_000,
    // With one worker per CPU (12 here) the 25 antd-heavy files starve each other and the first test of many files
    // took 30 to 140 s (timeouts, report 21). Two workers run the whole suite green in a few minutes.
    maxWorkers: 2,
  },
})
