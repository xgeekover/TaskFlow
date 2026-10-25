/// <reference types="vitest/config" />
import { fileURLToPath } from 'node:url';

import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

/**
 * Spring Boot API (decision-log D-003). The browser only ever calls the relative
 * path `/api/v1` on its own origin; the dev server (and `vite preview`, which
 * inherits `server.proxy`) forwards it here. No absolute API URL reaches the bundle.
 */
const API_PROXY_TARGET = 'http://localhost:8090';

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
  },
});
