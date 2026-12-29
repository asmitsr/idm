'use strict';
// IDM Accounts Hub — desktop (Electron).
// Isolation model: every account gets its own Electron session partition
// ("persist:acct-<uuid>"). Cookies, localStorage, cache and IndexedDB of one
// account are physically separate from every other account, so the same
// provider can be signed in with several accounts at the same time.
// This app never sees or stores passwords: sign-in happens on the provider's
// own page inside that account's partition. accounts.json holds only
// { id, label, providerId }.
const { app, BrowserWindow, ipcMain, session } = require('electron');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

const { PROVIDERS } = require('./providers');

const accountsFile = () => path.join(app.getPath('userData'), 'accounts.json');
const loadAccounts = () => {
  try { return JSON.parse(fs.readFileSync(accountsFile(), 'utf8')); }
  catch { return []; }
};
const saveAccounts = (list) =>
  fs.writeFileSync(accountsFile(), JSON.stringify(list, null, 2));

const openWindows = new Map(); // accountId -> BrowserWindow

function accountSession(accountId) {
  const ses = session.fromPartition(`persist:acct-${accountId}`);
  // Drop the Electron token from the UA; some providers refuse sign-in in
  // embedded browsers. This helps but is NOT a guarantee (see README).
  ses.setUserAgent(ses.getUserAgent().replace(/\sElectron\/\S+/, ''));
  // Deny permissions by default; allow only what chat apps actually need.
  ses.setPermissionRequestHandler((_wc, permission, cb) =>
    cb(['media', 'notifications', 'clipboard-sanitized-write'].includes(permission)));
  return ses;
}

function openAccount(account) {
  const existing = openWindows.get(account.id);
  if (existing && !existing.isDestroyed()) { existing.focus(); return; }
  const provider = PROVIDERS.find((p) => p.id === account.providerId);
  if (!provider) return;
  const ses = accountSession(account.id);
  const win = new BrowserWindow({
    width: 1200, height: 800,
    title: `${account.label} — ${provider.name}`,
    webPreferences: {
      session: ses, // <-- the per-account isolation boundary
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
    },
  });
  openWindows.set(account.id, win);
  win.on('closed', () => openWindows.delete(account.id));
  // OAuth / sign-in popups must stay in the SAME partition, or the login
  // cookie lands in the wrong profile. Non-https popups are refused.
  win.webContents.setWindowOpenHandler(({ url }) =>
    url.startsWith('https://')
      ? { action: 'allow', overrideBrowserWindowOptions: {
          webPreferences: { session: ses, contextIsolation: true,
                            nodeIntegration: false, sandbox: true } } }
      : { action: 'deny' });
  win.webContents.on('will-navigate', (e, url) => {
    if (!url.startsWith('https://')) e.preventDefault();
  });
  win.loadURL(provider.url);
}

let homeWindow = null;
function createHomeWindow() {
  const win = new BrowserWindow({
    width: 760, height: 640,
    title: 'IDM Accounts Hub',
    icon: path.join(__dirname, '..', 'build', 'icon.png'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
    },
  });
  homeWindow = win;
  win.on('closed', () => { homeWindow = null; });
  win.loadFile(path.join(__dirname, 'index.html'));
}

ipcMain.handle('providers:list', () => PROVIDERS);
ipcMain.handle('accounts:list', () => loadAccounts());
ipcMain.handle('accounts:add', (_e, { providerId, label }) => {
  if (!PROVIDERS.some((p) => p.id === providerId)) throw new Error('unknown provider');
  const account = {
    id: crypto.randomUUID(),
    providerId,
    label: String(label || '').trim().slice(0, 60) ||
      PROVIDERS.find((p) => p.id === providerId).name,
  };
  const list = loadAccounts();
  list.push(account);
  saveAccounts(list);
  return list;
});
ipcMain.handle('accounts:remove', async (_e, id) => {
  const win = openWindows.get(id);
  if (win && !win.isDestroyed()) win.close();
  // Deleting an account also wipes its partition (cookies/login) from disk.
  await session.fromPartition(`persist:acct-${id}`).clearStorageData();
  const list = loadAccounts().filter((a) => a.id !== id);
  saveAccounts(list);
  return list;
});
ipcMain.handle('accounts:open', (_e, id) => {
  const account = loadAccounts().find((a) => a.id === id);
  if (account) openAccount(account);
});

// One hub instance only: a second launch focuses the existing window
// instead of opening a duplicate hub over the same account partitions.
if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => {
    if (homeWindow && !homeWindow.isDestroyed()) {
      if (homeWindow.isMinimized()) homeWindow.restore();
      homeWindow.focus();
    } else createHomeWindow();
  });
  app.whenReady().then(createHomeWindow);
}
app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});
app.on('activate', () => {
  if (BrowserWindow.getAllWindows().length === 0) createHomeWindow();
});
