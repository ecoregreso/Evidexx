import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';
import { VitePWA } from 'vite-plugin-pwa';
const root = path.dirname(fileURLToPath(import.meta.url));
export default defineConfig({
  root, base: '/offline-vault/',
  plugins: [react(), tailwindcss(), VitePWA({
    registerType: 'prompt',
    manifest: {
      id: '/offline-vault/', name: 'EVIDDEX Encrypted Offline Vault', short_name: 'EVIDDEX Vault',
      start_url: '/offline-vault/', scope: '/offline-vault/', display: 'standalone',
      theme_color: '#0a0a0a', background_color: '#0a0a0a',
      icons: [{ src: '/pwa-192x192.png', sizes: '192x192', type: 'image/png' }]
    },
    workbox: { globPatterns: ['**/*.{js,css,html}'] }
  })],
  build: { outDir: path.resolve(root, '../dist/offline-vault'), emptyOutDir: true },
  resolve: { alias: { '@': root } },
  server: { host: '127.0.0.1', port: 3001, hmr: process.env.DISABLE_HMR !== 'true' }
});
