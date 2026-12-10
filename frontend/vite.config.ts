import { fileURLToPath } from 'node:url';
import { readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

const configuredUrl = process.env.ARCHIVELL_SITE_URL?.trim();
const site = new URL(configuredUrl || 'http://localhost:8080');

if (configuredUrl && (site.protocol !== 'https:' || site.username || site.password ||
    site.pathname !== '/' || site.search || site.hash || !/^[a-z0-9.-]+$/i.test(site.hostname))) {
  throw new Error('ARCHIVELL_SITE_URL must be a public HTTPS origin with no path');
}

export default defineConfig({
  plugins: [
    react(),
    {
      name: 'archivell-discovery',
      transformIndexHtml(html) {
        return html.replaceAll('%%ARCHIVELL_ORIGIN%%', site.origin)
          .replaceAll('%%ARCHIVELL_ROBOTS%%', configuredUrl ? 'index,follow' : 'noindex,nofollow');
      },
      generateBundle() {
        const emit = (fileName: string, source: string) => this.emitFile({ type: 'asset', fileName, source });
        const worker = readFileSync(new URL('./offline-worker.js', import.meta.url), 'utf8');
        const hash = createHash('sha256').update(worker);
        for (const asset of ['offline.html', 'offline.js', 'site.css', 'archivell.svg']) {
          hash.update(readFileSync(new URL(`./public/${asset}`, import.meta.url)));
        }
        emit('offline-worker.js', worker.replace('%%BUILD_ID%%', hash.digest('hex').slice(0, 16)));
        emit('robots.txt', configuredUrl
          ? `User-agent: *\nDisallow: /api/\nDisallow: /swagger-ui/\nDisallow: /v3/api-docs\nSitemap: ${site.origin}/sitemap.xml\n`
          : 'User-agent: *\nDisallow: /\n');
        emit('sitemap.xml', `<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"><url><loc>${site.origin}/</loc></url></urlset>\n`);
        emit('llms.txt', `# Archivell\n\n> Self-hosted document management with version history, access control, search, and an audit trail.\n\n## Documentation\n\n- [Product overview](${site.origin}/)\n- [Full product reference](${site.origin}/llms-full.txt)\n`);
      },
    },
  ],
  build: {
    rollupOptions: {
      input: {
        home: fileURLToPath(new URL('./index.html', import.meta.url)),
        workspace: fileURLToPath(new URL('./workspace/index.html', import.meta.url)),
      },
    },
  },
  server: {
    proxy: Object.fromEntries(['/api', '/swagger-ui', '/v3/api-docs'].map(path => [path, 'http://localhost:8080'])),
  },
});
