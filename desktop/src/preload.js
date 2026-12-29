'use strict';
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('hub', {
  listProviders: () => ipcRenderer.invoke('providers:list'),
  listAccounts: () => ipcRenderer.invoke('accounts:list'),
  addAccount: (providerId, label) =>
    ipcRenderer.invoke('accounts:add', { providerId, label }),
  removeAccount: (id) => ipcRenderer.invoke('accounts:remove', id),
  openAccount: (id) => ipcRenderer.invoke('accounts:open', id),
});
