import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Builds into server/public so the Fastify server serves the web client at /olchat/ (and /olchat-api/web/).
// base './' keeps asset URLs relative, so both mount paths work without a rebuild.
export default defineConfig({
  plugins: [react()],
  base: './',
  build: { outDir: '../server/public', emptyOutDir: true, target: 'es2020' },
  // npm run dev: proxy API calls to a local Fastify server (npm run dev in server/)
  server: { proxy: { '/olchat-api': 'http://127.0.0.1:8787' } },
});
