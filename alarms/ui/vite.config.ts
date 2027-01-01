import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// The API refuses actions whose Origin does not match the Host, so the proxy must keep the Host:
// the short form ('/api': 'http://…') rewrites it and every action would get a 403.
const backend = { target: 'http://127.0.0.1:8092', changeOrigin: false };

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    proxy: { '/api': backend, '/actuator': backend },
  },
});
