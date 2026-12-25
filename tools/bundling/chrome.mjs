import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, writeFile, copyFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { build } from 'esbuild';

const STANDALONE_KEY = 'MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA2cSLxCwYWszC9IzhPVTJNNOgd8gVQ5aiVZwvHfet9Gfxl1ayfDefl24ow5izIYXBODGScDlH36xLwDJLOZfmR9GU11cVbwyPJ7O53T+YHRHSCOcMLwkvndlDMw/09Am5EhuEpixyPK2YoI1Ue/2x1hAK4rQgZjrOfqFd01b7fQZ1axOTJAoyDoW/8sqNoMGG0Xbphecok7ndQMTdc/fGg7O1L6N8Rim1+Oxm48ZLSSwgGeIw8Eyz94OBhsKCYdTgqLOx86cvUJ6EFSwSmOi79Aak6Npaca/HsPjUNfAHdV6N5ETT0UlMReK2YiXtU4KVaLgjv0xlOLw+WwtRb5dWVQIDAQAB';

export async function buildChrome({ directory = 'dist/chrome', origin = 'https://api.example.invalid', workerEntry = 'apps/chrome/src/background.mjs', edition = 'service' } = {}) {
  assert.ok(['service', 'standalone'].includes(edition));
  const manifest = JSON.parse(await readFile('apps/chrome/manifest.json', 'utf8'));
  if (edition === 'standalone') {
    origin = ''; delete manifest.host_permissions; manifest.key = STANDALONE_KEY; manifest.name = 'AuthBox 独立版';
    manifest.description = '不登录、不联网，在浏览器本地加密保存并显示两步验证码。';
  } else if (origin) {
    const url = new URL(origin);
    assert.ok(url.protocol === 'https:' && url.origin === origin);
    manifest.host_permissions = [`https://${url.hostname}/*`];
  } else { delete manifest.host_permissions; manifest.optional_host_permissions = ['https://*/*']; }
  manifest.content_security_policy.extension_pages = manifest.content_security_policy.extension_pages.replaceAll('https://api.example.invalid', edition === 'standalone' ? "'none'" : origin || 'https:');
  const output = resolve(directory); await mkdir(output, { recursive: true });
  await build({ entryPoints: { background: workerEntry, ui: 'apps/chrome/src/ui.mjs' }, outdir: output,
    bundle: true, format: 'esm', platform: 'browser', target: 'chrome116', legalComments: 'inline',
    define: { AUTHBOX_API_ORIGIN: JSON.stringify(origin), AUTHBOX_EDITION: JSON.stringify(edition) } });
  await writeFile(resolve(output, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
  for (const name of ['index.html', 'style.css']) await copyFile(`apps/chrome/${name}`, resolve(output, name));
  for (const name of ['LICENSE', 'THIRD-PARTY-NOTICES.txt']) await copyFile(name, resolve(output, name));
  const id = createHash('sha256').update(Buffer.from(manifest.key, 'base64')).digest('hex').slice(0, 32)
    .replace(/[0-9a-f]/g, (value) => String.fromCharCode(97 + parseInt(value, 16)));
  return { directory: output, id, origin, manifest, edition };
}
