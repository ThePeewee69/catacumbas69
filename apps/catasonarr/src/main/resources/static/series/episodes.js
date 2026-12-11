// A series' episodes: their place in the queue, their facts and their files.

/** The download queue of the page shown, by episode id (orch.md decision 137). */
let episodeQueue = new Map();

/** The queue badge of each episode drawn, updated in place as the download goes on. */
const queueBadges = new Map();

/**
 * The download queue by episode, or nothing when it cannot be read.
 *
 * @param {string} [query] e.g. ?seriesId=12
 * @returns {Promise<Map<number, object>>} each episode's queue item
 */
async function queueByEpisode(query = '') {
  try {
    const items = await api('GET', `/api/v3/queue/details${query}`);
    return new Map(items.filter((q) => q.episodeId).map((q) => [q.episodeId, q]));
  } catch {
    return new Map();
  }
}

/**
 * Where a download stands, as a person reads it.
 *
 * @param {object} q the queue item
 * @returns {{kind: string, label: string, pct: number}} downloading, queued, import, failed or pending
 */
function queueState(q) {
  const pct = q.size ? Math.max(0, Math.min(100, Math.round((100 * (q.size - q.sizeleft)) / q.size))) : 0;
  const state = q.trackedDownloadState;
  if (state === 'importPending' || state === 'importBlocked') {
    return { kind: 'import', label: 'Import pending', pct: 100 };
  }
  if (state === 'importing') {
    return { kind: 'import', label: 'Importing', pct: 100 };
  }
  if (state === 'failedPending' || state === 'failed') {
    return { kind: 'failed', label: 'Download failed', pct };
  }
  const statuses = {
    downloading: ['downloading', `Downloading ${pct}%`],
    queued: ['queued', 'Queued in the client'],
    paused: ['queued', 'Paused in the client'],
    completed: ['import', 'Downloaded, to import'],
    warning: ['failed', 'Download has a warning'],
    downloadClientUnavailable: ['failed', 'Download client unavailable'],
  };
  const [kind, label] = statuses[q.status] || ['pending', 'Held back (delay profile)'];
  return { kind, label, pct };
}

/**
 * A download's badge: where it stands and, while it downloads, a bar of its progress.
 *
 * @param {object} q the queue item
 * @returns {HTMLElement} the badge
 */
function queueBadge(q) {
  const st = queueState(q);
  return el('span', { className: `queue-badge queue-${st.kind}`, tip: q.title || st.label }, [
    st.label,
    st.kind === 'downloading'
      ? el('span', { className: 'queue-bar' }, [el('i', { style: `width: ${st.pct}%` })])
      : null,
  ]);
}

/**
 * Follows the queue while a page shows downloads: every 10 s the badges are updated in place, and the page is drawn
 * again when a download starts or ends.
 *
 * @param {string} query the queue's filter, e.g. ?seriesId=12
 * @param {() => Promise<void>} drawAgain the page's drawing
 */
function followQueue(query, drawAgain) {
  if (!episodeQueue.size) {
    return;
  }
  const mine = generation;
  const tick = async () => {
    if (mine !== generation) {
      return;
    }
    const now = await queueByEpisode(query);
    if (mine !== generation) {
      return;
    }
    const same = now.size === episodeQueue.size && [...now.keys()].every((k) => episodeQueue.has(k));
    if (!same) {
      redraw(drawAgain);
      return;
    }
    now.forEach((q, episodeId) => {
      const badge = queueBadges.get(episodeId);
      if (badge) {
        const fresh = queueBadge(q);
        badge.replaceWith(fresh);
        queueBadges.set(episodeId, fresh);
      }
    });
    episodeQueue = now;
    setTimeout(tick, 10000);
  };
  setTimeout(tick, 10000);
}

/**
 * A list of facts, one per line: a name and its value; those without a value are left out.
 *
 * @param {Array<Array>} facts each fact's name and value (text or an element)
 * @returns {HTMLElement} the list
 */
function factList(facts) {
  return el(
    'dl',
    { className: 'fact-list' },
    facts
      .filter(([, v]) => v !== null && v !== undefined && v !== '')
      .flatMap(([k, v]) => [el('dt', { textContent: k }), el('dd', {}, [v])]),
  );
}

/**
 * Bits per second as a person reads them.
 *
 * @param {number} [bps] the bitrate
 * @returns {string} e.g. 6.2 Mb/s, or empty when unknown
 */
function bitrate(bps) {
  if (!bps) {
    return '';
  }
  return bps >= 1e6 ? `${(bps / 1e6).toFixed(1)} Mb/s` : `${Math.round(bps / 1e3)} kb/s`;
}

/**
 * An episode's information (orch.md decision 143): the episode; its file (full path with Copy, size, quality,
 * languages, release group, scene and original name, custom formats and score); the video (codec, resolution, bit
 * depth, dynamic range, frame rate, bitrate, scan, run time), the audio and the subtitles, as ffprobe read them; and
 * its last events in the history (grabs, imports, failures).
 *
 * @param {object} s the series
 * @param {object} e the episode
 * @param {object} [f] its file
 */
async function episodeInfo(s, e, f) {
  const historyQuery = `episodeId=${e.id}&page=1&pageSize=10&sortKey=date&sortDirection=descending`;
  const historyBox = el('div', { className: 'muted small', textContent: 'Reading its history…' });
  const parts = [
    el('h3', { textContent: 'Episode' }),
    factList([
      ['Episode', `${episodeCode(e)} ${e.title || 'TBA'}`],
      ['Absolute', e.absoluteEpisodeNumber || ''],
      ['Aired', e.airDateUtc ? dateTime(e.airDateUtc) : ''],
      ['Run time', e.runtime ? `${e.runtime} min` : ''],
      ['Monitored', e.monitored ? 'Yes' : 'No'],
      ['Overview', e.overview || ''],
    ]),
  ];
  if (!f) {
    parts.push(el('h3', { textContent: 'File' }), el('p', { className: 'muted', textContent: 'No file yet.' }));
  } else {
    const mi = f.mediaInfo || {};
    const copy = button('Copy', 'Copy the full path to the clipboard', () =>
      navigator.clipboard.writeText(f.path || f.relativePath).then(
        () => toast('Path copied'),
        (err) => toast(err.message, true),
      ),
    );
    const formats = (f.customFormats || []).map((c) => c.name).join(', ');
    parts.push(
      el('h3', { textContent: 'File' }),
      factList([
        [
          'Full path',
          el('span', { className: 'path-line' }, [el('code', { textContent: f.path || f.relativePath }), copy]),
        ],
        ['Size', `${bytes(f.size)} (${Number(f.size).toLocaleString()} bytes)`],
        ['Quality', `${qualityName(f.quality)}${f.qualityCutoffNotMet ? ' · below the profile’s cutoff' : ''}`],
        ['Languages', (f.languages || []).map((l) => l.name).join(', ')],
        ['Release group', f.releaseGroup || ''],
        ['Release', f.sceneName || ''],
        // Its name before it was first renamed, kept for good (orch.md decision 177), and where it came from
        ['Original name', (f.originalFilePath || '').split(/[\\/]/).pop()],
        ['Came from', f.originalFilePath && /[\\/]/.test(f.originalFilePath) ? f.originalFilePath : ''],
        ['Custom formats', formats ? `${formats} (score ${f.customFormatScore})` : ''],
        ['Release type', f.releaseType && f.releaseType !== 'unknown' ? f.releaseType : ''],
        ['Episodes in it', (f.episodeIds || []).length > 1 ? `${f.episodeIds.length} episodes` : ''],
        ['Added', f.dateAdded ? dateTime(f.dateAdded) : ''],
      ]),
      el('h3', { textContent: 'Video' }),
      f.mediaInfo
        ? factList([
            ['Codec', mi.videoCodec],
            ['Resolution', mi.resolution],
            ['Bit depth', mi.videoBitDepth ? `${mi.videoBitDepth}-bit` : ''],
            ['Dynamic range', mi.videoDynamicRangeType || mi.videoDynamicRange || 'SDR'],
            [
              'Frame rate',
              mi.videoFps
                ? `${Number(mi.videoFps)
                    .toFixed(3)
                    .replace(/\.?0+$/, '')} fps`
                : '',
            ],
            ['Bitrate', bitrate(mi.videoBitrate)],
            ['Scan', mi.scanType],
            ['Run time', mi.runTime],
          ])
        : el('p', { className: 'muted', textContent: 'Not read yet (ffprobe reads it at the next rescan).' }),
      el('h3', { textContent: 'Audio and subtitles' }),
      f.mediaInfo
        ? factList([
            ['Audio', [mi.audioCodec, mi.audioChannels ? `${mi.audioChannels} ch` : ''].filter(Boolean).join(' · ')],
            ['Audio bitrate', bitrate(mi.audioBitrate)],
            ['Audio languages', mi.audioLanguages],
            ['Audio streams', mi.audioStreamCount > 1 ? mi.audioStreamCount : ''],
            ['Subtitles', mi.subtitles || 'None'],
          ])
        : el('p', { className: 'muted', textContent: 'Not read yet.' }),
    );
  }
  parts.push(el('h3', { textContent: 'History' }), historyBox);
  const dialog = modal(
    `${s.title} ${episodeCode(e)}`,
    [
      el('div', { className: 'episode-info' }, parts),
      el('div', { className: 'browser-actions' }, [button('Close', 'Close', () => dialog.close())]),
    ],
    'episode-info-dialog',
  );
  try {
    const history = await api('GET', `/api/v3/history?${historyQuery}`);
    historyBox.className = '';
    historyBox.replaceChildren(
      history.records.length
        ? el('table', { className: 'activity' }, [
            el('tbody', {}, [
              ...history.records.map((h) =>
                el('tr', {}, [
                  el('td', { textContent: dateTime(h.date) }),
                  el('td', { textContent: historyEventName(h.eventType) }),
                  el('td', { className: 'release-title', textContent: h.sourceTitle }),
                  el('td', { className: 'muted small', textContent: historyDetail(h) }),
                ]),
              ),
            ]),
          ])
        : el('p', { className: 'muted', textContent: 'Nothing in its history yet.' }),
    );
  } catch (err) {
    historyBox.textContent = `History not read: ${err.message}`;
  }
}

/**
 * An episode's file: its quality and size, and a button to delete it; or that it is missing; and, while it is in the
 * download queue, where its download stands (orch.md decision 137).
 *
 * @param {object} s the series
 * @param {object} e the episode
 * @param {object} [f] its file
 * @param {object} [profile] the series' quality profile, for its score's tooltip (orch.md decision 151)
 * @returns {HTMLElement} the cell
 */
function episodeFileCell(s, e, f, profile) {
  const q = episodeQueue.get(e.id);
  const badge = q ? queueBadge(q) : null;
  if (badge) {
    queueBadges.set(e.id, badge);
  }
  if (!f) {
    if (badge) {
      return el('td', {}, [badge]);
    }
    const aired = e.airDateUtc && new Date(e.airDateUtc) < new Date();
    return el('td', { className: 'muted', textContent: aired && e.monitored ? 'Missing' : '—' });
  }
  const cut = f.qualityCutoffNotMet ? ' (below the cutoff)' : '';
  return el('td', {}, [
    el('span', {
      className: `badge ${f.qualityCutoffNotMet ? '' : 'on'}`,
      textContent: qualityName(f.quality),
      // The release grabbed keeps its name, also after a rename (orch.md decision 147)
      title: `${f.relativePath}${cut}${f.sceneName ? `\nRelease: ${f.sceneName}` : ''}`,
    }),
    ' ',
    el('button', {
      type: 'button',
      className: `badge score score-button ${scoreClass(f.customFormatScore)}`,
      textContent: signed(f.customFormatScore || 0),
      title: `${fileScoreTip(f, profile)}\n\nClick: where each point comes from, and what it lacks for the cutoff`,
      onclick: () => fileScoreDialog(f.id, `${episodeCode(e)} ${e.title || ''}`.trim()),
    }),
    ` ${bytes(f.size)} `,
    button(
      '✕',
      'Delete this file (to the recycle bin), and the torrent it came from if still in its client; asks first',
      () => deleteFilesDialog([{ file: f, label: f.relativePath }], `Delete the file of ${episodeCode(e)}?`),
      'danger',
    ),
    badge,
  ]);
}
