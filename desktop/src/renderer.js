'use strict';
const $ = (id) => document.getElementById(id);
let providers = [];

async function render() {
  const accounts = await window.hub.listAccounts();
  const list = $('accounts');
  list.textContent = '';
  $('empty').hidden = accounts.length > 0;
  for (const a of accounts) {
    const provider = providers.find((p) => p.id === a.providerId);
    const li = document.createElement('li');
    const name = document.createElement('span');
    name.textContent = `${a.label} (${provider ? provider.name : a.providerId})`;
    const open = document.createElement('button');
    open.className = 'open';
    open.textContent = 'Open / খুলুন';
    open.onclick = () => window.hub.openAccount(a.id);
    const del = document.createElement('button');
    del.className = 'danger';
    del.textContent = 'Delete / মুছুন';
    del.onclick = async () => {
      if (confirm('Delete this account and its saved login? / ' +
                  'এই অ্যাকাউন্ট ও এর সেভ করা লগইন মুছে ফেলবেন?')) {
        await window.hub.removeAccount(a.id);
        render();
      }
    };
    li.append(name, open, del);
    list.append(li);
  }
}

(async () => {
  providers = await window.hub.listProviders();
  for (const p of providers) {
    const opt = document.createElement('option');
    opt.value = p.id;
    opt.textContent = p.name;
    $('provider').append(opt);
  }
  $('add-form').onsubmit = async (e) => {
    e.preventDefault();
    await window.hub.addAccount($('provider').value, $('label').value);
    $('label').value = '';
    render();
  };
  render();
})();
