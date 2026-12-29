'use strict';
// One renderer for popup.html and sidepanel.html, Chrome + Firefox builds.
// providers.js (loaded first) supplies PROVIDERS, openProvider, hasContainers.

// Honest isolation note, worded for the browser actually in use. The static
// HTML carries the Chrome warning (the weaker case) so it is never missing;
// Firefox swaps in the container wording.
const hint = document.getElementById('isolation-hint');
if (hint && hasContainers) {
  hint.textContent =
    'Firefox container: প্রতিটি সার্ভিস আলাদা container-এ খোলে — কুকি/লগইন ' +
    'সম্পূর্ণ আলাদা। আরেকটি অ্যাকাউন্টের জন্য + চাপুন (নতুন container)। / ' +
    'Firefox containers: each service opens in its own container with ' +
    'separate cookies/login. Press + for another account (new container).';
}

const list = document.getElementById('providers');
for (const p of PROVIDERS) {
  const li = document.createElement('li');
  li.className = 'row';
  const btn = document.createElement('button');
  btn.className = 'provider';
  const dot = document.createElement('span');
  dot.className = 'dot';
  dot.style.background = p.color === 'grey' ? '#80868b' : p.color;
  const name = document.createElement('span');
  name.textContent = p.name;
  btn.append(dot, name);
  btn.title = hasContainers
    ? `Open ${p.name} in its container / container-এ ${p.name} খুলুন`
    : `Open ${p.name} in a tab group / ট্যাব গ্রুপে ${p.name} খুলুন`;
  btn.onclick = () => openProvider(p);
  li.append(btn);
  if (hasContainers) {
    // Firefox only: a genuinely separate account = a new container.
    const add = document.createElement('button');
    add.className = 'add-account';
    add.textContent = '+';
    add.title = `New isolated ${p.name} account (new container) / ` +
      `নতুন আলাদা ${p.name} অ্যাকাউন্ট (নতুন container)`;
    add.setAttribute('aria-label', add.title);
    add.onclick = () => openProvider(p, true);
    li.append(add);
  }
  list.append(li);
}

// Popup only: jump to the side panel / sidebar (needs the click gesture).
const panelBtn = document.getElementById('open-panel');
if (panelBtn) {
  panelBtn.onclick = async () => {
    if (hubApi.sidePanel) {           // Chrome/Edge
      const win = await hubApi.windows.getCurrent();
      await hubApi.sidePanel.open({ windowId: win.id });
      window.close();
    } else if (hubApi.sidebarAction) { // Firefox
      await hubApi.sidebarAction.open();
      window.close();
    }
  };
}
