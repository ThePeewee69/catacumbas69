// Settings (orch.md decisions 122 and 150): the tabs and sub-tabs, and what their sections share: forms, tags,
// providers and their dialogs.

/**
 * The settings: General, Indexers, Download clients, Profiles, Media management, Plex and Tautulli. Each but the last two has
 * sub-tabs,
 * which stay under the top bar with the section's buttons while the page scrolls (orch.md decision 150).
 *
 * @param {string} [section] which one: general, indexers, clients, profiles, media, plex or tautulli
 */
async function settingsPage(section = 'general') {
  const tabs = tabBar(SETTINGS_TABS, section);
  if (section === 'indexers') {
    await indexersSettings(tabs);
  } else if (section === 'clients') {
    await clientsSettings(tabs, lastSubTab('clients', CLIENT_SUBTABS));
  } else if (section === 'profiles') {
    await profilesSettings(tabs, lastSubTab('profiles', PROFILE_SUBTABS));
  } else if (section === 'media') {
    await mediaSettings(tabs, lastSubTab('media', MEDIA_SUBTABS));
  } else if (section === 'plex') {
    await plexSettings(tabs);
  } else if (section === 'tautulli') {
    await tautulliSettings(tabs);
  } else {
    await generalSettings(tabs, lastSubTab('general', GENERAL_SUBTABS));
  }
}

/**
 * Tautulli's address and key (orch.md decision 217), catarr's section.
 *
 * @param {HTMLElement} tabs the settings' tabs
 */
async function tautulliSettings(tabs) {
  const again = () => {
    statisticsMenu();
    tautulliSettings(tabs);
  };
  let body;
  try {
    body = await tautulliSection(again);
  } catch (e) {
    body = el('p', { className: 'empty', textContent: `Not loaded: ${e.message}` });
  }
  page.replaceChildren(tabs, body);
  onChange = (change) => {
    const typing = page.contains(document.activeElement) && document.activeElement.tagName === 'INPUT';
    if (change.entity === 'tautulli' && change.action !== 'tested' && !typing) {
      redraw(() => tautulliSettings(tabs));
    }
  };
}

/** The settings' sections. */
const SETTINGS_TABS = [
  ['general', 'General', '#/settings', 'Connections, the API key, about, root folders, tags, notices and IMDb'],
  ['indexers', 'Indexers', '#/settings/indexers', 'Torznab indexers (Prowlarr adds them) and the RSS sync'],
  [
    'clients',
    'Download clients',
    '#/settings/clients',
    'qBittorrent and Transmission, and finished or failed downloads',
  ],
  ['profiles', 'Profiles', '#/settings/profiles', 'Release and delay profiles, remote path mappings'],
  [
    'media',
    'Media management',
    '#/settings/media',
    'Episode file names, importing (the recycle bin, extras) and the quality profiles',
  ],
  ['plex', 'Plex', '#/settings/plex', 'Tell Plex to scan a series after each import'],
  [
    'tautulli',
    'Tautulli',
    '#/settings/tautulli',
    'What is watched in Plex, for Statistics: Tautulli’s address and key',
  ],
];

/** Download clients' sub-tabs (orch.md decision 150): key, label and what it holds. */
const CLIENT_SUBTABS = [
  ['clients', 'Clients', 'qBittorrent and Transmission'],
  ['handling', 'Finished and failed', 'What Catasonarr does when a download ends'],
];

/** Profiles' sub-tabs (orch.md decision 150): key, label and what it holds. */
const PROFILE_SUBTABS = [
  ['release', 'Release profiles', 'Terms a release must or must not have'],
  ['delay', 'Delay profiles', 'How long to wait for a better release'],
  ['mappings', 'Remote path mappings', 'When a client sees its downloads under another path'],
];

/** Media management's sub-tabs (orch.md decision 150): key, label and what it holds. */
const MEDIA_SUBTABS = [
  ['naming', 'Episode naming', 'The names of the episode files'],
  ['folders', 'Folders', 'The names of the series’, seasons’ and specials’ folders (orch.md decision 175)'],
  [
    'names',
    'File name formats',
    'How the names of files and releases are read: your formats, with tags, and the built-in ones (orch.md decision 209)',
  ],
  ['importing', 'Importing', 'The recycle bin, extras, free space and empty folders'],
  [
    'quality',
    'Quality profiles',
    'Which qualities a series wants, until which one it upgrades, and the formats’ scores',
  ],
  ['formats', 'Custom formats', 'Conditions a release meets or not, which the profiles give points'],
  [
    'qualities',
    'Qualities',
    'The sizes of each quality (MB per minute), and which series have files of each, with their scores',
  ],
];

/** Where each settings page's last sub-tab is kept, in this browser (orch.md decision 150). */
const SETTINGS_SUBTABS_KEY = 'catasonarr.settings.v1';

/**
 * The sub-tab a settings page opens on: the last one used in this browser, else the first.
 *
 * @param {string} pageKey e.g. general
 * @param {Array<[string, string, string]>} defs the page's sub-tabs
 * @returns {string} the sub-tab's key
 */
function lastSubTab(pageKey, defs) {
  const keys = defs.map(([key]) => key);
  try {
    const kept = JSON.parse(localStorage.getItem(SETTINGS_SUBTABS_KEY) || '{}')[pageKey];
    return keys.includes(kept) ? kept : keys[0];
  } catch {
    return keys[0];
  }
}

/**
 * Keeps the sub-tab a settings page shows, for the next time it opens.
 *
 * @param {string} pageKey e.g. general
 * @param {string} key the sub-tab
 */
function keepSubTab(pageKey, key) {
  try {
    const kept = JSON.parse(localStorage.getItem(SETTINGS_SUBTABS_KEY) || '{}');
    kept[pageKey] = key;
    localStorage.setItem(SETTINGS_SUBTABS_KEY, JSON.stringify(kept));
  } catch {
    // Storage refused (private browsing): the first sub-tab opens next time
  }
}

/**
 * A settings page's sub-tabs, as Indexers' (orch.md decisions 140 and 150).
 *
 * @param {Array<[string, string, string]>} defs key, label and tooltip of each
 * @param {string} current the one shown
 * @param {function(string): void} open draws another
 * @param {string} label what they are, for a screen reader
 * @returns {HTMLElement} the sub-tabs
 */
function subTabBar(defs, current, open, label) {
  return el(
    'div',
    { className: 'sub-tabs', role: 'tablist', 'aria-label': label },
    defs.map(([key, text, tip]) => {
      const className = key === current ? 'tab active' : 'tab';
      const tab = el('button', { type: 'button', role: 'tab', className, textContent: text, tip });
      tab.setAttribute('aria-selected', String(key === current));
      tab.addEventListener('click', () => open(key));
      return tab;
    }),
  );
}

/**
 * Draws a settings page: its tabs, its sub-tabs and the section's buttons stay under the top bar while it scrolls
 * (orch.md decision 150), as the activity's do.
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {HTMLElement} subTabs the page's sub-tabs
 * @param {HTMLElement} body the section shown
 * @param {HTMLElement|null} [actions] the section's buttons; by default its own toolbar (a form's Save)
 */
function settingsView(tabs, subTabs, body, actions) {
  const buttons = actions === undefined ? body.querySelector(':scope > .toolbar') : actions;
  page.replaceChildren(activityHead(tabs, el('div', {}, [subTabs, buttons])), body);
}

/**
 * A form over one of the settings' addresses: what is shown is read from it, and Save sends it back.
 *
 * @param {string} title the section's title
 * @param {string} intro what it is about
 * @param {string} path e.g. /api/v3/config/indexer
 * @param {Array<object>} spec each field: key, label, type (bool, number, text or select), tip and options
 * @param {function(object, object): void} [saved] called after a save, with the values before and after
 * @returns {Promise<HTMLElement>} the section
 */
async function settingsForm(title, intro, path, spec, saved) {
  const values = await api('GET', path);
  const controls = new Map();
  const rows = spec.flatMap((f) => {
    let control;
    if (f.type === 'bool') {
      control = tickBox(values[f.key], f.tip);
    } else if (f.type === 'select') {
      control = select(f.options, values[f.key], { tip: f.tip });
    } else {
      control = textField(values[f.key], f.tip, f.type === 'number' ? { type: 'number', size: 8 } : {});
    }
    controls.set(f.key, control);
    return formRow(f.label, control);
  });
  const save = async () => {
    const body = { ...values };
    spec.forEach((f) => {
      const c = controls.get(f.key);
      body[f.key] = f.type === 'bool' ? c.checked : f.type === 'number' ? Number(c.value) : c.value;
      if (f.type === 'select' && typeof values[f.key] === 'number') {
        body[f.key] = Number(c.value);
      }
    });
    try {
      await api('PUT', path, body);
      toast(`${title} saved`);
    } catch (e) {
      toast(e.message, true);
      return;
    }
    if (saved) {
      saved(values, body);
    }
  };
  return el('section', {}, [
    el('h2', { textContent: title }),
    el('p', { className: 'muted', textContent: intro }),
    el('div', { className: 'form' }, rows),
    el('div', { className: 'toolbar' }, [button('Save', `Save the ${title.toLowerCase()}`, save, 'primary')]),
  ]);
}

/**
 * Tick boxes for the tags.
 *
 * @param {Array<object>} tags every tag
 * @param {Array<number>} chosen the ones ticked
 * @returns {{node: HTMLElement, value: () => Array<number>}} the boxes, and what is ticked
 */
function tagPicker(tags, chosen) {
  const boxes = tags.map((t) => [
    t.id,
    tickBox((chosen || []).includes(t.id), `Only for series with the tag ${t.label}`),
  ]);
  const node = el(
    'div',
    { className: 'inline' },
    boxes.length
      ? boxes.map(([id, box]) => el('label', {}, [box, ` ${tags.find((t) => t.id === id).label}`]))
      : [el('span', { className: 'muted', textContent: 'No tags: for every series' })],
  );
  return { node, value: () => boxes.filter(([, box]) => box.checked).map(([id]) => id) };
}

/**
 * The field of a provider's setting (Sonarr's fields), by its type.
 *
 * @param {object} f the field
 * @returns {HTMLElement} the control
 */
function providerField(f) {
  const tip = `${f.label}${f.advanced ? ' (advanced)' : ''}`;
  if (f.type === 'checkbox') {
    return tickBox(f.value, tip);
  }
  if (f.type === 'password' || f.privacy === 'apiKey' || f.privacy === 'password') {
    return textField(f.value, `${tip}; ******** keeps the one saved`, { type: 'password' });
  }
  if (Array.isArray(f.value)) {
    return textField(f.value.join(','), `${tip}, separated by commas`);
  }
  return textField(f.value, tip, f.type === 'number' ? { type: 'number', size: 10 } : {});
}

/**
 * The value a provider's field holds.
 *
 * @param {object} f the field as it was
 * @param {HTMLInputElement} control its control
 * @returns {any} the value to send
 */
function providerValue(f, control) {
  if (f.type === 'checkbox') {
    return control.checked;
  }
  if (Array.isArray(f.value)) {
    return control.value
      .split(',')
      .map((v) => v.trim())
      .filter(Boolean)
      .map((v) => (Number.isNaN(Number(v)) ? v : Number(v)));
  }
  if (f.type === 'number' || typeof f.value === 'number') {
    return control.value === '' ? null : Number(control.value);
  }
  return control.value;
}

/**
 * Adds or edits an indexer or a download client: it is tested when saved, and can be saved anyway.
 *
 * @param {string} kind indexer or downloadclient
 * @param {object} resource the resource (from the schema, for a new one)
 * @param {Array<object>} tags every tag
 * @param {Array<object>} clients the download clients, for an indexer's own client
 */
function providerDialog(kind, resource, tags, clients) {
  const isIndexer = kind === 'indexer';
  const name = textField(resource.name, 'The name shown in Catasonarr');
  const priority = textField(resource.priority, 'Lower comes first, 1 to 50', { type: 'number', size: 6 });
  const flags = isIndexer
    ? [
        ['enableRss', 'RSS', 'Read its newest releases at each RSS sync'],
        ['enableAutomaticSearch', 'Automatic search', 'Use it when Catasonarr searches by itself'],
        ['enableInteractiveSearch', 'Interactive search', 'Use it in the interactive search'],
      ]
    : [
        ['enable', 'Enabled', 'Send downloads to this client'],
        ['removeCompletedDownloads', 'Remove completed', 'Remove the torrent once imported (it stops seeding)'],
        ['removeFailedDownloads', 'Remove failed', 'Remove a failed torrent and its data'],
      ];
  const boxes = flags.map(([key, label, tip]) => [key, label, tickBox(resource[key], tip)]);
  const ownClient = isIndexer
    ? select([[0, 'Any'], ...clients.map((c) => [c.id, c.name])], resource.downloadClientId || 0, {
        tip: 'The client its releases go to; Any picks by tags and priority',
      })
    : null;
  const controls = resource.fields.map((f) => [f, providerField(f)]);
  const picker = tagPicker(tags, resource.tags);
  const body = () => ({
    ...resource,
    name: name.value.trim(),
    priority: Number(priority.value),
    ...Object.fromEntries(boxes.map(([key, , box]) => [key, box.checked])),
    ...(ownClient ? { downloadClientId: Number(ownClient.value) } : {}),
    fields: controls.map(([f, c]) => ({ ...f, value: providerValue(f, c) })),
    tags: picker.value(),
  });
  const save = async () => {
    const path = resource.id ? `/api/v3/${kind}/${resource.id}` : `/api/v3/${kind}`;
    const method = resource.id ? 'PUT' : 'POST';
    try {
      await api(method, path, body());
    } catch (e) {
      if (!window.confirm(`The test failed: ${e.message}\n\nSave anyway?`)) {
        return;
      }
      try {
        await api(method, `${path}?forceSave=true`, body());
      } catch (again) {
        toast(again.message, true);
        return;
      }
    }
    dialog.close();
    toast(`${body().name} saved`);
    route();
  };
  // The test's answer also stays in the dialog, next to its buttons
  const result = el('p', { className: 'test-result', role: 'status' });
  const test = async () => {
    result.className = 'test-result';
    result.textContent = 'Testing…';
    try {
      await api('POST', `/api/v3/${kind}/test`, body());
      result.className = 'test-result passed';
      result.textContent = 'The test passed';
      toast('The test passed');
    } catch (e) {
      result.className = 'test-result failed';
      result.textContent = `The test failed: ${e.message}`;
      toast(`The test failed: ${e.message}`, true);
    }
  };
  const dialog = modal(
    `${resource.id ? 'Edit' : 'Add'} ${resource.implementationName || resource.implementation}`,
    [
      el('div', { className: 'form' }, [
        ...formRow('Name', name),
        ...boxes.flatMap(([, label, box]) => formRow(label, box)),
        ...formRow('Priority', priority),
        ...(ownClient ? formRow('Download client', ownClient) : []),
        ...controls.flatMap(([f, c]) => formRow(f.label, c)),
        el('span', { textContent: 'Tags' }),
        picker.node,
      ]),
      result,
      el('div', { className: 'browser-actions' }, [
        button('Cancel', 'Close without saving', () => dialog.close()),
        button('Test', 'Check that it answers, without saving', test),
        button('Save', 'Test it and save it', save, 'primary'),
      ]),
    ],
    'wide',
  );
}

/**
 * Deletes something after asking.
 *
 * @param {string} path its address
 * @param {string} what its name, for the question
 */
async function deleteAfterAsking(path, what) {
  if (!window.confirm(`Delete ${what}?`)) {
    return;
  }
  try {
    await api('DELETE', path);
    toast(`${what} deleted`);
    route();
  } catch (e) {
    toast(e.message, true);
  }
}

/**
 * Edits a release profile, a delay profile or a remote path mapping in a dialog.
 *
 * @param {string} path e.g. /api/v3/releaseprofile
 * @param {object} item the item (id 0 for a new one)
 * @param {string} title the dialog's title
 * @param {Array<[string, string, HTMLElement, (control: HTMLElement) => any]>} fields key, label, control, reader
 */
function itemDialog(path, item, title, fields) {
  const save = async () => {
    const body = { ...item };
    fields.forEach(([key, , control, read]) => {
      body[key] = read(control);
    });
    try {
      await api(item.id ? 'PUT' : 'POST', item.id ? `${path}/${item.id}` : path, body);
      dialog.close();
      toast('Saved');
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const dialog = modal(title, [
    el(
      'div',
      { className: 'form' },
      fields.flatMap(([, label, control]) => formRow(label, control)),
    ),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without saving', () => dialog.close()),
      button('Save', 'Save it', save, 'primary'),
    ]),
  ]);
}
