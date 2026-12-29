'use strict';
// The 10 providers, Muse first. Shared by main.js and the smoke test so the
// list can be verified without launching Electron. Keep in sync with
// extension/providers.js (same ids, same order).
const PROVIDERS = [
  { id: 'muse',       name: 'Muse',       url: 'https://muse.ai/' },
  { id: 'chatgpt',    name: 'ChatGPT',    url: 'https://chatgpt.com/' },
  { id: 'claude',     name: 'Claude',     url: 'https://claude.ai/' },
  { id: 'gemini',     name: 'Gemini',     url: 'https://gemini.google.com/' },
  { id: 'deepseek',   name: 'DeepSeek',   url: 'https://chat.deepseek.com/' },
  { id: 'grok',       name: 'Grok',       url: 'https://grok.com/' },
  { id: 'manus',      name: 'Manus',      url: 'https://manus.im/' },
  { id: 'perplexity', name: 'Perplexity', url: 'https://www.perplexity.ai/' },
  { id: 'whatsapp',   name: 'WhatsApp',   url: 'https://web.whatsapp.com/' },
  { id: 'telegram',   name: 'Telegram',   url: 'https://web.telegram.org/' },
];

module.exports = { PROVIDERS };
