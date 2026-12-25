import { buildChrome } from '../bundling/chrome.mjs';
const origin = process.argv.find((arg) => arg.startsWith('--api-origin='))?.slice('--api-origin='.length) ?? process.env.AUTHBOX_API_ORIGIN;
const edition = process.argv.includes('--standalone') ? 'standalone' : 'service';
const result = await buildChrome({ origin: origin ?? '', edition, ...(edition === 'standalone' ? { directory: 'dist/chrome-standalone' } : {}) });
console.log(JSON.stringify({ directory: result.directory, edition, extensionId: result.id, origin: result.origin }));
