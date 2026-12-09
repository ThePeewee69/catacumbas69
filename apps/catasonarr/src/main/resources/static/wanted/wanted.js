// Wanted (orch.md decisions 145, 149 and 158): Missing and Cutoff unmet, by series.

/** The wanted list's page shown. */
let wantedPageNumber = 1;

/** Whether the wanted lists show unmonitored episodes too. */
let wantedUnmonitored = false;

/** The episodes chosen in the list shown, by id. */
const wantedChosen = new Set();

/** The series of each episode chosen, by the episode's id: Keep upgrading turns them on (orch.md decision 161). */
const wantedChosenSeries = new Map();

/** What the wanted lists' series box holds: only the series whose name has it (orch.md decision 158). */
let wantedSeriesText = '';

/** The series' ids and names, for the box's suggestions and its filter; read once per visit to Wanted. */
let wantedSeriesNames = null;

/**
 * The series the box's text picks: every one whose name, or original name, has it.
 *
 * @returns {Array<{id: number, title: string}>|null} the series, or null when the box is empty
 */
function wantedSeriesPicked() {
  const words = plainName(wantedSeriesText.trim());
  if (!words || !wantedSeriesNames) {
    return null;
  }
  return wantedSeriesNames.filter(
    (s) => plainName(s.title).includes(words) || plainName(s.originalTitle).includes(words),
  );
}

/** Each wanted list's columns: key, heading, highest first. The first, without a key, holds the boxes. */
const WANTED_COLUMNS = {
  missing: [
    [null, ''],
    ['series.sortTitle', 'Series'],
    ['episode', 'Episode'],
    ['title', 'Title'],
    ['episodes.airDateUtc', 'Aired', true],
    [null, ''],
  ],
  cutoff: [
    [null, ''],
    ['series.sortTitle', 'Series'],
    ['episode', 'Episode'],
    ['title', 'Title'],
    ['episodes.airDateUtc', 'Aired', true],
    ['quality', 'File', true],
    [null, ''],
  ],
};

/** How often the page looks again while Catasonarr is still filling the lists in, in ms. */
const WANTED_CALCULATING_POLL = 4000;

/**
 * Wanted: the episodes missing and those below their profile's cutoff, in two tabs with their counts.
 *
 * @param {string} tab missing or cutoff
 */
async function wantedPage(tab) {
  wantedPageNumber = 1;
  wantedChosen.clear();
  wantedChosenSeries.clear();
  wantedSeriesNames = null;
  await (tab === 'upgrading' ? wantedUpgradingView() : wantedView(tab));
}

/**
 * Wanted's tabs: the two lists with their counts, and the series that upgrade by themselves (orch.md decision 161).
 *
 * @param {object} counts from /api/v3/wanted/count
 * @param {number} upgrading how many series upgrade by themselves
 * @param {string} tab missing, cutoff or upgrading
 * @returns {HTMLElement} the tabs
 */
function wantedTabs(counts, upgrading, tab) {
  return tabBar(
    [
      ['missing', `Missing (${counts.missing})`, '#/wanted', 'Episodes already aired, without a file'],
      [
        'cutoff',
        `Cutoff unmet (${counts.cutoffUnmet})`,
        '#/wanted/cutoff',
        'Episodes whose file is below its profile’s cutoff',
      ],
      [
        'upgrading',
        `Upgrading (${upgrading})`,
        '#/wanted/upgrading',
        'The series that upgrade their files below the cutoff by themselves (RSS sync)',
      ],
    ],
    tab,
  );
}

/**
 * Draws a wanted list: one page of 50, sorted and paged by Catasonarr, and both counts from the light count
 * (decision 149); the tabs, the buttons and the headings stay in place while it scrolls. While Catasonarr is still
 * filling the lists in (the first start after decision 149), it says so and looks again every few seconds.
 *
 * @param {string} tab missing or cutoff
 */
async function wantedView(tab) {
  const pageSize = 50;
  const order = activityOrder(`wanted-${tab}`, { sort: 'episodes.airDateUtc', desc: true });
  if (!wantedSeriesNames) {
    const list = keptSeries() || (await api('GET', '/api/v3/series')).map(slimSeries);
    wantedSeriesNames = list
      .map((x) => ({ id: x.id, title: x.title, originalTitle: x.originalTitle }))
      .sort((a, b) => a.title.localeCompare(b.title));
  }
  const picked = wantedSeriesPicked();
  // No series has the name typed: -1 is no series, so the lists are empty
  const only = picked ? `&seriesIds=${picked.length ? picked.map((x) => x.id).join(',') : -1}` : '';
  const monitored = `monitored=${!wantedUnmonitored}${only}`;
  const sortQuery = `&sortKey=${order.sort}&sortDirection=${order.desc ? 'descending' : 'ascending'}`;
  const [found, counts, upgradesList] = await Promise.all([
    api(
      'GET',
      `/api/v3/wanted/${tab}?includeSeries=true&lightSeries=true&${monitored}` +
        `&page=${wantedPageNumber}&pageSize=${pageSize}${sortQuery}`,
    ),
    api('GET', `/api/v3/wanted/count?${monitored}`),
    api('GET', '/api/v1/series/upgrades'),
  ]);
  const records = found.records;
  const total = found.totalRecords;
  const upgrading = new Set(upgradesList.filter((x) => x.autoUpgrades).map((x) => x.id));
  const tabs = wantedTabs(counts, upgrading.size, tab);
  const pages = Math.max(1, Math.ceil(total / pageSize));
  const searchName = tab === 'missing' ? 'MissingEpisodeSearch' : 'CutoffUnmetEpisodeSearch';
  const searchChosen = () =>
    command({ name: 'EpisodeSearch', episodeIds: [...wantedChosen] }, `Search for ${wantedChosen.size} episodes`);
  const chosenButton = button('Search selected', 'Search the indexers for the episodes chosen', () => {
    if (tab !== 'cutoff') {
      searchChosen();
      return;
    }
    const series = [...wantedChosenSeries.values()];
    cutoffSearchDialog(`Search for better releases of the ${wantedChosen.size} episodes chosen?`, async (keep) => {
      await searchChosen();
      if (keep) {
        await keepUpgrading(series);
      }
    });
  });
  const refreshChosen = () => {
    chosenButton.disabled = wantedChosen.size === 0;
    chosenButton.textContent = wantedChosen.size ? `Search selected (${wantedChosen.size})` : 'Search selected';
  };
  const box = (w) =>
    el('input', {
      type: 'checkbox',
      checked: wantedChosen.has(w.id),
      'aria-label': `Choose ${w.series ? w.series.title : ''} ${episodeCode(w)}`,
      tip: 'Choose this episode for Search selected',
      onchange: (ev) => {
        if (ev.target.checked) {
          wantedChosen.add(w.id);
          wantedChosenSeries.set(w.id, w.seriesId);
        } else {
          wantedChosen.delete(w.id);
          wantedChosenSeries.delete(w.id);
        }
        refreshChosen();
      },
    });
  const rows = records.map((w) =>
    el('tr', { className: w.monitored ? '' : 'unmonitored' }, [
      el('td', {}, [box(w)]),
      el('td', {}, [
        w.series
          ? el('a', { href: `#/series/${w.seriesId}`, textContent: w.series.title, tip: 'Open the series' })
          : '',
        tab === 'cutoff' && upgrading.has(w.seriesId)
          ? el('span', {
              className: 'badge upgrading',
              textContent: 'auto',
              tip: 'This series upgrades by itself (Wanted → Upgrading)',
            })
          : null,
      ]),
      el('td', { textContent: episodeCode(w) }),
      el('td', { textContent: w.title || 'TBA' }),
      el('td', { textContent: w.airDateUtc ? dateTime(w.airDateUtc) : '' }),
      tab === 'cutoff'
        ? el('td', {}, [
            w.episodeFile
              ? el('span', {
                  className: 'badge',
                  textContent: qualityName(w.episodeFile.quality),
                  tip: `${w.episodeFile.relativePath} · score ${w.episodeFile.customFormatScore}`,
                })
              : '',
          ])
        : null,
      el('td', { className: 'actions' }, [
        button('Search', 'Search the indexers for this episode and grab the best release', () => {
          const one = () => command({ name: 'EpisodeSearch', episodeIds: [w.id] }, `Search for ${episodeCode(w)}`);
          if (tab !== 'cutoff' || upgrading.has(w.seriesId)) {
            one();
            return;
          }
          cutoffSearchDialog(
            `Search for a better release of ${w.series ? w.series.title : ''} ${episodeCode(w)}?`,
            async (keep) => {
              await one();
              if (keep) {
                await keepUpgrading([w.seriesId]);
              }
            },
          );
        }),
        button('Interactive…', 'See every release the indexers have for this episode, and pick one', () =>
          interactiveSearch(`episodeId=${w.id}`, `${w.series ? w.series.title : ''} ${episodeCode(w)}`),
        ),
      ]),
    ]),
  );
  const thead = el('thead');
  const tbody = el('tbody', {}, rows);
  const sorted = async () => {
    wantedPageNumber = 1;
    thead.replaceChildren(sortingHeadings(WANTED_COLUMNS[tab], order, `wanted-${tab}`, sorted));
    tbody.classList.add('reordering');
    const y = window.scrollY;
    await wantedView(tab);
    window.scrollTo(0, y);
  };
  thead.append(sortingHeadings(WANTED_COLUMNS[tab], order, `wanted-${tab}`, sorted));
  const go = async (n) => {
    wantedPageNumber = n;
    await wantedView(tab);
    window.scrollTo(0, 0);
  };
  const shown = el('input', {
    type: 'checkbox',
    checked: wantedUnmonitored,
    tip: 'Show the unmonitored episodes too (Search all still searches only the monitored)',
    onchange: (ev) => {
      wantedUnmonitored = ev.target.checked;
      wantedPageNumber = 1;
      wantedChosen.clear();
      wantedChosenSeries.clear();
      wantedView(tab);
    },
  });
  const seriesBox = wantedSeriesBox(tab, picked);
  const pageBox = el('input', {
    type: 'checkbox',
    'aria-label': 'Choose every episode of this page',
    tip: 'Choose every episode of this page',
    onchange: (ev) => {
      records.forEach((w) => {
        if (ev.target.checked) {
          wantedChosen.add(w.id);
          wantedChosenSeries.set(w.id, w.seriesId);
        } else {
          wantedChosen.delete(w.id);
          wantedChosenSeries.delete(w.id);
        }
      });
      tbody.querySelectorAll('input[type=checkbox]').forEach((b) => {
        b.checked = ev.target.checked;
      });
      refreshChosen();
    },
  });
  const previous = button('‹ Previous', 'The previous page', () => go(wantedPageNumber - 1));
  const next = button('Next ›', 'The next page', () => go(wantedPageNumber + 1));
  // Orch.md decision 164: the search (the series, Unmonitored too, the pages) on one row, the actions on another
  const searchRow = el('div', { className: 'toolbar' }, [
    seriesBox,
    el('label', {}, [shown, ' Unmonitored too']),
    previous,
    el('span', { className: 'muted', textContent: `Page ${wantedPageNumber} of ${pages} (${total})` }),
    next,
  ]);
  const actionsRow = el('div', { className: 'toolbar actions' }, [
    el('label', {}, [pageBox, ' This page']),
    chosenButton,
    button(
      'Search all',
      tab === 'missing'
        ? 'Search the indexers for every monitored missing episode; asks first'
        : 'Search for better releases of every monitored episode below its cutoff; asks first',
      () => {
        const of = picked ? ` of ${picked.length === 1 ? picked[0].title : `${picked.length} series`}` : '';
        const question = `Search all ${total} ${tab === 'missing' ? 'missing episodes' : 'episodes below their cutoff'}${of}? Each one is a search on every indexer that works: many requests, which some indexers limit.`;
        const which = !picked
          ? {}
          : picked.length === 1
            ? { seriesId: picked[0].id }
            : { seriesIds: picked.map((x) => x.id) };
        if (tab === 'cutoff') {
          // Keep upgrading turns on every series searched: those of the box, or all with a file below the cutoff
          cutoffSearchDialog(question, (keep) =>
            command({ name: searchName, ...which, keepUpgrading: keep }, `Search for every upgrade${of}`),
          );
        } else if (window.confirm(question)) {
          command({ name: searchName, ...which }, `Search for every missing episode${of}`);
        }
      },
    ),
  ]);
  const toolbar = el('div', { className: 'toolbar-rows' }, [searchRow, actionsRow]);
  refreshChosen();
  const calculating = counts.calculating
    ? el('p', {
        className: 'notice calculating',
        textContent:
          `Calculating… ${counts.done} of ${counts.total} series done. ` +
          'The lists are not complete until it ends; this page looks again by itself.',
      })
    : null;
  page.replaceChildren(
    activityHead(tabs, toolbar),
    ...(calculating ? [calculating] : []),
    rows.length
      ? el('table', { className: 'activity sticky-head wanted' }, [thead, tbody])
      : el('p', {
          className: 'empty',
          textContent: counts.calculating
            ? 'Calculating…'
            : tab === 'missing'
              ? 'Nothing missing: every aired episode is on the NAS.'
              : 'Every file has met its cutoff.',
        }),
  );
  previous.disabled = wantedPageNumber <= 1;
  next.disabled = wantedPageNumber >= pages;
  if (counts.calculating) {
    const mine = generation;
    setTimeout(() => {
      if (mine === generation) {
        redraw(() => wantedView(tab));
      }
    }, WANTED_CALCULATING_POLL);
  }
  onChange = (change) => {
    if (['episodefile', 'episode', 'series', 'wanted'].includes(change.entity)) {
      redraw(() => wantedView(tab)); // read again, with what changed
    }
  };
}

/**
 * The wanted lists' series box (orch.md decision 158): it suggests the series' names as they are typed, and the lists,
 * their counts and Search all keep only the series whose name has what it holds (several, when several do).
 *
 * @param {string} tab missing or cutoff
 * @param {Array<{id: number, title: string}>|null} picked the series it picks now, or null when empty
 * @returns {HTMLElement} the box, its suggestions and how many series it picks
 */
function wantedSeriesBox(tab, picked) {
  const input = el('input', {
    type: 'search',
    id: 'wanted-series',
    className: 'wanted-series',
    placeholder: 'Series',
    value: wantedSeriesText,
    'aria-label': 'Only the series whose name has this',
    tip: 'Only the series whose name has this: the lists, their counts and Search all',
  });
  const names = el(
    'datalist',
    { id: 'wanted-series-suggestions' },
    wantedSeriesNames.map((x) => el('option', { value: x.title })),
  );
  input.setAttribute('list', names.id);
  let timer;
  input.addEventListener('input', () => {
    clearTimeout(timer);
    timer = setTimeout(async () => {
      const caret = input.selectionStart;
      wantedSeriesText = input.value;
      wantedPageNumber = 1;
      wantedChosen.clear();
      wantedChosenSeries.clear();
      await wantedView(tab);
      // The page was drawn again: back to the box, where the typing was
      const again = document.getElementById('wanted-series');
      if (again) {
        again.focus();
        again.setSelectionRange(caret, caret);
      }
    }, 300);
  });
  const found = picked
    ? el('span', {
        className: 'muted small',
        textContent: picked.length === 1 ? '1 series' : `${picked.length} series`,
        tip: picked.map((x) => x.title).join(', ') || 'No series has this name',
      })
    : null;
  return el('span', { className: 'wanted-series-box' }, [input, names, ...(found ? [found] : [])]);
}
