// Activity's Needs attention and Stalled (orch.md decision 197): the downloads that are not fine, why, and which
// files; for a stalled torrent its files, seeds, peers and trackers, with Force resume and Replace….

/** What each problem is called, and what it means. */
const ATTENTION_PROBLEMS = {
  importBlocked: ['Import blocked', 'Downloaded, but something stops its import'],
  failed: ['Failed', 'The download failed and is being blocklisted'],
  unknownSeries: ['Unknown series', 'Not matched to a series in the library'],
  warning: ['Warning', 'Its download client, or Catasonarr, warns about it'],
};

/** The tracker statuses, as the page says them. */
const TRACKER_STATUS = {
  working: 'Working',
  updating: 'Updating',
  notContacted: 'Not contacted yet',
  notWorking: 'Not working',
  disabled: 'Off',
};

/** The Needs attention and Stalled tabs' next reading, so only one is waiting. */
let attentionTimer;

/**
 * The queue's downloads, one per torrent: the queue has a row per episode.
 *
 * @param {Array<object>} records the queue's rows
 * @returns {Array<{first: object, episodes: Array<object>, rows: Array<object>}>} the downloads
 */
function attentionDownloads(records) {
  const byId = new Map();
  records
    .filter((q) => q.downloadId)
    .forEach((q) => {
      if (!byId.has(q.downloadId)) {
        byId.set(q.downloadId, { first: q, episodes: [], rows: [] });
      }
      const d = byId.get(q.downloadId);
      d.rows.push(q);
      if (q.episode) {
        d.episodes.push(q.episode);
      }
    });
  return [...byId.values()];
}

/**
 * A download's heading: its series (↗ opens it), episodes, release, client and what is wrong.
 *
 * @param {object} d the download
 * @param {string} label what is wrong
 * @param {string} tip what it means
 * @returns {HTMLElement} the heading
 */
function attentionHeading(d, label, tip) {
  const q = d.first;
  const codes = d.episodes
    .sort((a, b) => a.seasonNumber - b.seasonNumber || a.episodeNumber - b.episodeNumber)
    .map(episodeCode)
    .join(', ');
  return el('div', { className: 'attention-head' }, [
    el('div', {}, [
      q.series
        ? el('a', { href: `#/series/${q.seriesId}`, className: 'attention-series', textContent: `${q.series.title} ↗` })
        : el('span', { className: 'attention-series muted', textContent: 'No series' }),
      codes ? el('span', { className: 'muted', textContent: ` · ${codes}` }) : null,
      el('div', { className: 'release-title', textContent: q.title }),
      el('div', {
        className: 'muted small',
        textContent: [q.downloadClient, q.indexer, q.size ? bytes(q.size) : ''].filter(Boolean).join(' · '),
      }),
    ]),
    el('span', { className: 'attention-badge', textContent: label, tip }),
  ]);
}

/**
 * Activity → Needs attention: each download whose import is blocked or failed, that warns, or whose series is
 * unknown, with why, file by file.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function attentionView(tabs) {
  const mine = generation;
  const data = await api(
    'GET',
    '/api/v3/queue?page=1&pageSize=500&includeSeries=true&includeEpisode=true&includeUnknownSeriesItems=true',
  );
  const downloads = attentionDownloads(data.records.filter((q) => q.problem && q.problem !== 'stalled'));
  const cards = downloads.map((d) => {
    const q = d.first;
    const [label, tip] = ATTENTION_PROBLEMS[q.problem] || ['Needs attention', ''];
    const why = (q.statusMessages || []).map((m) =>
      el('li', {}, [
        el('div', { className: 'attention-file', textContent: m.title }),
        ...m.messages.map((text) => el('div', { className: 'attention-why', textContent: text })),
      ]),
    );
    return el('section', { className: 'attention-card', dataset: { problem: q.problem } }, [
      attentionHeading(d, label, tip),
      why.length ? el('ul', { className: 'attention-list' }, why) : el('p', { className: 'muted', textContent: tip }),
      el('div', { className: 'browser-actions' }, [
        q.problem === 'importBlocked' && q.seriesId
          ? button('Import…', 'Choose its files and import them anyway, whatever they were rejected for', () =>
              importAnyway(q),
            )
          : null,
        button('Remove…', 'Remove it from the queue; asks what else to do', () => removeFromQueue(d.rows), 'danger'),
      ]),
    ]);
  });
  if (mine !== generation) {
    return;
  }
  page.replaceChildren(
    tabs,
    cards.length
      ? el('div', { className: 'attention-cards' }, cards)
      : el('p', { className: 'empty', textContent: 'Every download is fine.' }),
  );
  attentionAgain(mine, () => attentionView(tabs));
}

/**
 * Activity → Stalled: each torrent that finds no one to download from, with why: its files and their progress, its
 * seeds and peers, what its trackers answer, since when it is still; Force resume or Replace….
 *
 * @param {HTMLElement} tabs the tabs
 */
async function stalledView(tabs) {
  const mine = generation;
  const data = await api(
    'GET',
    '/api/v3/queue?page=1&pageSize=500&includeSeries=true&includeEpisode=true&includeUnknownSeriesItems=true',
  );
  const downloads = attentionDownloads(data.records.filter((q) => q.problem === 'stalled'));
  const cards = downloads.map((d) => {
    const q = d.first;
    const detail = el('div', { className: 'stalled-detail muted', textContent: 'Asking the download client…' });
    healthOf(q, detail);
    return el('section', { className: 'attention-card', dataset: { problem: 'stalled' } }, [
      attentionHeading(d, 'Stalled', 'Its torrent finds no one to download from'),
      detail,
      el('div', { className: 'browser-actions' }, [
        button('Force resume', 'Start the torrent now, whatever the client’s queue and limits say', async () => {
          try {
            await api('POST', `/api/v1/queue/${encodeURIComponent(q.downloadId)}/force-resume`);
            toast('Forced to resume');
          } catch (e) {
            toast(e.message, true);
          }
        }),
        button(
          'Replace…',
          'Remove the torrent and its files, blocklist the release and search for another',
          () => replaceInQueue(q, data.records),
          'danger',
        ),
      ]),
    ]);
  });
  if (mine !== generation) {
    return;
  }
  page.replaceChildren(
    tabs,
    cards.length
      ? el('div', { className: 'attention-cards' }, cards)
      : el('p', { className: 'empty', textContent: 'No torrent is stalled.' }),
  );
  attentionAgain(mine, () => stalledView(tabs));
}

/**
 * Reads a stalled torrent's health and shows it.
 *
 * @param {object} q its queue row
 * @param {HTMLElement} box where it goes
 */
async function healthOf(q, box) {
  let h;
  try {
    h = await api('GET', `/api/v1/queue/${encodeURIComponent(q.downloadId)}/health`);
  } catch (e) {
    box.textContent = `The download client did not say: ${e.message}`;
    return;
  }
  const swarm = (n) => (n >= 0 ? ` of ${n} in the swarm` : '');
  const facts = [
    ['Still since', h.lastActivity ? `${dateTime(h.lastActivity)} (${fromNow(h.lastActivity)})` : 'no data yet'],
    ['Speed', `${bytes(h.downloadSpeed)}/s`],
    ['Seeds', `${h.seeds} connected${swarm(h.seedsInSwarm)}`],
    ['Peers', `${h.peers} connected${swarm(h.peersInSwarm)}`],
    [
      'Last seen complete',
      h.lastSeenComplete ? `${dateTime(h.lastSeenComplete)} (${fromNow(h.lastSeenComplete)})` : 'never',
    ],
  ];
  const trackers = h.trackers.filter((t) => t.status !== 'disabled');
  box.className = 'stalled-detail';
  box.replaceChildren(
    el(
      'dl',
      { className: 'stalled-facts' },
      facts.flatMap(([k, v]) => [el('dt', { textContent: k }), el('dd', { textContent: v })]),
    ),
    el('h4', { textContent: 'Trackers' }),
    trackers.length
      ? el('table', { className: 'activity stalled-table' }, [
          el('thead', {}, [
            el(
              'tr',
              {},
              ['Tracker', 'Status', 'Message', 'Seeds', 'Peers'].map((t) => el('th', { textContent: t })),
            ),
          ]),
          el(
            'tbody',
            {},
            trackers.map((t) =>
              el('tr', {}, [
                el('td', { className: 'release-title', textContent: trackerHost(t.url) }),
                el('td', {
                  className: t.status === 'notWorking' ? 'import-rejection' : '',
                  textContent: TRACKER_STATUS[t.status] || t.status,
                }),
                el('td', { textContent: t.message || '—' }),
                el('td', { textContent: t.seeds >= 0 ? String(t.seeds) : '—' }),
                el('td', { textContent: t.peers >= 0 ? String(t.peers) : '—' }),
              ]),
            ),
          ),
        ])
      : el('p', { className: 'muted', textContent: 'No tracker: only DHT, PeX and local discovery.' }),
    el('h4', { textContent: `Files (${h.files.length})` }),
    h.files.length
      ? el('table', { className: 'activity stalled-table' }, [
          el('thead', {}, [
            el(
              'tr',
              {},
              ['File', 'Size', 'Downloaded'].map((t) => el('th', { textContent: t })),
            ),
          ]),
          el(
            'tbody',
            {},
            h.files.map((f) =>
              el('tr', { className: f.wanted ? '' : 'muted' }, [
                el('td', { className: 'release-title', textContent: f.wanted ? f.name : `${f.name} (skipped)` }),
                el('td', { textContent: bytes(f.size) }),
                el('td', {}, [progressBar(Math.floor(f.progress * 100))]),
              ]),
            ),
          ),
        ])
      : el('p', { className: 'muted', textContent: 'No file yet: the torrent still waits for its metadata.' }),
  );
}

/**
 * A tracker's host, without its passkey or path.
 *
 * @param {string} url the tracker's address
 * @returns {string} its host
 */
function trackerHost(url) {
  try {
    return new URL(url).host || url;
  } catch {
    return url;
  }
}

/**
 * Reads the tab again in 30 s, unless another page is open or a dialog is.
 *
 * @param {number} mine the page's generation
 * @param {Function} again what draws it
 */
function attentionAgain(mine, again) {
  clearTimeout(attentionTimer);
  attentionTimer = setTimeout(() => {
    if (mine !== generation) {
      return;
    }
    if (document.querySelector('dialog[open]')) {
      attentionAgain(mine, again);
    } else {
      redraw(again);
    }
  }, 30000);
}

/** The number of downloads that need attention or are stalled, beside Activity in the sidebar (decisions 197, 208). */
async function refreshAttentionBadge() {
  const link = document.querySelector('.sidebar-nav a[data-page="activity"]');
  if (!link) {
    return;
  }
  let counts;
  try {
    counts = await api('GET', '/api/v1/queue/attention');
  } catch {
    return; // it stays as it was
  }
  let badge = link.querySelector('.nav-count');
  if (!badge) {
    badge = el('span', { className: 'nav-count' });
    link.append(badge);
  }
  // The stalled ones count too (orch.md decision 208)
  const total = counts.needsAttention + counts.stalled;
  badge.textContent = String(total);
  badge.hidden = total === 0;
  badge.dataset.tip =
    `${total} download(s) need a look: ${counts.needsAttention} need attention, ${counts.stalled} stalled ` +
    '(see Activity)';
}

/** When the badge of the downloads that need a look is read again: once a burst of changes is over. */
let attentionBadgeTimer = null;

/** Reads the badge again soon after a download changed (orch.md decision 208); a burst reads it once. */
function attentionBadgeSoon() {
  clearTimeout(attentionBadgeTimer);
  attentionBadgeTimer = setTimeout(refreshAttentionBadge, 400);
}
