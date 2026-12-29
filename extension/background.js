'use strict';
// Background: Chrome MV3 service worker / Firefox MV3 event page (same file,
// see manifest.json vs manifest.firefox.json). Deliberately tiny: the popup
// stays the action click; the side panel/sidebar opens from the popup
// button (user gesture). Firefox has no sidePanel API — sidebar_action in
// its manifest handles it — so guard before touching it.
const hubBgApi = globalThis.browser ?? globalThis.chrome;
hubBgApi.runtime.onInstalled.addListener(() => {
  if (hubBgApi.sidePanel) {
    hubBgApi.sidePanel.setOptions({ path: 'sidepanel.html', enabled: true });
  }
});
