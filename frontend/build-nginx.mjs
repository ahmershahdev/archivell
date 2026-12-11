import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';

const homepage = readFileSync('dist/index.html', 'utf8');
const structuredData = homepage.match(/<script type="application\/ld\+json">([^<]+)<\/script>/)?.[1];
if (!structuredData) throw new Error('Missing homepage structured data');
const hash = createHash('sha256').update(structuredData).digest('base64');
const config = readFileSync('nginx.conf', 'utf8').replaceAll('ARCHIVELL_JSON_LD_HASH', hash);
writeFileSync('nginx-built.conf', config);
