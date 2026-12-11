// Import library (orch.md decision 115): the folders of a root folder that are no series yet, matched and imported.

/**
 * Imports the series already on the NAS, as Sonarr's Library Import (orch.md decision 115): a root folder's folders
 * that are no series yet, each matched in TVmaze by its name and year (or the id in its name), one after another;
 * you check the matches, change what is wrong and import the ones ticked.
 */
async function importPage() {
  const mine = generation;
  const [folders, profiles] = await Promise.all([api('GET', '/api/v3/rootfolder'), profilesDefaultFirst()]);
  if (!folders.length) {
    page.replaceChildren(
      el('div', { className: 'empty' }, [
        el('p', { textContent: 'Add a root folder first, in ' }, [
          el('a', { href: '#/settings', textContent: 'Settings', tip: 'Add a root folder in Settings' }),
        ]),
      ]),
    );
    return;
  }
  const profileOptions = profiles.map((p) => [p.id, p.name]);
  const rootPick = select(
    folders.map((f) => [f.id, `${f.path} · ${(f.unmappedFolders || []).length} to import`]),
    folders[0].id,
    { 'aria-label': 'Root folder', tip: 'The root folder whose folders are listed below' },
  );
  const allMonitor = select(MONITOR_OPTIONS, 'all', {
    'aria-label': 'Monitor, for every row',
    tip: "Changes every row's Monitor at once",
  });
  const allProfile = select(profileOptions, profiles[0] && profiles[0].id, {
    'aria-label': 'Quality profile, for every row',
    tip: "Changes every row's quality profile at once",
  });
  const importButton = el('button', {
    type: 'button',
    className: 'primary',
    textContent: 'Import',
    tip: 'Add the ticked folders as series, with their match, monitor and profile; nothing is searched for',
  });
  const summary = el('span', { className: 'muted' });
  const body = el('tbody');
  let rows = [];

  const count = () => {
    const ready = rows.filter((r) => r.tick.checked && r.match() && !r.done);
    importButton.textContent = `Import ${ready.length}`;
    importButton.disabled = ready.length === 0;
    const found = rows.filter((r) => r.searched).length;
    summary.textContent = `${rows.length} folders · ${found} searched`;
  };

  /**
   * One folder: its match, monitor and profile.
   *
   * @param {{name: string, path: string}} folder a folder that is no series yet
   * @returns {object} the row, with its search
   */
  const row = (folder) => {
    const tick = el('input', {
      type: 'checkbox',
      checked: true,
      'aria-label': `Import ${folder.name}`,
      tip: 'Import this folder; untick to leave it out',
    });
    const choice = el('select', {
      'aria-label': `Series for ${folder.name}`,
      hidden: true,
      tip: 'The series in TVmaze this folder is; pick another if it is wrong, or search again below',
    });
    const again = el('input', {
      type: 'search',
      placeholder: 'Search again',
      size: 18,
      'aria-label': `Search again for ${folder.name}`,
    });
    const thumb = el('div', { className: 'thumb' });
    const state = el('span', { className: 'muted', textContent: 'Waiting…' });
    const monitor = select(MONITOR_OPTIONS, allMonitor.value, {
      'aria-label': `Monitor ${folder.name}`,
      tip: 'Which episodes of this series Catasonarr looks out for',
    });
    const profile = select(profileOptions, allProfile.value, {
      'aria-label': `Quality profile of ${folder.name}`,
      tip: "This series' quality profile",
    });
    const item = {
      folder,
      tick,
      monitor,
      profile,
      results: [],
      searched: false,
      done: false,
      match: () => item.results[Number(choice.value)] || null,
    };
    const show = () => {
      const m = item.match();
      thumb.replaceChildren(
        m && m.remotePoster ? el('img', { src: smaller(m.remotePoster, 'w185'), alt: '', loading: 'lazy' }) : '',
      );
      count();
    };
    item.search = async (term) => {
      item.searching = true;
      state.textContent = 'Searching TVmaze…';
      try {
        item.results = (await api('GET', `/api/v3/series/lookup?term=${encodeURIComponent(term)}`)).filter(
          (s) => !s.id,
        );
        choice.replaceChildren(
          ...item.results.map((s, i) =>
            el('option', { value: i, textContent: `${s.title}${s.year ? ` (${s.year})` : ''} · ${s.network || ''}` }),
          ),
        );
        choice.hidden = item.results.length === 0;
        state.textContent = item.results.length ? '' : 'No match: search again';
        tick.checked = tick.checked && item.results.length > 0;
      } catch (e) {
        state.textContent = e.message;
      }
      item.searched = true;
      item.searching = false;
      show();
    };
    choice.addEventListener('change', show);
    tick.addEventListener('change', count);
    // Orch.md decision 176: Fix match, with the series' posters and where each is in the library
    const fix = button('Fix match…', 'Choose the series this folder is, among all TVmaze finds, the library too', () =>
      fixFolderDialog(folder, (c) => {
        item.results = [
          {
            tvdbId: c.tvdbId,
            title: c.title,
            year: c.year,
            network: c.network,
            remotePoster: c.poster,
          },
          ...item.results.filter((r) => r.tvdbId !== c.tvdbId),
        ];
        choice.replaceChildren(
          ...item.results.map((r, i) =>
            el('option', { value: i, textContent: `${r.title}${r.year ? ` (${r.year})` : ''} · ${r.network || ''}` }),
          ),
        );
        choice.value = '0';
        choice.hidden = false;
        state.textContent = '';
        tick.checked = true;
        show();
      }),
    );
    again.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' && again.value.trim()) {
        tick.checked = true;
        item.search(again.value.trim());
      }
    });
    item.state = state;
    item.tr = el('tr', {}, [
      el('td', {}, [tick]),
      el('td', {}, [el('div', { className: 'folder-name', textContent: folder.name })]),
      el('td', {}, [
        el('div', { className: 'match' }, [thumb, el('div', { className: 'match-pick' }, [choice, state, again, fix])]),
      ]),
      el('td', {}, [monitor]),
      el('td', {}, [profile]),
    ]);
    return item;
  };

  let pass = 0;
  /**
   * Reads the root folder's folders that are no series yet, from the NAS. Rows already listed keep their match and
   * choices; folders imported since (or gone) leave; new ones are searched, one after another.
   *
   * @param {boolean} [refresh] whether it is the Refresh button, which says what changed
   */
  const load = async (refresh = false) => {
    pass += 1;
    const mineToo = pass;
    const folder = await api('GET', `/api/v3/rootfolder/${rootPick.value}`);
    const known = new Map(rows.filter((r) => !r.done).map((r) => [r.folder.path, r]));
    const before = rows.length;
    rows = (folder.unmappedFolders || []).map((f) => known.get(f.path) || row(f));
    const added = rows.filter((r) => !known.has(r.folder.path)).length;
    body.replaceChildren(...rows.map((r) => r.tr));
    count();
    if (refresh) {
      const left = before - (rows.length - added);
      toast(`${added} new folder(s), ${left} no longer to import, ${rows.length} to import`);
    }
    for (const r of rows) {
      if (generation !== mine || pass !== mineToo) {
        return; // another page, another root folder or a refresh: that one searches now
      }
      if (!r.searched && !r.searching) {
        await r.search(r.folder.name);
      }
    }
  };

  importButton.addEventListener('click', async () => {
    const ready = rows.filter((r) => r.tick.checked && r.match() && !r.done);
    importButton.disabled = true;
    let imported = 0;
    for (const r of ready) {
      const s = r.match();
      r.state.textContent = 'Importing…';
      try {
        await api('POST', '/api/v3/series', {
          tvdbId: s.tvdbId,
          title: s.title,
          qualityProfileId: Number(r.profile.value),
          path: r.folder.path,
          monitored: r.monitor.value !== 'none',
          seasonFolder: true,
          seriesType: 'standard',
          monitorNewItems: 'all',
          addOptions: {
            monitor: r.monitor.value,
            searchForMissingEpisodes: false,
            searchForCutoffUnmetEpisodes: false,
          },
        });
        r.done = true;
        r.tick.checked = false;
        r.tick.disabled = true;
        r.tr.classList.add('imported');
        r.state.textContent = 'Imported';
        imported += 1;
      } catch (e) {
        r.state.textContent = e.message;
      }
      count();
    }
    toast(`${imported} of ${ready.length} series imported`, imported < ready.length);
  });
  allMonitor.addEventListener('change', () => rows.forEach((r) => (r.monitor.value = allMonitor.value)));
  allProfile.addEventListener('change', () => rows.forEach((r) => (r.profile.value = allProfile.value)));
  rootPick.addEventListener('change', () => {
    rows = [];
    load();
  });
  onChange = (change) => {
    if (
      (change.entity === 'series' && ['added', 'deleted'].includes(change.action)) ||
      change.entity === 'rootfolder'
    ) {
      load();
    }
  };

  page.replaceChildren(
    el('div', { className: 'page-head' }, [
      el('h2', { textContent: 'Import library' }),
      el('p', {
        className: 'muted',
        textContent:
          'The folders of a root folder that are no series yet, matched in TVmaze by name and year. Check the matches, then import.',
      }),
    ]),
    el('div', { className: 'toolbar panel sticky' }, [
      rootPick,
      el('label', { className: 'inline' }, ['Monitor ', allMonitor]),
      el('label', { className: 'inline' }, ['Profile ', allProfile]),
      summary,
      el('button', {
        type: 'button',
        textContent: 'Refresh',
        tip: 'Read the folders on the NAS again: what was imported leaves, new folders come in',
        onclick: () => load(true),
      }),
      importButton,
    ]),
    el('table', { className: 'import' }, [
      el('thead', {}, [
        el('tr', {}, [
          el('th', { textContent: '' }),
          el('th', { textContent: 'Folder' }),
          el('th', { textContent: 'Series' }),
          el('th', { textContent: 'Monitor' }),
          el('th', { textContent: 'Quality profile' }),
        ]),
      ]),
      body,
    ]),
  );
  await load();
}
