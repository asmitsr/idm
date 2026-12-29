'use strict';
// Behaviour tests for providers.js with mocked chrome/browser APIs.
// Run: node --test "test/*.test.js"   (no browser needed)
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const source = fs.readFileSync(path.join(__dirname, '..', 'providers.js'), 'utf8');

function load(globals) {
  const ctx = vm.createContext({ console, ...globals });
  vm.runInContext(source + '\n;globalThis.__x = { PROVIDERS, openProvider, hasContainers };', ctx);
  return ctx.__x;
}

test('10 providers, Muse first, WhatsApp + Telegram included', () => {
  const { PROVIDERS } = load({ chrome: { tabs: {} } });
  assert.strictEqual(JSON.stringify(PROVIDERS.map((p) => p.id)),
    JSON.stringify(['muse', 'chatgpt', 'claude', 'gemini', 'deepseek',
      'grok', 'manus', 'perplexity', 'whatsapp', 'telegram']));
});

test('Chrome: opens tab and reuses/creates a labelled tab group', async () => {
  const calls = [];
  const chrome = {
    tabs: {
      create: async (o) => { calls.push(['create', o]); return { id: 7, windowId: 1 }; },
      group: async (o) => { calls.push(['group', o]); return 42; },
    },
    tabGroups: {
      query: async () => [],
      update: async (id, o) => calls.push(['update', id, o]),
    },
  };
  const { PROVIDERS, openProvider, hasContainers } = load({ chrome });
  assert.strictEqual(hasContainers, false);
  const res = await openProvider(PROVIDERS[0]);
  assert.strictEqual(res.mode, 'tab-group');
  assert.strictEqual(JSON.stringify(calls[0]),
    JSON.stringify(['create', { url: 'https://muse.ai/' }]));
  assert.strictEqual(JSON.stringify(calls[2]),
    JSON.stringify(['update', 42, { title: 'Muse', color: 'purple' }]));
});

function firefoxMock() {
  const store = {};
  let seq = 0;
  const identities = [];
  const tabs = [];
  const browser = {
    contextualIdentities: {
      query: async () => identities.slice(),
      create: async (o) => {
        const id = { cookieStoreId: `firefox-container-${++seq}`, ...o };
        identities.push(id);
        return id;
      },
    },
    storage: { local: {
      get: async (k) => ({ [k]: store[k] }),
      set: async (o) => Object.assign(store, o),
    } },
    tabs: { create: async (o) => { tabs.push(o); return { id: tabs.length }; } },
  };
  return { browser, identities, tabs, store };
}

test('Firefox: container per provider, reused; + makes a separate account', async () => {
  const { browser, identities, tabs } = firefoxMock();
  const { PROVIDERS, openProvider, hasContainers } = load({ browser });
  assert.strictEqual(hasContainers, true);

  const a = await openProvider(PROVIDERS[0]);           // Muse
  const b = await openProvider(PROVIDERS[0]);           // Muse again
  const c = await openProvider(PROVIDERS[0], true);     // Muse, 2nd account
  const w = await openProvider(PROVIDERS[8]);           // WhatsApp

  assert.strictEqual(a.mode, 'container');
  assert.strictEqual(a.cookieStoreId, b.cookieStoreId, 'same container reused');
  assert.notStrictEqual(c.cookieStoreId, a.cookieStoreId, 'new account = new container');
  assert.notStrictEqual(w.cookieStoreId, a.cookieStoreId);
  assert.strictEqual(JSON.stringify(identities.map((i) => i.name)),
    JSON.stringify(['Muse', 'Muse 2', 'WhatsApp']));
  assert.strictEqual(identities[0].color, 'purple');
  assert.strictEqual(tabs[0].cookieStoreId, a.cookieStoreId);
  assert.strictEqual(tabs[0].url, 'https://muse.ai/');
});

test('Firefox: deleted container is recreated, colour enum mapped', async () => {
  const { browser, identities } = firefoxMock();
  const { PROVIDERS, openProvider } = load({ browser });
  const deepseek = PROVIDERS.find((p) => p.id === 'deepseek'); // cyan -> turquoise
  const first = await openProvider(deepseek);
  identities.length = 0; // user deleted the container in Firefox settings
  const second = await openProvider(deepseek);
  assert.notStrictEqual(second.cookieStoreId, first.cookieStoreId);
  assert.strictEqual(identities[0].color, 'turquoise');
  assert.strictEqual(identities[0].name, 'DeepSeek');
});
