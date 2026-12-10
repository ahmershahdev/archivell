import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    proxy: Object.fromEntries(['/api', '/swagger-ui', '/v3/api-docs'].map(path => [path, 'http://localhost:8080'])),
  },
});
