// Settings → General.

/** General's sub-tabs (orch.md decision 150): key, label and what it holds. */
const GENERAL_SUBTABS = [
  ['connections', 'Connections', 'Where Catasonarr connects: Pulsar and MongoDB, each with its check'],
  ['apikey', 'API key', 'The key Prowlarr, Bazarr, Seerr and Homarr send'],
  ['about', 'About', 'Catasonarr’s version and build'],
  ['rootfolders', 'Root folders', 'The folders the series live in'],
  ['tags', 'Tags', 'The tags series, profiles and clients share'],
  ['notices', 'Notices', 'Which changes are told at the bottom right, by who made them'],
  ['imdb', 'IMDb', 'IMDb’s daily files and OMDb’s key: the second source after TVmaze'],
];

/**
 * General: connections, the API key, about, root folders and tags, one sub-tab at a time (orch.md decision 150).
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {string} sub the sub-tab shown
 */
async function generalSettings(tabs, sub) {
  const open = (key) => {
    keepSubTab('general', key);
    generalSettings(tabs, key);
  };
  const subTabs = subTabBar(GENERAL_SUBTABS, sub, open, 'General');
  const notLoaded = (e) => el('p', { className: 'empty', textContent: `Not loaded: ${e.message}` });
  onChange = null;
  if (sub === 'connections') {
    settingsView(tabs, subTabs, connectionsSection(await api('GET', '/api/v1/connections')), null);
    return;
  }
  if (sub === 'apikey') {
    settingsView(tabs, subTabs, apiKeySection(), null);
    return;
  }
  if (sub === 'about') {
    settingsView(tabs, subTabs, aboutSection(), null);
    return;
  }
  if (sub === 'imdb') {
    let body;
    try {
      body = await imdbSection(); // catarr's (orch.md decision 200)
    } catch (e) {
      body = notLoaded(e);
    }
    settingsView(tabs, subTabs, body, null);
    onChange = (change) => {
      if (['imdb', 'omdb'].includes(change.entity)) {
        redraw(() => generalSettings(tabs, sub));
      }
    };
    return;
  }
  if (sub === 'notices') {
    let body;
    try {
      body = await noticesSection(); // catarr's, as Cataradarr's (orch.md decision 198)
    } catch (e) {
      body = notLoaded(e);
    }
    settingsView(tabs, subTabs, body);
    onChange = (change) => {
      if (change.entity === 'notices') {
        redraw(() => generalSettings(tabs, sub)); // saved in another browser, or a notice's Notify
      }
    };
    return;
  }
  if (sub === 'tags') {
    let body;
    try {
      const tags = await api('GET', '/api/v3/tag');
      body = el('section', {}, [
        el('h2', { textContent: 'Tags' }),
        tags.length
          ? el(
              'ul',
              {},
              tags.map((t) => el('li', { textContent: t.label })),
            )
          : el('p', { className: 'muted', textContent: 'No tags.' }),
      ]);
    } catch (e) {
      body = notLoaded(e); // MongoDB down, most likely: Connections still shows its checks
    }
    settingsView(tabs, subTabs, body, null);
    onChange = (change) => {
      if (change.entity === 'tag') {
        redraw(() => generalSettings(tabs, sub));
      }
    };
    return;
  }
  let folders;
  try {
    folders = await api('GET', '/api/v3/rootfolder');
  } catch (e) {
    settingsView(tabs, subTabs, notLoaded(e), null);
    return;
  }
  const path = el('input', {
    id: 'root-folder-path',
    placeholder: '/data/Series',
    size: 30,
    autocomplete: 'off',
    'aria-label': 'Root folder path',
  });
  const addFolder = async () => {
    try {
      await api('POST', '/api/v3/rootfolder', { path: path.value.trim() });
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const deleteFolder = async (f) => {
    if (!window.confirm(`Remove the root folder ${f.path}? Its series and files stay.`)) {
      return;
    }
    try {
      await api('DELETE', `/api/v3/rootfolder/${f.id}`);
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const actions = el('div', { className: 'toolbar' }, [
    path,
    suggestFolders(path),
    el('button', {
      type: 'button',
      textContent: 'Browse…',
      tip: "Choose the folder in Catasonarr's file system",
      onclick: () => browseFolders(path),
    }),
    el('button', {
      type: 'button',
      textContent: 'Add root folder',
      tip: 'Add the path in the field as a root folder',
      onclick: addFolder,
    }),
  ]);
  const body = el('section', {}, [
    el('h2', { textContent: 'Root folders' }),
    el('p', {
      className: 'muted',
      textContent: 'Paths inside Catasonarr: the NAS is mounted as Sonarr mounts it, /data (Media) and /downloads.',
    }),
    folders.length
      ? el('table', {}, [
          el(
            'tbody',
            {},
            folders.map((f) =>
              el('tr', {}, [
                el('td', { textContent: f.path }),
                el('td', {
                  className: f.accessible ? '' : 'muted',
                  textContent: f.accessible ? `${size(f.freeSpace)} free` : 'not accessible',
                }),
                el('td', { textContent: `${(f.unmappedFolders || []).length} unmapped folders` }),
                el('td', {}, [
                  el('button', {
                    type: 'button',
                    className: 'danger',
                    textContent: 'Remove',
                    tip: 'Stop using this root folder; its series and files stay. Asks first',
                    onclick: () => deleteFolder(f),
                  }),
                ]),
              ]),
            ),
          ),
        ])
      : el('p', { className: 'empty', textContent: 'No root folders yet: add one above.' }),
  ]);
  settingsView(tabs, subTabs, body, actions);
  onChange = (change) => {
    const editing =
      document.activeElement === path || path.value.trim() !== '' || document.querySelector('dialog[open]');
    if (!editing && ['rootfolder', 'series', 'import'].includes(change.entity)) {
      redraw(() => generalSettings(tabs, sub));
    }
  };
}
