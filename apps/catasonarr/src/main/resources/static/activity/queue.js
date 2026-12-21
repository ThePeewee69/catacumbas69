// Activity → Queue (orch.md decisions 122 and 156): the downloads, in batches.

/**
 * Seconds from Sonarr's time left.
 *
 * @param {string} [left] e.g. 02:38:45, or 1.02:38:45 with days
 * @returns {number} the seconds; unknown last
 */
function secondsLeft(left) {
  if (!left) {
    return Number.MAX_SAFE_INTEGER;
  }
  const [days, clock] = left.includes('.') ? left.split('.') : ['0', left];
  const [h, m, sec] = clock.split(':').map(Number);
  return Number(days) * 86400 + h * 3600 + m * 60 + (sec || 0);
}

/** The queue's columns: key, heading, highest first. */
const QUEUE_COLUMNS = [
  [null, ''],
  ['series', 'Series'],
  ['episode', 'Episode'],
  ['title', 'Release'],
  ['quality', 'Quality', true],
  ['state', 'State'],
  ['progress', 'Progress', true],
  ['timeleft', 'Time left'],
  ['client', 'Client'],
  [null, ''],
];

/** What each of the queue's columns sorts by. */
const QUEUE_SORT = {
  series: (q) => (q.series ? q.series.sortTitle || q.series.title : ''),
  episode: (q) => [
    q.series ? q.series.sortTitle || q.series.title : '',
    q.episode ? q.episode.seasonNumber : -1,
    q.episode ? q.episode.episodeNumber : -1,
  ],
  title: (q) => q.title,
  quality: (q) => qualityOrder(q.quality),
  state: (q) => queueStateText(q),
  progress: (q) => (q.size ? (q.size - q.sizeleft) / q.size : 0),
  timeleft: (q) => secondsLeft(q.timeleft),
  client: (q) => [q.downloadClient, q.indexer].filter(Boolean).join(' · '),
};

/**
 * What the queue says of an item's state.
 *
 * @param {object} q the queue item
 * @returns {string} e.g. downloading, importPending, held back (delay profile)
 */
function queueStateText(q) {
  return q.status === 'delay' ? 'held back (delay profile)' : q.trackedDownloadState || q.status;
}

/**
 * Everything a queue item shows, in small letters, for the filter (orch.md decision 186).
 *
 * @param {object} q the queue item
 * @returns {string} its text
 */
function queueText(q) {
  return [
    q.series ? q.series.title : '',
    q.episode ? `${episodeCode(q.episode)} ${q.episode.title || ''}` : '',
    q.title,
    qualityName(q.quality),
    queueStateText(q),
    ...(q.statusMessages || []).flatMap((m) => [m.title, ...m.messages]),
    q.stalled ? 'stalled' : '',
    q.downloadClient,
    q.indexer,
  ]
    .filter(Boolean)
    .join(' ')
    .toLowerCase();
}

/** The queue toolbar's icons (orch.md decision 196): lines drawn like the sidebar's. */
const QUEUE_ICONS = {
  refresh: ['M20 11a8 8 0 0 0-14.3-4.9L4 8', 'M4 4v4h4', 'M4 13a8 8 0 0 0 14.3 4.9L20 16', 'M20 20v-4h-4'],
  rss: ['M5 19h.01', 'M5 12a7 7 0 0 1 7 7', 'M5 5a14 14 0 0 1 14 14'],
  only: ['M4 5h16l-6 7v6l-4 2v-8z'],
  grab: ['M12 4v11', 'M7 10l5 5 5-5', 'M5 20h14'],
  remove: ['M4 7h16', 'M9 7V4h6v3', 'M6 7l1 13h10l1-13', 'M10 11v6M14 11v6'],
  clear: ['M6 6l12 12', 'M18 6L6 18'],
};

/**
 * A button that shows only an icon; its words are the tooltip and what a screen reader says.
 *
 * @param {string} icon a key of QUEUE_ICONS
 * @param {string} tip what it does
 * @param {Function} onclick what it does when clicked
 * @param {string} [className] e.g. danger
 * @returns {HTMLButtonElement} the button
 */
function iconButton(icon, tip, onclick, className = '') {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  QUEUE_ICONS[icon].forEach((d) => {
    const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    path.setAttribute('d', d);
    svg.append(path);
  });
  return el(
    'button',
    { type: 'button', className: `icon-button ${className}`.trim(), tip, onclick, 'aria-label': tip },
    [svg],
  );
}

/** The queue's filter: kept while the queue is read again, empty once another page is opened (decision 186). */
let queueFilterText = '';

/** The series the queue shows, none for all: kept like the filter's words (orch.md decision 193). */
const queueFilterSeries = new Set();
window.addEventListener('hashchange', () => {
  if (location.hash !== '#/activity') {
    queueFilterText = '';
    queueFilterSeries.clear();
  }
});

/** The queue's next reading, so only one is waiting. */
let queueTimer;

/** The queue items ticked for a batch (orch.md decision 156), kept while the queue is read again. */
const queueSelected = new Set();

/**
 * The queue: each download's episodes, with its progress, state and messages; held-back releases too.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function queueView(tabs) {
  const mine = generation;
  const all = await api(
    'GET',
    '/api/v3/queue?page=1&pageSize=500&includeSeries=true&includeEpisode=true&includeUnknownSeriesItems=true',
  );
  // The downloads in Needs attention or Stalled are there only, not here too (orch.md decision 201)
  const records = all.records.filter((q) => !q.problem);
  const data = { ...all, records, totalRecords: all.totalRecords - (all.records.length - records.length) };
  const rowOf = (q) => {
    const done = q.size ? Math.round(((q.size - q.sizeleft) / q.size) * 100) : 0;
    const messages = (q.statusMessages || []).flatMap((m) => m.messages.map((text) => `${m.title}: ${text}`));
    if (q.stalled) {
      messages.push('Stalled: the torrent finds no one to download from'); // orch.md decision 157
    }
    const state = queueStateText(q);
    const tick = tickBox(queueSelected.has(q.id), 'Tick it for Grab selected or Remove selected');
    tick.setAttribute('aria-label', `Select ${q.title}`);
    tick.addEventListener('change', () => {
      if (tick.checked) {
        queueSelected.add(q.id);
      } else {
        queueSelected.delete(q.id);
      }
      showSelection();
    });
    ticks.set(q.id, tick);
    return el('tr', { className: q.trackedDownloadStatus === 'ok' ? '' : q.trackedDownloadStatus }, [
      el('td', { className: 'select' }, [tick]),
      el('td', { className: 'queue-series' }, [
        // The name shows only this series; ↗ opens it (orch.md decision 193)
        q.series
          ? el('button', {
              type: 'button',
              className: 'series-name',
              textContent: q.series.title,
              tip: 'Show only this series in the queue',
              onclick: () => filterSeries([q.seriesId]),
            })
          : '?',
        q.series
          ? el('a', {
              href: `#/series/${q.seriesId}`,
              className: 'open-series',
              textContent: '↗',
              tip: 'Open the series',
              'aria-label': `Open ${q.series.title}`,
            })
          : null,
      ]),
      el('td', { textContent: q.episode ? `${episodeCode(q.episode)} ${q.episode.title || ''}` : '' }),
      el('td', { className: 'release-title', textContent: q.title }),
      el('td', { textContent: qualityName(q.quality) }),
      el('td', {}, [
        el('div', { textContent: state }),
        ...messages.map((m) => el('div', { className: 'muted small', textContent: m })),
      ]),
      el(
        'td',
        {},
        q.importProgress
          ? // Being imported (orch.md decision 196): how far, and which file
            [
              progressBar(
                q.importProgress.percent,
                `Importing · file ${q.importProgress.file} of ${q.importProgress.files}`,
              ),
            ]
          : [
              el('div', { className: 'progress', title: `${done}%` }, [el('span', { style: `width:${done}%` })]),
              el('div', { className: 'muted small', textContent: `${done}% of ${bytes(q.size)}` }),
            ],
      ),
      el('td', { textContent: q.timeleft || '—' }),
      el('td', { textContent: [q.downloadClient, q.indexer].filter(Boolean).join(' · ') }),
      el('td', { className: 'actions' }, [
        q.downloadId && q.trackedDownloadState === 'importBlocked' && q.seriesId
          ? button('Import…', 'Choose its files and import them anyway, whatever they were rejected for', () =>
              importAnyway(q),
            )
          : null,
        q.downloadId
          ? null
          : button('Grab now', 'Grab this held-back release now, without waiting', async () => {
              try {
                await api('POST', `/api/v3/queue/grab/${q.id}`);
                toast('Grabbed');
                route();
              } catch (e) {
                toast(e.message, true);
              }
            }),
        q.stalled
          ? button('Replace…', 'Give up this stalled release and search for another; asks first', () =>
              replaceInQueue(q, data.records),
            )
          : null,
        button(
          'Remove…',
          'Remove this download (all its episodes) from the queue; asks what else to do',
          () => removeFromQueue([q]),
          'danger',
        ),
      ]),
    ]);
  };
  // A batch: the items ticked, kept while the queue is read again (orch.md decision 156)
  const present = new Set(data.records.map((q) => q.id));
  [...queueSelected].filter((id) => !present.has(id)).forEach((id) => queueSelected.delete(id));
  const ticks = new Map();
  // Only the items the filter shows are ticked or acted on (orch.md decision 186)
  // and only the series chosen, when some are (orch.md decision 193)
  const shown = () => {
    const words = queueFilterText.toLowerCase().split(/\s+/).filter(Boolean);
    return data.records.filter(
      (q) =>
        (!queueFilterSeries.size || queueFilterSeries.has(q.seriesId)) && words.every((w) => queueText(q).includes(w)),
    );
  };
  const selected = () => shown().filter((q) => queueSelected.has(q.id));
  const allTick = tickBox(false, 'Tick every item shown, or none');
  allTick.setAttribute('aria-label', 'Select every item shown');
  allTick.addEventListener('change', () => {
    shown().forEach((q) => (allTick.checked ? queueSelected.add(q.id) : queueSelected.delete(q.id)));
    showSelection();
  });
  const seriesInQueue = [
    ...new Map(data.records.filter((q) => q.series).map((q) => [q.seriesId, q.series.title])).entries(),
  ].sort((a, b) => a[1].localeCompare(b[1]));
  // A series no longer in the queue is no longer filtered for
  [...queueFilterSeries]
    .filter((id) => !seriesInQueue.some(([s]) => s === id))
    .forEach((id) => {
      queueFilterSeries.delete(id);
    });
  const count = el('span', { className: 'muted' });
  const grabSelected = iconButton('grab', 'Grab the ticked held-back releases now, without waiting', async () => {
    const held = selected().filter((q) => !q.downloadId);
    try {
      await api('POST', '/api/v3/queue/grab/bulk', { ids: held.map((q) => q.id) });
      held.forEach((q) => queueSelected.delete(q.id));
      toast(`Grabbed ${held.length}`);
      route();
    } catch (e) {
      toast(e.message, true);
    }
  });
  const removeSelected = iconButton(
    'remove',
    'Remove the ticked items from the queue; asks what else to do',
    () => removeFromQueue(selected()),
    'danger',
  );
  const clearSelection = iconButton('clear', 'Untick every item', () => {
    queueSelected.clear();
    showSelection();
  });
  // Only the series of the ticked items (orch.md decision 193)
  const onlyTheseSeries = iconButton('only', 'Show only the series of the ticked items', () =>
    filterSeries([
      ...new Set(
        selected()
          .filter((q) => q.series)
          .map((q) => q.seriesId),
      ),
    ]),
  );
  // The series filter: one series, or those set by a name or Only these series (orch.md decision 193)
  const seriesFilter = el('select', { className: 'queue-series-filter', tip: 'Show only the items of a series' });
  seriesFilter.setAttribute('aria-label', 'Show only the items of a series');
  const showSeriesFilter = () => {
    const several = queueFilterSeries.size > 1;
    seriesFilter.replaceChildren(
      el('option', { value: '', textContent: 'All series' }),
      ...(several ? [el('option', { value: 'several', textContent: `${queueFilterSeries.size} series` })] : []),
      ...seriesInQueue.map(([id, title]) => el('option', { value: String(id), textContent: title })),
    );
    seriesFilter.value = several ? 'several' : queueFilterSeries.size ? String([...queueFilterSeries][0]) : '';
  };
  seriesFilter.addEventListener('change', () => {
    if (seriesFilter.value !== 'several') {
      filterSeries(seriesFilter.value ? [Number(seriesFilter.value)] : []);
    }
  });
  const filterSeries = (ids) => {
    queueFilterSeries.clear();
    ids.forEach((id) => queueFilterSeries.add(id));
    showSeriesFilter();
    draw();
    showSelection();
  };
  const showSelection = () => {
    const chosen = selected();
    const visible = shown().length;
    ticks.forEach((box, id) => (box.checked = queueSelected.has(id)));
    allTick.checked = chosen.length > 0 && chosen.length === visible;
    allTick.indeterminate = chosen.length > 0 && chosen.length < visible;
    count.textContent = chosen.length ? `${chosen.length} selected` : '';
    grabSelected.disabled = !chosen.some((q) => !q.downloadId);
    removeSelected.disabled = chosen.length === 0;
    clearSelection.disabled = chosen.length === 0;
    onlyTheseSeries.disabled = !chosen.some((q) => q.series);
  };
  // Each column sorts in the browser, as the whole queue is here; the order is kept (orch.md decision 139)
  const order = activityOrder('queue', { sort: null, desc: false });
  const thead = el('thead');
  const tbody = el('tbody');
  // Each row is made once: a new order only moves them (orch.md decision 142)
  const made = new Map(data.records.map((q) => [q, rowOf(q)]));
  const total = el('span', { className: 'muted' });
  const draw = () => {
    const headings = sortingHeadings(QUEUE_COLUMNS, order, 'queue', draw);
    headings.firstChild.replaceChildren(allTick);
    headings.firstChild.className = 'select';
    thead.replaceChildren(headings);
    const rows = shown();
    tbody.replaceChildren(
      ...(rows.length
        ? sortedRecords(rows, QUEUE_SORT, order).map((q) => made.get(q))
        : [
            el('tr', {}, [
              el('td', {
                colSpan: QUEUE_COLUMNS.length,
                className: 'empty',
                textContent: queueFilterText.trim()
                  ? `Nothing has “${queueFilterText.trim()}”.`
                  : 'Nothing of these series.',
              }),
            ]),
          ]),
    );
    total.textContent =
      rows.length === data.records.length
        ? `${data.totalRecords} items`
        : `${rows.length} of ${data.totalRecords} items`;
  };
  const filter = el('input', {
    type: 'search',
    className: 'queue-text-filter',
    placeholder: 'Filter',
    autocomplete: 'off',
    spellcheck: false,
    value: queueFilterText,
    tip: 'Only the items with every word written, in any column (series, episode, release, quality, state, client…)',
  });
  filter.setAttribute('aria-label', 'Filter the queue');
  filter.addEventListener('input', () => {
    queueFilterText = filter.value;
    draw();
    showSelection();
  });
  showSeriesFilter();
  draw();
  const toolbar = el('div', { className: 'toolbar' }, [
    iconButton('refresh', 'Read the download clients now (done every minute anyway)', async () => {
      await command({ name: 'RefreshMonitoredDownloads' }, 'Reading the clients');
      setTimeout(route, 2000);
    }),
    iconButton('rss', 'RSS sync: read every indexer’s newest releases now and grab what is wanted', () =>
      command({ name: 'RssSync' }, 'RSS sync'),
    ),
    filter,
    seriesFilter,
    total,
    el('span', { className: 'queue-batch' }, [count, onlyTheseSeries, grabSelected, removeSelected, clearSelection]),
  ]);
  showSelection();
  // Read again while someone types in the filter: it keeps its focus and caret
  const typing = document.activeElement?.classList.contains('queue-text-filter')
    ? [document.activeElement.selectionStart, document.activeElement.selectionEnd]
    : null;
  page.replaceChildren(
    activityHead(tabs, toolbar),
    data.records.length
      ? el('table', { className: 'activity sticky-head' }, [thead, tbody])
      : el('p', { className: 'empty', textContent: 'Nothing is downloading.' }),
  );
  if (typing) {
    filter.focus();
    filter.setSelectionRange(...typing);
  }
  onChange = (change) => {
    if (
      ['download', 'queue', 'release', 'episodefile', 'blocklist', 'torrent', 'pendingrelease'].includes(change.entity)
    ) {
      redraw(() => queueView(tabs));
    }
  };
  const tick = () => {
    if (mine !== generation) {
      return; // another page by now
    }
    if (document.querySelector('dialog[open]')) {
      setTimeout(tick, 20000);
    } else {
      redraw(() => queueView(tabs));
    }
  };
  clearTimeout(queueTimer);
  // Every 3 s while a download is being imported, for its bar (orch.md decision 196)
  const importing = data.records.some((q) => q.importProgress || q.trackedDownloadState === 'importing');
  queueTimer = setTimeout(tick, importing ? 3000 : 20000);
}

/**
 * Replaces a stalled download (orch.md decision 157): its torrent and files go from the client, the release goes to
 * the blocklist (ticked by default) and another is searched for its episodes.
 *
 * @param {object} q the queue item
 * @param {Array<object>} all every queue item, for the download's other episodes
 */
function replaceInQueue(q, all) {
  const block = tickBox(true, 'Blocklist the release, so the search does not grab it again');
  const episodeIds = [
    ...new Set(all.filter((o) => o.downloadId === q.downloadId && o.episodeId).map((o) => o.episodeId)),
  ];
  const go = async () => {
    try {
      // With the blocklist Catasonarr searches again itself; without it the search is asked here
      await api(
        'DELETE',
        `/api/v3/queue/${q.id}?removeFromClient=true&blocklist=${block.checked}&skipRedownload=false`,
      );
      if (!block.checked && episodeIds.length) {
        await api('POST', '/api/v3/command', { name: 'EpisodeSearch', episodeIds });
      }
      dialog.close();
      toast('Removed; searching for another release');
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const dialog = modal(`Replace ${q.title}?`, [
    el('p', {
      textContent:
        'Its torrent finds no one to download from. The torrent and its files are removed from the download ' +
        'client, then another release is searched for its episodes.',
    }),
    el('div', { className: 'form' }, [...formRow('Blocklist the release', block)]),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without replacing', () => dialog.close()),
      button('Replace', 'Remove it and search for another', go, 'danger'),
    ]),
  ]);
}

/**
 * Asks how to remove queue items, and removes them: one, or a batch (orch.md decision 156). A download goes whole,
 * with all its episodes; the torrent and its files go from the client too, unless unticked.
 *
 * @param {Array<object>} items the queue items
 */
function removeFromQueue(items) {
  const fromClient = tickBox(true, 'Also remove the torrents and their files from the download client');
  const block = tickBox(false, 'Blocklist the releases, so they are never grabbed again');
  const skip = tickBox(false, 'With the blocklist, do not search for other releases');
  const downloads = new Set(items.filter((q) => q.downloadId).map((q) => q.downloadId)).size;
  const held = items.filter((q) => !q.downloadId).length;
  const go = async () => {
    try {
      const query = `removeFromClient=${fromClient.checked}&blocklist=${block.checked}&skipRedownload=${skip.checked}`;
      if (items.length === 1) {
        await api('DELETE', `/api/v3/queue/${items[0].id}?${query}`);
      } else {
        await api('DELETE', `/api/v3/queue/bulk?${query}`, { ids: items.map((q) => q.id) });
      }
      items.forEach((q) => queueSelected.delete(q.id));
      dialog.close();
      toast(items.length === 1 ? 'Removed' : `Removed ${items.length} items`);
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const what = [
    downloads ? `${downloads} download${downloads === 1 ? '' : 's'}` : '',
    held ? `${held} held-back release${held === 1 ? '' : 's'}` : '',
  ]
    .filter(Boolean)
    .join(' and ');
  const title = items.length === 1 ? `Remove ${items[0].title}?` : `Remove ${items.length} items (${what})?`;
  const dialog = modal(title, [
    el('div', { className: 'form' }, [
      ...formRow('Remove from the client', fromClient),
      ...formRow('Blocklist the release', block),
      ...formRow('Do not search again', skip),
    ]),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without removing', () => dialog.close()),
      button('Remove', 'Remove it from the queue as ticked', go, 'danger'),
    ]),
  ]);
}

/**
 * Import anyway (orch.md decision 193): lists a blocked download's files with why each was rejected; the ticked ones
 * are imported whatever the reason, with the episodes chosen when the import could not tell them. A file already in
 * the library for those episodes goes to the recycle bin, as for an upgrade.
 *
 * @param {object} q the queue item
 */
async function importAnyway(q) {
  let files;
  let episodes;
  try {
    [files, episodes] = await Promise.all([
      api('GET', `/api/v1/queue/import/${encodeURIComponent(q.downloadId)}`),
      api('GET', `/api/v3/episode?seriesId=${q.seriesId}`),
    ]);
  } catch (e) {
    toast(e.message, true);
    return;
  }
  episodes.sort((a, b) => a.seasonNumber - b.seasonNumber || a.episodeNumber - b.episodeNumber);
  const rows = files.map((f) => {
    // Ticked: what the import left, apart from samples
    const tick = tickBox(f.rejection != null && !f.sample, 'Import this file');
    tick.setAttribute('aria-label', `Import ${f.file}`);
    const seasons = [...new Set(episodes.map((e) => e.seasonNumber))];
    const pick = el('select', { tip: 'Its episode: the one it was matched to, or another' }, [
      el('option', {
        value: '',
        textContent: f.episodeIds.length ? `As matched (${f.episodes})` : 'Choose its episode…',
      }),
      ...seasons.map((s) =>
        el(
          'optgroup',
          { label: s === 0 ? 'Specials' : `Season ${s}` },
          episodes
            .filter((e) => e.seasonNumber === s)
            .map((e) => el('option', { value: String(e.id), textContent: `${episodeCode(e)} ${e.title || ''}` })),
        ),
      ),
    ]);
    pick.setAttribute('aria-label', `Episode of ${f.file}`);
    const row = el('tr', {}, [
      el('td', { className: 'select' }, [tick]),
      el('td', {}, [
        el('div', { className: 'release-title', textContent: f.file }),
        el('div', {
          className: 'muted small',
          textContent: [bytes(f.size), f.quality, f.sample ? 'sample' : ''].filter(Boolean).join(' · '),
        }),
      ]),
      el('td', {}, [pick]),
      el('td', {
        className: f.rejection ? 'import-rejection' : 'muted',
        textContent: f.rejection || 'Would be imported',
      }),
    ]);
    return { f, tick, pick, row };
  });
  const go = async () => {
    const chosen = rows.filter((r) => r.tick.checked);
    if (!chosen.length) {
      toast('Tick at least one file', true);
      return;
    }
    const unmatched = chosen.find((r) => !r.pick.value && !r.f.episodeIds.length);
    if (unmatched) {
      toast(`Choose the episode of ${unmatched.f.file}`, true);
      unmatched.pick.focus();
      return;
    }
    // Catasonarr accepts at once and imports in the background: moving gigabytes takes minutes
    importButton.disabled = true;
    importButton.textContent = `Importing ${chosen.length} file${chosen.length === 1 ? '' : 's'}…`;
    try {
      await api('POST', `/api/v1/queue/import/${encodeURIComponent(q.downloadId)}`, {
        files: chosen.map((r) => ({ file: r.f.file, episodeIds: r.pick.value ? [Number(r.pick.value)] : [] })),
      });
      dialog.close();
      toast(
        `Importing ${chosen.length} file${chosen.length === 1 ? '' : 's'} in the background; ` +
          'the queue shows when they are in',
      );
      route();
    } catch (e) {
      importButton.disabled = false;
      importButton.textContent = 'Import';
      toast(e.message, true);
    }
  };
  const importButton = button('Import', 'Import the ticked files anyway, in the background', go, 'danger');
  const dialog = modal(
    `Import ${q.title}`,
    [
      el('p', {
        textContent:
          'The ticked files are imported whatever they were rejected for. A file already in the library for the ' +
          'same episode goes to the recycle bin, as for an upgrade. The files not ticked stay in the download.',
      }),
      files.length
        ? el('div', { className: 'import-anyway-files' }, [
            el('table', { className: 'activity import-anyway' }, [
              el('thead', {}, [
                el('tr', {}, [
                  el('th', { className: 'select' }),
                  el('th', { textContent: 'File' }),
                  el('th', { textContent: 'Episode' }),
                  el('th', { textContent: 'Rejected for' }),
                ]),
              ]),
              el(
                'tbody',
                {},
                rows.map((r) => r.row),
              ),
            ]),
          ])
        : el('p', { className: 'empty', textContent: 'The download has no video file.' }),
      el('div', { className: 'browser-actions' }, [
        button('Cancel', 'Close without importing', () => dialog.close()),
        files.length ? importButton : null,
      ]),
    ],
    'import-anyway-dialog',
  );
}
