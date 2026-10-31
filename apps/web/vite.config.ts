/// <reference types="vitest/config" />
import { fileURLToPath } from 'node:url';

import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

/**
 * Spring Boot API (decision-log D-003). The browser only ever calls the relative
 * path `/api/v1` on its own origin; the dev server (and `vite preview`, which
 * inherits `server.proxy`) forwards it here. No absolute API URL reaches the bundle.
 * `TASKFLOW_API_PROXY_TARGET` forwards to another API instead — the E2E stack's own
 * API on 8091 (D-058); unset or empty, it is the development API.
 */
const API_PROXY_TARGET = process.env['TASKFLOW_API_PROXY_TARGET'] || 'http://localhost:8090';

export default defineConfig({
  plugins: [react()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      '/api': { target: API_PROXY_TARGET },
    },
  },
  preview: {
    port: 4173,
  },
  build: {
    rolldownOptions: {
      output: {
        codeSplitting: {
          groups: [
            // React and the router are always loaded and change far less often than app code, so a
            // separate chunk stays cached across deployments. Libraries used only by lazily loaded
            // pages are deliberately not grouped here: that would pull them into the initial load.
            { name: 'vendor-react', test: /[\\/]node_modules[\\/](react|react-dom|react-router|scheduler)[\\/]/ },
          ],
        },
      },
    },
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./tests/setup.ts'],
    include: ['tests/**/*.test.{ts,tsx}'],
    restoreMocks: true,
    unstubGlobals: true,
    // Vitest 5 caches transformed modules on disk by default, keyed by file content. An `import.meta.glob` result is
    // baked into that output, so after adding a file the cached test still sees the old directory listing: the
    // ko/en key check (tests/i18n/keys.test.ts) missed new namespaces and the test-location guard (G-02) would miss
    // new misplaced tests. Both must see the real file system, so the cache stays off (measured 2026-10-25: the full
    // suite takes about 6 s with or without it).
    fsModuleCache: false,
  },
});
