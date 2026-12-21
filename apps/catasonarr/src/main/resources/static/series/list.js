// The Series page (orch.md decisions 109, 128, 163 and 173): every series in the library, filtered and in the order
// chosen, with the actions on all of them.

/** The series page's filter, kept when the page is drawn again. */
let seriesFilter = '';

/** The series list's filters (orch.md decision 163): empty is any. */
const seriesFilters = { monitoring: '', monitored: '', upgrades: '', profile: '', match: '', rating: '' };

/** The series list's order (orch.md decision 173), as kept in the browser. */
const seriesOrder = keptSeriesOrder();

/** The series in the library, as posters, with a filter. */
async function seriesPage() {
  // The last list, kept in the browser, is shown at once and replaced when Catasonarr answers (orch.md decision 128)
  const mine = generation;
  const kept = keptSeries();
  let series = kept || (await api('GET', '/api/v3/series')).map(slimSeries);
  const grid = el('div', { className: 'grid' });
  const count = el('span', { className: 'muted' });
  const filter = el('input', {
    type: 'search',
    placeholder: 'Filter',
    value: seriesFilter,
    'aria-label': 'Filter the series',
  });
  // Orch.md decision 163: by how they are monitored, whether, their upgrades and their profile
  const profiles = await api('GET', '/api/v3/qualityprofile').catch(() => []);
  // Orch.md decision 178: the filters in a panel under Filters ▾, the active ones as chips, so the row never wraps
  const named = new Map();
  const choice = (key, label, tip, options, name) => {
    const select = el(
      'select',
      { 'aria-label': label, tip },
      [['', label], ...options].map(([v, t]) => el('option', { value: v, textContent: t })),
    );
    select.value = seriesFilters[key];
    select.dataset.key = key;
    named.set(key, name);
    select.addEventListener('change', () => {
      seriesFilters[key] = select.value;
      draw();
    });
    return select;
  };
  const filters = [
    choice(
      'monitoring',
      'Any monitoring',
      'Only the series monitored this way',
      [...MONITOR_OPTIONS, ['notSet', 'Not set']],
      'Monitoring',
    ),
    choice(
      'monitored',
      'Monitored or not',
      'Only the series monitored, or not',
      [
        ['yes', 'Monitored'],
        ['no', 'Not monitored'],
      ],
      'Monitored',
    ),
    choice(
      'upgrades',
      'Upgrades or not',
      'Only the series that upgrade by themselves, or not',
      [
        ['yes', 'Upgrade automatically'],
        ['no', 'Upgrade on request'],
      ],
      'Upgrades',
    ),
    choice(
      'profile',
      'Any profile',
      'Only the series with this quality profile',
      profiles.map((p) => [String(p.id), p.name]),
      'Profile',
    ),
    // Orch.md decision 176: those a rescan saw in what may be another series' folder
    choice(
      'match',
      'Any folder',
      'Only the series that may be in another series’ folder (Fix match puts them right)',
      [['suspect', '⚠ May be in another’s folder']],
      'Folder',
    ),
    // Orch.md decision 200: IMDb's rating (TVmaze's when IMDb has none)
    choice(
      'rating',
      'Any rating',
      'Only the series rated this much or more (IMDb’s rating, else TVmaze’s), or those without one',
      [
        ['9', '★ 9 or more'],
        ['8', '★ 8 or more'],
        ['7', '★ 7 or more'],
        ['6', '★ 6 or more'],
        ['5', '★ 5 or more'],
        ['none', 'No rating'],
      ],
      'Rating',
    ),
  ];
  const panel = el('div', { className: 'filters-panel', hidden: true, 'data-testid': 'filters-panel' }, [
    el(
      'div',
      { className: 'form' },
      filters.flatMap((f) => formRow(named.get(f.dataset.key), f)),
    ),
  ]);
  const filtersButton = el('button', {
    type: 'button',
    className: 'filters-button',
    'aria-haspopup': 'true',
    'aria-expanded': 'false',
    'data-testid': 'filters-button',
    tip: 'Filter by monitoring, upgrades, profile, folder and rating',
    onclick: (e) => {
      e.stopPropagation();
      panel.hidden = !panel.hidden;
      filtersButton.setAttribute('aria-expanded', String(!panel.hidden));
    },
  });
  const chips = el('div', { className: 'filter-chips', 'data-testid': 'filter-chips' });
  const showFilters = () => {
    const active = filters.filter((f) => f.value);
    filtersButton.replaceChildren(
      'Filters ▾',
      active.length ? el('span', { className: 'filters-count', textContent: String(active.length) }) : '',
    );
    chips.replaceChildren(
      ...active.map((f) =>
        el('span', { className: 'filter-chip' }, [
          `${named.get(f.dataset.key)}: ${f.selectedOptions[0].textContent}`,
          el('button', {
            type: 'button',
            className: 'filter-chip-x',
            textContent: '×',
            'aria-label': `Clear ${named.get(f.dataset.key)}`,
            onclick: () => {
              f.value = '';
              seriesFilters[f.dataset.key] = '';
              draw();
            },
          }),
        ]),
      ),
    );
  };
  panel.addEventListener('click', (e) => e.stopPropagation());
  const showAll = button('Show all', 'Clear the filters and show every series', () => {
    filter.value = '';
    seriesFilter = '';
    Object.keys(seriesFilters).forEach((k) => (seriesFilters[k] = ''));
    filters.forEach((f) => (f.value = ''));
    draw();
  });
  const keeps = (s) => {
    const f = seriesFilters;
    return (
      (!f.monitoring || (f.monitoring === 'notSet' ? !s.monitoring : s.monitoring === f.monitoring)) &&
      (!f.monitored || (f.monitored === 'yes') === Boolean(s.monitored)) &&
      (!f.upgrades || (f.upgrades === 'yes') === Boolean(s.autoUpgrades)) &&
      (!f.profile || String(s.qualityProfileId) === f.profile) &&
      (!f.match || matchSuspects.has(s.id)) &&
      (!f.rating || (f.rating === 'none' ? !s.rating : (s.rating || 0) >= Number(f.rating)))
    );
  };
  const draw = () => {
    showFilters();
    const words = filter.value.trim().toLowerCase();
    const shown = orderedSeries(
      series.filter((s) => (!words || s.title.toLowerCase().includes(words)) && keeps(s)),
      seriesOrder,
    );
    count.textContent =
      shown.length === series.length ? `${series.length} series` : `${shown.length} of ${series.length} series`;
    grid.replaceChildren(...orderedCards(shown, seriesOrder));
  };
  const replace = (list) => {
    if (mine !== generation) {
      return; // another page by now
    }
    series = list;
    keepSeries(series);
    draw();
  };
  const reload = async () => {
    try {
      replace((await api('GET', '/api/v3/series')).map(slimSeries));
    } catch (e) {
      toast(`The series shown may be old: ${e.message}`, true);
    }
  };
  const patch = async (id) => {
    try {
      const one = slimSeries(await api('GET', `/api/v3/series/${id}`));
      const at = series.findIndex((x) => x.id === id);
      replace(at < 0 ? [...series, one].sort((a, b) => a.title.localeCompare(b.title)) : series.with(at, one));
    } catch {
      reload();
    }
  };
  filter.addEventListener('input', () => {
    seriesFilter = filter.value;
    draw();
  });
  draw();
  // Only the series that changed is read again; a change without one reads the list again
  onChange = (change) => {
    if (!['series', 'episode', 'episodefile', 'import'].includes(change.entity)) {
      return;
    }
    if (change.entity === 'series' && change.action === 'deleted' && change.seriesId) {
      replace(series.filter((x) => x.id !== change.seriesId));
    } else if (change.seriesId) {
      patch(change.seriesId);
    } else {
      reload();
    }
  };
  // Orch.md decision 164: the search on one row, the actions on another, a thin line between them
  // Orch.md decision 202: Series | Library check, and a line when a series may be in another's folder
  let tabs = seriesTabs('series');
  const warning = el('p', { className: 'library-warning', hidden: true });
  const warn = () => {
    const n = matchSuspects.size;
    warning.hidden = n === 0;
    warning.replaceChildren(
      `⚠ ${n} series may be in another series’ folder, or have files not recognised: `,
      el('a', { href: '#/library-check', textContent: 'Library check' }),
    );
    const fresh = seriesTabs('series');
    tabs.replaceWith(fresh);
    tabs = fresh;
  };
  page.replaceChildren(
    tabs,
    warning,
    el('div', { className: 'toolbar-rows sticky' }, [
      el('div', { className: 'toolbar series-filters' }, [
        filter,
        el('span', { className: 'filters-wrap' }, [filtersButton, panel]),
        chips,
        ...seriesOrderControls(seriesOrder, draw),
        showAll,
        count,
      ]),
      el('div', { className: 'toolbar actions' }, [
        // Orch.md decision 204: Refresh all does both; ▾ the pictures again too, or only the folders (decision 160)
        splitButton(
          'Refresh all',
          'Read every series again from TVmaze, TMDB and IMDb (new episodes and dates; only the pictures that changed are downloaded again), then their folders. Runs in the background',
          () => refresh(),
          [
            [
              'Force refresh all',
              'As Refresh all, and every picture kept by Catasonarr is deleted and downloaded again. Runs in the background',
              () => forceRefreshAll(),
            ],
            [
              'Only rescan the folders',
              'Read every series’ folder again, without the internet: new, changed and missing files. A file found that Catasonarr did not import goes to the history (File found on disk), the audit and an alert. Runs in the background',
              () => command({ name: 'RescanSeries' }, 'Rescan of every series'),
            ],
          ],
        ),
        button(
          'Upgrades…',
          'Choose which series upgrade their files by themselves (orch.md decision 161)',
          async () => {
            try {
              upgradesDialog(await api('GET', '/api/v1/series/upgrades'));
            } catch (e) {
              toast(e.message, true);
            }
          },
        ),
        button('Monitoring…', 'Choose how many series are monitored at once: e.g. only future episodes', async () => {
          try {
            monitoringDialog(await api('GET', '/api/v1/series/upgrades'), () => reload());
          } catch (e) {
            toast(e.message, true);
          }
        }),
        button('Rename…', 'See which series the naming would rename (names, folders, files) and choose', () =>
          renameLibraryDialog(),
        ),
      ]),
    ]),
    series.length
      ? grid
      : el('div', { className: 'empty' }, [
          el('img', { src: 'catasonarr-icon.svg', alt: '' }),
          el('p', {}, [
            'No series yet: ',
            el('a', { href: '#/add', textContent: 'add one', tip: 'Search TVmaze for a series and add it' }),
            ' or ',
            el('a', {
              href: '#/import',
              textContent: 'import the ones on the NAS',
              tip: 'Add the series already in a root folder on the NAS',
            }),
            '.',
          ]),
        ]),
  );
  if (kept) {
    reload(); // what the browser kept is shown; Catasonarr's answer replaces it
  } else {
    keepSeries(series);
  }
  readSuspects().then(() => {
    if (mine === generation) {
      warn();
      draw();
    }
  });
}

/** Where the browser keeps the last list of series (orch.md decision 128); v3 with what the orders read (173). */
const SERIES_KEPT = 'catasonarr.series.v3';

/** The list kept before the orders: no longer read, so taken away. */
const SERIES_KEPT_BEFORE = 'catasonarr.series.v2';

/**
 * The fields of a series the page's cards need, so the list kept in the browser stays small.
 *
 * @param {object} s a series, as /api/v3/series answers
 * @returns {object} its id, title, year, network, status, poster, episode counts and what the filters and the orders
 *   read
 */
function slimSeries(s) {
  const stats = s.statistics || {};
  return {
    id: s.id,
    title: s.title,
    sortTitle: s.sortTitle,
    originalTitle: s.originalTitle,
    year: s.year,
    network: s.network,
    status: s.status,
    remotePoster: s.remotePoster,
    statistics: {
      episodeFileCount: stats.episodeFileCount || 0,
      episodeCount: stats.episodeCount || 0,
      sizeOnDisk: stats.sizeOnDisk || 0,
      lastFileAdded: stats.lastFileAdded || null,
    },
    // For the orders (orch.md decision 173)
    genres: s.genres || [],
    added: s.added || null,
    nextAiring: s.nextAiring || null,
    rating: (s.ratings && s.ratings.value) || null,
    // For the list's filters (orch.md decision 163)
    monitored: s.monitored,
    monitoring: s.monitoring || null,
    autoUpgrades: Boolean(s.autoUpgrades),
    qualityProfileId: s.qualityProfileId,
  };
}

/**
 * The last list of series the browser kept, or null.
 *
 * @returns {Array<object>|null} the list
 */
function keptSeries() {
  try {
    const list = JSON.parse(localStorage.getItem(SERIES_KEPT));
    return Array.isArray(list) ? list : null;
  } catch {
    return null;
  }
}

/**
 * Keeps the list of series in the browser; nothing happens when the browser refuses.
 *
 * @param {Array<object>} list the list
 */
function keepSeries(list) {
  try {
    localStorage.removeItem(SERIES_KEPT_BEFORE);
    localStorage.setItem(SERIES_KEPT, JSON.stringify(list));
  } catch {
    // private browsing or full: the page just reads the list each time
  }
}

/**
 * A series' card: its poster, whether it is on air, whether its episodes are on the NAS, and on hover its details.
 *
 * @param {object} s the series, as slimSeries keeps it
 * @param {string} [note] what the order chosen reads of it, shown on hover (orch.md decision 173)
 * @returns {HTMLElement} the card
 */
function seriesCard(s, note = '') {
  const stats = s.statistics || {};
  const percent = stats.episodeCount ? (stats.episodeFileCount * 100) / stats.episodeCount : 0;
  const ended = s.status === 'ended';
  // The original name, when the series goes by another (orch.md decision 146)
  const original = s.originalTitle && s.originalTitle !== s.title ? s.originalTitle : '';
  // No tooltip on the card: its title and the rest are on it (orch.md decision 179)
  return el('a', { className: 'card', href: `#/series/${s.id}` }, [
    seriesPoster(s),
    el('span', { className: `card-status ${ended ? 'ended' : ''}`, textContent: ended ? 'Ended' : 'On air' }),
    // Orch.md decision 176: the folder may be another series'
    matchSuspects.has(s.id)
      ? el('span', {
          className: 'card-suspect',
          textContent: '⚠',
          tip: `This folder may be another series’: ${matchSuspects.get(s.id).why}. Its page has Fix match…`,
          'aria-label': 'May be in another series’ folder',
        })
      : null,
    percent >= 100
      ? el('span', { className: 'card-state', textContent: '✓', 'aria-hidden': 'true' })
      : percent > 0
        ? el('span', { className: 'card-state partial', textContent: '–', 'aria-hidden': 'true' })
        : null,
    el('div', { className: 'card-overlay' }, [
      el('div', { className: 'muted', textContent: [s.year, s.network].filter(Boolean).join(' · ') }),
      el('div', { className: 'card-title', textContent: s.title }),
      original ? el('div', { className: 'card-original', textContent: original }) : null,
      el('div', {
        className: 'muted',
        textContent: `${stats.episodeFileCount || 0}/${stats.episodeCount || 0} episodes`,
      }),
      note ? el('div', { className: 'card-note', textContent: note }) : null,
    ]),
    el('div', { className: 'progress card-progress' }, [el('span', { style: `width: ${percent}%` })]),
  ]);
}

/** Refreshes every series and downloads every picture again, after asking (orch.md decision 128). */
async function forceRefreshAll() {
  if (
    !window.confirm(
      'Read every series again and delete and download again every picture Catasonarr keeps? It takes a while.',
    )
  ) {
    return;
  }
  await command({ name: 'RefreshSeries', forceMediaCovers: true }, 'Force refresh of every series and picture');
}

// The filters' panel closes on a click elsewhere, or Escape (orch.md decision 178)
document.addEventListener('click', () => {
  document.querySelectorAll('.filters-panel:not([hidden])').forEach((p) => (p.hidden = true));
});
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    document.querySelectorAll('.filters-panel:not([hidden])').forEach((p) => (p.hidden = true));
  }
});
