import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, readFile, rm, writeFile } from 'node:fs/promises';

const host = process.argv.find((arg) => arg.startsWith('--host='))?.slice('--host='.length);
const dryRun = process.argv.includes('--dry-run');
assert.match(host ?? '', /^[a-z0-9-]+(\.[a-z0-9-]+)+$/, '用法：npm run deploy:api -- --host=<域名> [--dry-run]');
for (const name of ['CLOUDFLARE_ACCOUNT_ID', 'CLOUDFLARE_API_TOKEN', 'GOOGLE_OAUTH_CLIENT_ID', 'GOOGLE_OAUTH_CLIENT_SECRET', 'GOOGLE_REGISTRATION_EMAILS']) assert.ok(process.env[name], `缺少 ${name}`);
const emails = JSON.parse(process.env.GOOGLE_REGISTRATION_EMAILS);
assert.ok(Array.isArray(emails) && emails.length > 0 && emails.every((email) => typeof email === 'string' && email === email.toLowerCase()));

const origin = `https://${host}`;
const directory = '.cache/api/production';
const run = (args) => {
  const result = spawnSync(process.execPath, args, { stdio: 'inherit' });
  assert.equal(result.status, 0, `${args[0]} 失败`);
};
const wrangler = (...args) => run(['node_modules/wrangler/bin/wrangler.js', ...args, '--config', `${directory}/wrangler.json`]);

run(['tools/api/build.mjs']);
run(['tools/api/check-production.mjs']);
await mkdir(directory, { recursive: true });
const base = JSON.parse(await readFile('services/api/wrangler.json', 'utf8'));
const chromeKey = JSON.parse(await readFile('apps/chrome/manifest.json', 'utf8')).key;
const chromeOrigin = 'chrome-extension://' + createHash('sha256').update(Buffer.from(chromeKey, 'base64')).digest('hex').slice(0, 32)
  .replace(/[0-9a-f]/g, (value) => String.fromCharCode(97 + parseInt(value, 16)));
await writeFile(`${directory}/wrangler.json`, `${JSON.stringify({ ...base, $schema: undefined, main: '../../../dist/api/worker.mjs',
  routes: [{ pattern: host, custom_domain: true }],
  vars: { ...base.vars, API_ORIGIN: origin, CLIENT_ORIGINS: JSON.stringify([chromeOrigin]), GOOGLE_OAUTH_CLIENT_ID: process.env.GOOGLE_OAUTH_CLIENT_ID } }, null, 2)}\n`);
if (dryRun) {
  wrangler('deploy', '--dry-run', '--outdir', `${directory}/dry-run`);
  console.log(JSON.stringify({ dryRun: true, origin, chromeOrigin, allowedEmails: emails.length }));
} else {
  wrangler('deploy');
  const secrets = `${directory}/secrets.json`;
  try {
    await writeFile(secrets, JSON.stringify({ GOOGLE_OAUTH_CLIENT_SECRET: process.env.GOOGLE_OAUTH_CLIENT_SECRET, GOOGLE_REGISTRATION_EMAILS: JSON.stringify(emails) }));
    wrangler('secret', 'bulk', secrets);
  } finally { await rm(secrets, { force: true }); }
  const health = await fetch(`${origin}/health`, { signal: AbortSignal.timeout(30000) });
  assert.deepEqual(await health.json(), { service: 'authbox-api', protocol: 1 });
  const google = await fetch(`${origin}/v1/auth/google/status`, { signal: AbortSignal.timeout(30000) });
  assert.deepEqual(await google.json(), { enabled: true });
  console.log(JSON.stringify({ deployed: true, origin, googleEnabled: true, allowedEmails: emails.length }));
}
