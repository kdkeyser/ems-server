import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// `npm run dev` serves the pages itself and forwards everything else to a locally running EMS server.
const server = 'http://localhost:8080';

export default defineConfig({
  plugins: [react()],
  server: {
    proxy: Object.fromEntries(
      ['/api', '/status', '/status-ws', '/history', '/ocpp-ui', '/config-ui'].map((path) => [path, { target: server, ws: true }]),
    ),
  },
  test: { environment: 'jsdom', restoreMocks: true, unstubGlobals: true },
});
