import { defineConfig } from 'vite';
import { svelte } from '@sveltejs/vite-plugin-svelte';
import { readFileSync } from 'node:fs';

// Settings → About shows these: the version from gradle.properties (shared with the server and the
// app) and the commit the image was built from (ANVILFIT_COMMIT, set by the Dockerfile; none in dev).
const version = /^anvilfitVersion=(.+)$/m.exec(readFileSync(new URL('../gradle.properties', import.meta.url), 'utf8'))?.[1]?.trim() ?? 'dev';
const commit = /^[0-9a-f]{7,40}$/i.test(process.env.ANVILFIT_COMMIT ?? '') ? process.env.ANVILFIT_COMMIT!.slice(0, 12).toLowerCase() : null;

// In development the API runs on :8080 (./gradlew :server:runDev); the dev server proxies to it.
export default defineConfig({
  plugins: [svelte()],
  define: { __ANVILFIT_VERSION__: JSON.stringify(version), __ANVILFIT_COMMIT__: JSON.stringify(commit) },
  server: {
    proxy: {
      '/api': 'http://localhost:8080',
      '/health': 'http://localhost:8080',
    },
  },
  build: { outDir: 'dist', sourcemap: true },
});
