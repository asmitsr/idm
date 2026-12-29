'use strict';
// Smoke tests that run without Electron (npm test, also in CI before build).
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { PROVIDERS } = require('../src/providers');

test('10 providers, Muse first, WhatsApp + Telegram included', () => {
  assert.strictEqual(PROVIDERS.length, 10);
  assert.strictEqual(PROVIDERS[0].id, 'muse');
  const ids = PROVIDERS.map((p) => p.id);
  assert.deepStrictEqual(ids, ['muse', 'chatgpt', 'claude', 'gemini',
    'deepseek', 'grok', 'manus', 'perplexity', 'whatsapp', 'telegram']);
  assert.strictEqual(new Set(ids).size, 10, 'ids unique');
  for (const p of PROVIDERS) assert.ok(p.url.startsWith('https://'), p.id);
});

test('main.js keeps per-account partition isolation wiring', () => {
  const main = fs.readFileSync(path.join(__dirname, '..', 'src', 'main.js'), 'utf8');
  // One persistent partition per account id, used as the window session,
  // and sign-in popups forced into that same session.
  assert.match(main, /session\.fromPartition\(`persist:acct-\$\{accountId\}`\)/);
  assert.match(main, /session: ses,/);
  assert.match(main, /overrideBrowserWindowOptions/);
  assert.match(main, /clearStorageData\(\)/); // delete account = wipe login
});
