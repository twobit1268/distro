import { defineConfig, devices } from '@playwright/test'

/**
 * Runs against the real stack (docker compose or kind), not mocks: the point of this layer is to
 * prove the services, Kafka, the databases, the SSE stream and the UI work together.
 * Start the stack with the odds simulator off so prices only move when a test moves them:
 *   ODDS_SIMULATOR_ENABLED=false docker compose up -d --build --wait
 */
export default defineConfig({
  testDir: './tests',
  timeout: 60_000,
  expect: { timeout: 15_000 },
  fullyParallel: true,
  workers: process.env.CI ? 2 : 4,
  retries: process.env.CI ? 1 : 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : [['list']],
  use: {
    baseURL: process.env.BASE_URL ?? 'http://localhost:3000',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
})
