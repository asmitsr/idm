'use strict';
// Shared by popup.html and sidepanel.html (Chrome/Edge + Firefox builds).
//
// Two very different isolation stories, kept honest in the UI:
// - Firefox: REAL isolation. Each provider gets its own container
//   (contextualIdentities); cookies/storage are separate per container, so
//   several accounts of one provider stay signed in at once. The "+" button
//   creates an extra container ("Muse 2", ...) for another account.
// - Chrome/Edge: NO containers exist. Tab groups are visual labels only —
//   every tab shares the profile's cookies, so a second account of the same
//   provider overwrites the first login. Real isolation there needs the
//   desktop app (Electron partitions) or separate Chrome profiles.
const PROVIDERS = [
  { id: 'muse',       name: 'Muse',       url: 'https://muse.ai/',            color: 'purple' },
  { id: 'chatgpt',    name: 'ChatGPT',    url: 'https://chatgpt.com/',            color: 'green' },
  { id: 'claude',     name: 'Claude',     url: 'https://claude.ai/',              color: 'orange' },
  { id: 'gemini',     name: 'Gemini',     url: 'https://gemini.google.com/',      color: 'blue' },
  { id: 'deepseek',   name: 'DeepSeek',   url: 'https://chat.deepseek.com/',      color: 'cyan' },
  { id: 'grok',       name: 'Grok',       url: 'https://grok.com/',               color: 'grey' },
  { id: 'manus',      name: 'Manus',      url: 'https://manus.im/',               color: 'pink' },
  { id: 'perplexity', name: 'Perplexity', url: 'https://www.perplexity.ai/',      color: 'yellow' },
  { id: 'whatsapp',   name: 'WhatsApp',   url: 'https://web.whatsapp.com/',       color: 'green' },
  { id: 'telegram',   name: 'Telegram',   url: 'https://web.telegram.org/',       color: 'blue' },
];

// Firefox exposes promise-based `browser.*`; Chrome only `chrome.*`.
const hubApi = globalThis.browser ?? globalThis.chrome;
const hasContainers = !!(hubApi && hubApi.contextualIdentities);

// Chrome tab-group colours -> Firefox container colours (different enums).
const CONTAINER_COLORS = { cyan: 'turquoise', grey: 'toolbar' };
const containerColor = (provider) =>
  CONTAINER_COLORS[provider.color] || provider.color;

// --- Firefox containers ---------------------------------------------------
// storage.local remembers provider -> [cookieStoreId, ...] (ids only, no
// cookies/passwords). Stored ids are re-validated: a container the user
// deleted in Firefox settings is recreated instead of failing.
async function storedContainerIds(provider) {
  if (!hubApi.storage) return [];
  const key = `containers:${provider.id}`;
  const data = await hubApi.storage.local.get(key);
  return Array.isArray(data[key]) ? data[key] : [];
}

async function saveContainerIds(provider, ids) {
  if (hubApi.storage) {
    await hubApi.storage.local.set({ [`containers:${provider.id}`]: ids });
  }
}

async function containerFor(provider, newAccount) {
  const existing = await hubApi.contextualIdentities.query({});
  const alive = new Set(existing.map((c) => c.cookieStoreId));
  let ids = (await storedContainerIds(provider)).filter((id) => alive.has(id));
  if (!ids.length) {
    // Adopt a same-named container the user already made, if there is one.
    const adopted = existing.find((c) => c.name === provider.name);
    if (adopted) ids = [adopted.cookieStoreId];
  }
  if (ids.length && !newAccount) {
    await saveContainerIds(provider, ids);
    return ids[0];
  }
  const identity = await hubApi.contextualIdentities.create({
    name: ids.length ? `${provider.name} ${ids.length + 1}` : provider.name,
    color: containerColor(provider),
    icon: 'circle',
  });
  ids.push(identity.cookieStoreId);
  await saveContainerIds(provider, ids);
  return identity.cookieStoreId;
}

// --- Open -----------------------------------------------------------------
// newAccount=true (Firefox "+" button) forces a fresh container = a fresh,
// separately signed-in account. Ignored on Chrome (nothing to isolate with).
async function openProvider(provider, newAccount = false) {
  if (hasContainers) {
    const cookieStoreId = await containerFor(provider, newAccount);
    const tab = await hubApi.tabs.create({ url: provider.url, cookieStoreId });
    return { mode: 'container', cookieStoreId, tabId: tab.id };
  }
  const tab = await hubApi.tabs.create({ url: provider.url });
  try {
    if (!hubApi.tabGroups) return { mode: 'tab', tabId: tab.id };
    const groups = await hubApi.tabGroups.query({ title: provider.name });
    const sameWindow = groups.find((g) => g.windowId === tab.windowId);
    if (sameWindow) {
      await hubApi.tabs.group({ tabIds: [tab.id], groupId: sameWindow.id });
    } else {
      const groupId = await hubApi.tabs.group({ tabIds: [tab.id] });
      await hubApi.tabGroups.update(groupId, {
        title: provider.name,
        color: provider.color,
      });
    }
  } catch (err) {
    // Tab groups are cosmetic; never block opening the page because of them.
    console.warn('tab group failed:', err);
  }
  return { mode: 'tab-group', tabId: tab.id };
}
