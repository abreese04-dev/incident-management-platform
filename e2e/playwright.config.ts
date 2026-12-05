import { defineConfig, devices } from '@playwright/test';

const baseURL = process.env.E2E_BASE_URL ?? 'http://localhost:8088';

/**
 * The README screenshot project is opt-in: `npx playwright test` skips it,
 * `npx playwright test --project=screenshots` (or `npm run screenshots`) runs it.
 * The flag is stored in the environment so worker processes see the same project list.
 */
if (process.argv.some((a) => a.includes('screenshots'))) {
  process.env.E2E_SCREENSHOTS = '1';
}
const withScreenshots = process.env.E2E_SCREENSHOTS === '1';

// CI uses the bundled Chromium. Locally, E2E_CHROME_CHANNEL=chrome falls back to the installed Chrome.
const channel = process.env.E2E_CHROME_CHANNEL || undefined;
const browserUse = { ...devices['Desktop Chrome'], channel };

export default defineConfig({
  testDir: './tests',
  outputDir: './test-results',
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 1 : 0,
  // Every test creates its own data, so parallelism is safe. Keep it modest: the stack runs on one machine.
  workers: process.env.CI ? 2 : 3,
  timeout: 45_000,
  expect: { timeout: 10_000 },
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL,
    trace: 'on-first-retry',
    screenshot: 'only-on-failure',
    actionTimeout: 10_000,
    navigationTimeout: 20_000,
  },
  projects: [
    {
      name: 'setup',
      testMatch: /auth\.setup\.ts/,
      use: browserUse,
    },
    {
      name: 'chromium',
      dependencies: ['setup'],
      testMatch: /.*\.spec\.ts/,
      testIgnore: /screenshots\.spec\.ts/,
      use: browserUse,
    },
    ...(withScreenshots
      ? [
          {
            name: 'screenshots',
            dependencies: ['setup'],
            testMatch: /screenshots\.spec\.ts/,
            // One spec file, so Playwright runs it in a single worker, one test at a time.
            fullyParallel: false,
            use: browserUse,
          },
        ]
      : []),
  ],
});
