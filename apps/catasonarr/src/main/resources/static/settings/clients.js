// Settings → Download clients.

/**
 * The download clients, and what happens to finished and failed downloads, each in its sub-tab (orch.md
 * decision 150).
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {string} sub the sub-tab shown: clients or handling
 */
async function clientsSettings(tabs, sub) {
  const open = (key) => {
    keepSubTab('clients', key);
    clientsSettings(tabs, key);
  };
  const subTabs = subTabBar(CLIENT_SUBTABS, sub, open, 'Download clients');
  if (sub === 'handling') {
    const form = await settingsForm(
      'Finished and failed downloads',
      'What Catasonarr does when a download ends.',
      '/api/v3/config/downloadclient',
      [
        {
          key: 'enableCompletedDownloadHandling',
          label: 'Import finished downloads',
          type: 'bool',
          tip: 'Move finished downloads into the series’ folders',
        },
        {
          key: 'autoRedownloadFailed',
          label: 'Search again after a failure',
          type: 'bool',
          tip: 'Blocklist a failed release and search for another',
        },
        {
          key: 'autoRedownloadFailedFromInteractiveSearch',
          label: '… also when grabbed by hand',
          type: 'bool',
          tip: 'Search again even for a release grabbed in the interactive search',
        },
      ],
    );
    settingsView(tabs, subTabs, form);
    onChange = null; // not while its boxes are being changed
    return;
  }
  const [clients, schema, tags] = await Promise.all([
    api('GET', '/api/v3/downloadclient'),
    api('GET', '/api/v3/downloadclient/schema'),
    api('GET', '/api/v3/tag'),
  ]);
  const value = (c, name) => (c.fields.find((f) => f.name === name) || {}).value;
  const rows = clients.map((c) =>
    el('tr', {}, [
      el('td', { textContent: c.name }),
      el('td', { textContent: c.implementationName }),
      el('td', { textContent: `${value(c, 'useSsl') ? 'https' : 'http'}://${value(c, 'host')}:${value(c, 'port')}` }),
      el('td', { textContent: `Category ${value(c, 'tvCategory')}` }),
      el('td', {}, [
        el('span', { className: `badge ${c.enable ? 'on' : ''}`, textContent: c.enable ? 'Enabled' : 'Off' }),
      ]),
      el('td', { className: 'actions' }, [
        button('Edit', 'Change this client', () => providerDialog('downloadclient', c, tags, [])),
        button(
          'Delete',
          'Delete this client; asks first',
          () => deleteAfterAsking(`/api/v3/downloadclient/${c.id}`, c.name),
          'danger',
        ),
      ]),
    ]),
  );
  const actions = el(
    'div',
    { className: 'toolbar' },
    schema.map((s) =>
      button(`Add ${s.implementationName}`, `Add a ${s.implementationName} client`, () =>
        providerDialog('downloadclient', { ...s, name: s.implementationName }, tags, []),
      ),
    ),
  );
  const body = el('section', {}, [
    el('h2', { textContent: 'Download clients' }),
    el('p', {
      className: 'muted',
      textContent:
        'Catasonarr only touches the torrents of its own category (catasonarr), so it lives next to Sonarr in the same client.',
    }),
    rows.length
      ? el('table', {}, [el('tbody', {}, rows)])
      : el('p', { className: 'empty', textContent: 'No download clients yet.' }),
  ]);
  settingsView(tabs, subTabs, body, actions);
  onChange = (change) => {
    if (change.entity === 'downloadclient' && !document.querySelector('dialog[open]')) {
      redraw(() => clientsSettings(tabs, sub));
    }
  };
}
