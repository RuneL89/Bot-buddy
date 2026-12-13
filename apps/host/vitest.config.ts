import { defineConfig } from 'vitest/config';

// The gate must be stable on a loaded machine: the suites' beforeAll hooks dynamically
// import the whole server dependency graph and lose the default 10 s hook timeout under
// 25-worker parallel load (recurring gmail-watch HookTimeoutError, vault W2/V-07 verifier
// advisories). Explicit timeouts keep every test's own budget untouched while the hook
// gets headroom; assertions still decide pass/fail.
export default defineConfig({
  test: {
    hookTimeout: 60_000,
    testTimeout: 30_000,
  },
});
