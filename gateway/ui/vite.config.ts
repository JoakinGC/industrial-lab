import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// The API checks the Host, so the proxy keeps the one of the browser: the short form
// ('/api': 'http://…') would replace it, and hide a name that is not allowed.
const backend = { target: 'http://127.0.0.1:8093', changeOrigin: false };

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    proxy: { '/api': backend, '/actuator': backend },
  },
});
