// Add series: search TVmaze and add one (orch.md decision 109).

/**
 * The quality profiles with the default first and marked ★ (orch.md decision 151): Add series and the library
 * import start on it, and another can still be chosen.
 *
 * @returns {Promise<Array<object>>} the profiles
 */
async function profilesDefaultFirst() {
  const [profiles, chosen] = await Promise.all([
    api('GET', '/api/v3/qualityprofile'),
    api('GET', '/api/v1/qualityprofile/default'),
  ]);
  const first = profiles.filter((p) => p.id === chosen.id).map((p) => ({ ...p, name: `${p.name} ★` }));
  return first.concat(profiles.filter((p) => p.id !== chosen.id));
}

/** Searches TVmaze and adds a series. */
async function addPage() {
  const [folders, profiles] = await Promise.all([api('GET', '/api/v3/rootfolder'), profilesDefaultFirst()]);
  const results = el('div', { className: 'results' });
  const input = el('input', { type: 'search', placeholder: 'Series name, tvdb:<id> or imdb:<id>', size: 40 });
  const search = async () => {
    if (!input.value.trim()) {
      return;
    }
    results.replaceChildren(el('p', { className: 'muted', textContent: 'Searching TVmaze…' }));
    try {
      const found = await api('GET', `/api/v3/series/lookup?term=${encodeURIComponent(input.value.trim())}`);
      results.replaceChildren(
        ...(found.length
          ? found.map((s) => result(s, folders, profiles))
          : [el('p', { className: 'empty', textContent: 'Nothing found.' })]),
      );
    } catch (e) {
      results.replaceChildren();
      toast(e.message, true);
    }
  };
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      search();
    }
  });
  page.replaceChildren(
    el('div', { className: 'toolbar sticky' }, [
      input,
      el('button', {
        type: 'button',
        className: 'primary',
        textContent: 'Search',
        tip: 'Search TVmaze for this name, or by id with tvdb:<id> or imdb:<id>',
        onclick: search,
      }),
    ]),
    ...(folders.length ? [] : [el('p', { className: 'muted', textContent: 'Add a root folder in Settings first.' })]),
    results,
  );
  input.focus();
}

/**
 * One series found, with its add form.
 *
 * @param {object} s Sonarr's series
 * @param {Array<object>} folders root folders
 * @param {Array<object>} profiles quality profiles
 * @returns {HTMLElement} the result
 */
function result(s, folders, profiles) {
  const body = el('div', { className: 'result-body' }, [
    el('h3', { textContent: `${s.title} ${s.year ? `(${s.year})` : ''}` }),
    el('div', {
      className: 'muted',
      textContent: [s.network, s.status, `TheTVDB ${s.tvdbId}`].filter(Boolean).join(' · '),
    }),
    el('p', { textContent: s.overview || '' }),
  ]);
  if (s.id) {
    body.append(
      el('a', {
        href: `#/series/${s.id}`,
        textContent: 'Already in the library',
        tip: 'Open this series in Catasonarr',
      }),
    );
  } else {
    body.append(
      el('button', {
        type: 'button',
        className: 'primary',
        textContent: 'Add…',
        tip: 'Choose where and how to add this series',
        onclick: (e) => e.target.replaceWith(addForm(s, folders, profiles)),
      }),
    );
  }
  return el('div', { className: 'result' }, [poster(s.remotePoster, s.title), body]);
}

/**
 * The form that adds a series, as Sonarr's: root folder, monitor, quality profile, series type, season folders.
 *
 * @param {object} s Sonarr's series
 * @param {Array<object>} folders root folders
 * @param {Array<object>} profiles quality profiles
 * @returns {HTMLElement} the form
 */
function addForm(s, folders, profiles) {
  const folder = el(
    'select',
    { tip: "The root folder on the NAS where the series' folder is made" },
    folders.map((f) => el('option', { value: f.path, textContent: `${f.path} (${size(f.freeSpace)} free)` })),
  );
  const monitor = el(
    'select',
    {
      tip: 'Which episodes Catasonarr looks out for: All episodes by default; Future episodes for only what has not aired',
    },
    MONITOR_OPTIONS.map(([v, t]) => el('option', { value: v, textContent: t })),
  );
  const profile = el(
    'select',
    { tip: 'The qualities Catasonarr may download, and the one it aims for' },
    profiles.map((p) => el('option', { value: p.id, textContent: p.name })),
  );
  const type = el(
    'select',
    { tip: 'How episodes are numbered: standard (S01E01), daily (by date) or anime (absolute numbers)' },
    ['standard', 'daily', 'anime'].map((t) => el('option', { value: t, textContent: t })),
  );
  const seasonFolder = el('input', {
    type: 'checkbox',
    checked: true,
    tip: 'Keep each season in its own folder (Season 01, Season 02, …)',
  });
  const add = async () => {
    try {
      const added = await api('POST', '/api/v3/series', {
        tvdbId: s.tvdbId,
        title: s.title,
        qualityProfileId: Number(profile.value),
        rootFolderPath: folder.value,
        monitored: monitor.value !== 'none',
        seasonFolder: seasonFolder.checked,
        seriesType: type.value,
        monitorNewItems: 'all',
        addOptions: { monitor: monitor.value, searchForMissingEpisodes: false, searchForCutoffUnmetEpisodes: false },
      });
      toast(`${added.title} added`);
      window.location.hash = `#/series/${added.id}`;
    } catch (e) {
      toast(e.message, true);
    }
  };
  return el('div', { className: 'form' }, [
    el('label', { textContent: 'Root folder' }),
    folder,
    el('label', { textContent: 'Folder' }),
    el('span', { className: 'muted', textContent: s.folder || '' }),
    el('label', { textContent: 'Monitor' }),
    monitor,
    el('label', { textContent: 'Quality profile' }),
    profile,
    el('label', { textContent: 'Series type' }),
    type,
    el('label', { textContent: 'Season folders' }),
    seasonFolder,
    el('span'),
    el('button', {
      type: 'button',
      className: 'primary',
      textContent: `Add ${s.title}`,
      tip: `Add ${s.title} to the library; nothing is searched for yet`,
      onclick: add,
    }),
  ]);
}
