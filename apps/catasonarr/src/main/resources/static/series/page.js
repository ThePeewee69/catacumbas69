// A series' page: its fanart, facts, actions and seasons.

/**
 * A series with its seasons and episodes.
 *
 * @param {number} id the series
 */
async function detailPage(id) {
  const [s, episodes, profiles, files, queue, suspects, imdb] = await Promise.all([
    api('GET', `/api/v3/series/${id}`),
    api('GET', `/api/v3/episode?seriesId=${id}`),
    api('GET', '/api/v3/qualityprofile'),
    api('GET', `/api/v3/episodefile?seriesId=${id}`),
    queueByEpisode(`?seriesId=${id}`),
    readSuspects(),
    // What IMDb gave it (orch.md decision 200); the page goes on without
    api('GET', `/api/v1/series/${id}/imdb`).catch(() => null),
  ]);
  // Orch.md decision 176: the folder may be another series'
  const suspect = suspects.get(s.id);
  // The episodes in the download queue show where they are, not Missing (orch.md decision 137)
  episodeQueue = queue;
  queueBadges.clear();
  const fileById = new Map(files.map((f) => [f.id, f]));
  const profile = profiles.find((p) => p.id === s.qualityProfileId);
  const monitored = el('input', {
    type: 'checkbox',
    checked: s.monitored,
    tip: 'Look out for the monitored episodes of this series; off, none is looked out for',
    onchange: (e) => saveSeries(s, { monitored: e.target.checked }),
  });
  // Orch.md decision 161: off, only a search someone asks for replaces its files
  const autoUpgrades = el('input', {
    type: 'checkbox',
    checked: Boolean(s.autoUpgrades),
    tip: 'Grab better releases of its files below the cutoff by themselves (RSS sync). Off, only a search you ask for upgrades them',
    onchange: (e) => saveSeries(s, { autoUpgrades: e.target.checked }),
  });
  const deleteFiles = el('input', {
    type: 'checkbox',
    tip: "With Delete, also delete the series' folder on the NAS (cannot be undone)",
  });
  const fanart = (s.images || []).find((i) => i.coverType === 'fanart' && i.remoteUrl);
  const backdrop = fanart ? el('div', { className: 'hero-backdrop' }) : null;
  if (backdrop) {
    // Catasonarr's copy first (orch.md decision 128); TMDB's smaller one when it has none
    const local = coverUrl(s, 'fanart', fanart.remoteUrl);
    const probe = new Image();
    probe.onload = () => (backdrop.style.backgroundImage = `url(${JSON.stringify(local)})`);
    probe.onerror = () =>
      (backdrop.style.backgroundImage = `url(${JSON.stringify(smaller(fanart.remoteUrl, 'w1280'))})`);
    probe.src = local;
  }
  const facts = [s.network, s.status === 'ended' ? 'Ended' : 'On air', s.runtime ? `${s.runtime} min` : '']
    .concat(s.genres || [])
    .filter(Boolean)
    .map((f) => el('span', { className: 'badge', textContent: f }));
  const head = el('div', { className: 'detail' }, [
    seriesPoster(s),
    el('div', {}, [
      el('h2', { className: 'detail-title' }, [
        s.title,
        s.year ? el('span', { className: 'detail-year', textContent: ` (${s.year})` }) : null,
      ]),
      // The original name, when the series goes by another (orch.md decision 146)
      s.originalTitle && s.originalTitle !== s.title
        ? el('div', { className: 'detail-original', textContent: `Original title: ${s.originalTitle}` })
        : null,
      el('div', { className: 'facts' }, facts),
      imdb ? imdbFacts(imdb) : null,
      imdb ? imdbNumbering(s, imdb) : null,
      el('p', { className: 'overview', textContent: s.overview || '' }),
      el('div', { textContent: `Path: ${s.path}` }),
      suspect ? suspectBanner(s, suspect) : null,
      el('div', {
        textContent: `Quality profile: ${profile ? profileSummary(profile) : s.qualityProfileId}`,
        tip: 'Its cutoff: with upgrades, a file is replaced by better releases until it has this quality',
      }),
      // What is on disk: its files' qualities and custom format scores (orch.md decision 151)
      files.length ? onDisk(fileSummary(s, files), profile) : null,
      el('div', {}, ['Goes by: ', nameChoice(s)]),
      el('div', {
        textContent: `Monitoring: ${monitorLabel(s.monitoring)}`,
        tip: s.monitoring ? MONITOR_HELP[s.monitoring] || '' : 'No monitor option applied yet: Monitor… applies one',
      }),
      el('div', { className: 'toolbar' }, [
        el('label', {}, [monitored, ' Monitored']),
        el('label', {}, [autoUpgrades, ' Upgrade automatically']),
        button(
          'Monitor…',
          'Choose which of its episodes are monitored: e.g. only the future ones (orch.md decision 163)',
          () => monitoringDialog([{ id: s.id, title: s.title, monitoring: s.monitoring || null }], null, true),
        ),
        button('Edit…', 'Its quality profile, new seasons, series type and season folders', () => editSeriesDialog(s)),
        // Orch.md decision 204: Refresh does both; ▾ Only rescan the folder
        splitButton(
          'Refresh',
          'Read this series again from TVmaze, TMDB and IMDb (new episodes, dates, titles, pictures), then its folder',
          () => refresh(s.id),
          [
            [
              'Only rescan the folder',
              'Read only its folder again, without the internet: new, changed and missing files',
              () => command({ name: 'RescanSeries', seriesId: s.id }, `Rescan of ${s.title}`),
            ],
          ],
        ),
        button(
          'Search monitored…',
          'Search the indexers for the monitored episodes: only what is missing, or the upgrades too (asks)',
          () =>
            searchDialog(`Search ${s.title}`, (upgrades) =>
              command({ name: 'SeriesSearch', seriesId: s.id, upgrades }, `Search for ${s.title}`),
            ),
        ),
        button(
          'Search missing',
          'Search only the monitored episodes already aired and without a file; nothing on disk is replaced',
          () => command({ name: 'MissingEpisodeSearch', seriesId: s.id }, `Search for what ${s.title} is missing`),
        ),
        button('Rename…', 'See what a rename would change (its name, folder and files) and choose what to rename', () =>
          renameDialog(s),
        ),
        el('a', {
          className: 'button-link',
          href: changesHref({ seriesId: s.id }),
          textContent: 'All changes',
          tip: 'Everything that happened to this series, newest first (orch.md decision 213)',
        }),
        button('Fix match…', 'This folder is another series’: choose which, from TVmaze (decision 176)', () =>
          fixMatchDialog(s),
        ),
        el('label', {}, [deleteFiles, ' and its folder on the NAS']),
        el('button', {
          type: 'button',
          className: 'danger',
          textContent: 'Delete',
          tip: 'Remove this series from Catasonarr, and its folder too if ticked; asks first',
          onclick: () => remove(s, deleteFiles.checked),
        }),
      ]),
    ]),
  ]);
  const seasons = [...s.seasons]
    .sort((a, b) => b.seasonNumber - a.seasonNumber)
    .map((season) => seasonBlock(s, season, episodes, fileById, profile, imdbNotes(imdb)));
  page.replaceChildren(el('div', { className: 'hero' }, [backdrop, head]), ...seasons);
  onChange = (change) => {
    if (change.entity === 'series' && change.seriesId === id && change.action === 'deleted') {
      window.location.hash = '#/';
    } else if (
      (change.entity === 'series' && change.seriesId === id) ||
      change.entity === 'episode' ||
      (['episodefile', 'release', 'download'].includes(change.entity) && change.seriesId === id)
    ) {
      redraw(() => detailPage(id));
    }
  };
  followQueue(`?seriesId=${id}`, () => detailPage(id));
}

/**
 * A season with its episodes.
 *
 * @param {object} s the series
 * @param {object} season the season
 * @param {Array<object>} episodes every episode of the series
 * @param {Map<number, object>} fileById the series' files by id
 * @param {object} [profile] the series' quality profile, for the files' scores
 * @param {Map<string, object>} [notes] what IMDb gave each episode, by season and number (orch.md decision 200)
 * @returns {HTMLElement} the block
 */
function seasonBlock(s, season, episodes, fileById, profile, notes = new Map()) {
  const mine = episodes
    .filter((e) => e.seasonNumber === season.seasonNumber)
    .sort((a, b) => b.episodeNumber - a.episodeNumber);
  const toggle = el('input', {
    type: 'checkbox',
    checked: season.monitored,
    tip: 'Monitor this season (on) or none of it (off)',
    onchange: (e) =>
      saveSeries(
        s,
        {
          seasons: s.seasons.map((x) =>
            x.seasonNumber === season.seasonNumber ? { ...x, monitored: e.target.checked } : x,
          ),
        },
        true,
      ),
  });
  const stats = season.statistics || {};
  // Each file once (a file may hold several episodes), oldest episode first (orch.md decision 157)
  const seasonFiles = [...new Set(mine.map((e) => e.episodeFileId).filter(Boolean))]
    .reverse()
    .map((id) => fileById.get(id))
    .filter(Boolean)
    .map((file) => ({ file, label: file.relativePath }));
  const rows = mine.map((e) =>
    el('tr', {}, [
      el('td', {}, [
        el('input', {
          type: 'checkbox',
          checked: e.monitored,
          'aria-label': `Monitor episode ${e.episodeNumber}`,
          tip: 'Monitor this episode',
          onchange: (ev) => monitorEpisodes([e.id], ev.target.checked),
        }),
      ]),
      el('td', { textContent: e.episodeNumber }),
      fromImdb(el('td', { textContent: e.title || 'TBA' }), notes.get(`${e.seasonNumber}x${e.episodeNumber}`), 'title'),
      fromImdb(
        el('td', { textContent: date(e.airDateUtc) }),
        notes.get(`${e.seasonNumber}x${e.episodeNumber}`),
        'airDate',
      ),
      imdbRatingCell(notes.get(`${e.seasonNumber}x${e.episodeNumber}`)),
      episodeFileCell(s, e, fileById.get(e.episodeFileId), profile),
      el('td', { className: 'actions' }, [
        button('Info', 'The episode, its file (full path, size, video, audio, subtitles) and its history', () =>
          episodeInfo(s, e, fileById.get(e.episodeFileId)),
        ),
        button('Search', 'Search the indexers for this episode and grab the best release', () =>
          command({ name: 'EpisodeSearch', episodeIds: [e.id] }, `Search for ${episodeCode(e)}`),
        ),
        button('Interactive…', 'See every release the indexers have for this episode, and pick one', () =>
          interactiveSearch(`episodeId=${e.id}`, `${s.title} ${episodeCode(e)}`),
        ),
      ]),
    ]),
  );
  return el('div', { className: 'season' }, [
    el('div', { className: 'season-head' }, [
      toggle,
      el('strong', { textContent: season.seasonNumber === 0 ? 'Specials' : `Season ${season.seasonNumber}` }),
      el('span', {
        className: 'muted',
        textContent: `${stats.episodeFileCount || 0}/${stats.episodeCount || 0} · ${stats.totalEpisodeCount || 0} episodes${stats.sizeOnDisk ? ` · ${bytes(stats.sizeOnDisk)}` : ''}`,
      }),
      button(
        'Search season…',
        'Search the indexers for this season’s monitored episodes: only what is missing, or the upgrades too (asks)',
        () =>
          searchDialog(`Search season ${season.seasonNumber} of ${s.title}`, (upgrades) =>
            command(
              { name: 'SeasonSearch', seriesId: s.id, seasonNumber: season.seasonNumber, upgrades },
              `Search for season ${season.seasonNumber}`,
            ),
          ),
      ),
      // Only what is missing, never an upgrade (orch.md decision 141); a season not monitored is not searched
      season.monitored
        ? button(
            'Search missing',
            'Search only this season’s monitored episodes already aired and without a file; nothing on disk is replaced',
            () =>
              command(
                { name: 'MissingEpisodeSearch', seriesId: s.id, seasonNumber: season.seasonNumber },
                `Search for what season ${season.seasonNumber} is missing`,
              ),
          )
        : null,
      button('Interactive…', 'See every release the indexers have for this season, and pick one', () =>
        interactiveSearch(
          `seriesId=${s.id}&seasonNumber=${season.seasonNumber}`,
          `${s.title} season ${season.seasonNumber}`,
        ),
      ),
      button('Rename…', 'See which of this season’s files the naming would rename, and choose', () =>
        renameDialog(s, season.seasonNumber),
      ),
      seasonFiles.length
        ? button(
            'Delete files…',
            'Delete this season’s files (to the recycle bin), and the torrents they came from; asks first',
            () => deleteFilesDialog(seasonFiles, `Delete the files of season ${season.seasonNumber}?`),
            'danger',
          )
        : null,
    ]),
    el('table', {}, [
      el('thead', {}, [
        el(
          'tr',
          {},
          ['', '#', 'Title', 'Air date', 'IMDb', 'File', ''].map((t) => el('th', { textContent: t })),
        ),
      ]),
      el('tbody', {}, rows),
    ]),
  ]);
}

/**
 * What IMDb gave each episode, by season and number (orch.md decision 200).
 *
 * @param {object} [imdb] what IMDb gave the series
 * @returns {Map<string, object>} e.g. 1x2 → its note
 */
function imdbNotes(imdb) {
  return new Map(((imdb && imdb.episodes) || []).map((n) => [`${n.season}x${n.episode}`, n]));
}

/** What a value from IMDb is called on the page. */
const IMDB_FIELDS = {
  rating: 'rating',
  year: 'year',
  runtime: 'runtime',
  genres: 'genres',
  status: 'end',
  title: 'title',
  airDate: 'day of airing',
  number: 'numbering',
  added: 'the episode itself',
};

/**
 * Marks a cell whose value came from IMDb: a mark and a tooltip.
 *
 * @param {HTMLElement} cell the cell
 * @param {object} [note] what IMDb gave the episode
 * @param {string} field title or airDate
 * @returns {HTMLElement} the cell
 */
function fromImdb(cell, note, field) {
  if (note && (note.fields.includes(field) || note.fields.includes('added'))) {
    cell.classList.add('from-imdb');
    cell.dataset.tip = note.fields.includes('added')
      ? 'Only IMDb has this episode (TVmaze does not yet)'
      : `The ${IMDB_FIELDS[field]} is IMDb’s (TVmaze says otherwise)`;
  }
  return cell;
}

/**
 * An episode's IMDb rating, linking to its IMDb page.
 *
 * @param {object} [note] what IMDb gave the episode
 * @returns {HTMLElement} the cell
 */
function imdbRatingCell(note) {
  if (!note || !note.rating) {
    return el('td', { className: 'muted', textContent: '' });
  }
  return el('td', {}, [
    el('a', {
      href: `https://www.imdb.com/title/${note.imdbId}/`,
      target: '_blank',
      rel: 'noopener',
      className: 'imdb-rating',
      textContent: `★ ${note.rating.toFixed(1)}`,
      tip: note.votes ? `IMDb: ${note.votes.toLocaleString()} votes` : 'IMDb',
    }),
  ]);
}

/**
 * The series' IMDb rating and which of its values are IMDb's.
 *
 * @param {object} imdb what IMDb gave the series
 * @returns {HTMLElement|null} the line, or nothing without IMDb
 */
function imdbFacts(imdb) {
  if (!imdb.imdbId) {
    return null;
  }
  const from = (imdb.seriesFields || []).filter((f) => f !== 'rating').map((f) => IMDB_FIELDS[f] || f);
  return el('div', { className: 'imdb-facts' }, [
    el('a', {
      href: `https://www.imdb.com/title/${imdb.imdbId}/`,
      target: '_blank',
      rel: 'noopener',
      className: 'badge imdb-badge',
      textContent: imdb.rating ? `IMDb ★ ${imdb.rating.toFixed(1)}` : 'IMDb',
      tip: imdb.votes ? `${imdb.votes.toLocaleString()} votes on IMDb` : 'Its page on IMDb',
    }),
    from.length ? el('span', { className: 'muted small', textContent: ` From IMDb: ${from.join(', ')}` }) : null,
  ]);
}

/**
 * The seasons IMDb numbers otherwise, and the choice of numbering as IMDb or as TVmaze (orch.md decision 200), each
 * through the preview (orch.md decision 203); Compare numbering… opens the preview at any time.
 *
 * @param {object} s the series
 * @param {object} imdb what IMDb gave it
 * @returns {HTMLElement|null} the note, or nothing without IMDb's episodes
 */
function imdbNumbering(s, imdb) {
  const asImdb = imdb.numbering === 'imdb';
  const seasons = imdb.differingSeasons || [];
  if (!imdb.imdbId || (!asImdb && !(imdb.episodes || []).length)) {
    return null;
  }
  const text = asImdb
    ? 'Numbered as IMDb. The indexers search by TheTVDB’s numbering, usually TVmaze’s.'
    : seasons.length
      ? `IMDb numbers season${seasons.length > 1 ? 's' : ''} ${seasons.join(', ')} otherwise: TVmaze’s numbering is kept.`
      : 'IMDb numbers it as TVmaze does.';
  return el('div', { className: seasons.length || asImdb ? 'imdb-numbering' : 'imdb-numbering quiet' }, [
    el('span', { textContent: text }),
    button(
      'Compare numbering…',
      asImdb
        ? 'Each episode as numbered now (IMDb) beside TVmaze’s numbering, with its file; changes nothing'
        : 'Each episode as numbered now (TVmaze) beside IMDb’s numbering, with its file; changes nothing',
      () => numberingPreview(s, imdb),
    ),
    asImdb || seasons.length
      ? button(asImdb ? 'Number as TVmaze…' : 'Number as IMDb…', 'Shows what changes first, then asks', () =>
          numberingPreview(s, imdb),
        )
      : null,
  ]);
}

/**
 * A season and number, as Sonarr writes them.
 *
 * @param {object} [x] season and episode
 * @returns {string} e.g. S01E02, or —
 */
function seasonEpisode(x) {
  return x ? `S${String(x.season).padStart(2, '0')}E${String(x.episode).padStart(2, '0')}` : '—';
}

/**
 * Whether a file's name fits, now and then: ✓ or ✗.
 *
 * @param {boolean} now fits now
 * @param {boolean} then would fit
 * @returns {HTMLElement} the mark
 */
function fitMark(now, then) {
  const mark = (ok) => (ok ? '✓' : '✗');
  return el('span', {
    className: then ? 'fit yes' : 'fit no',
    textContent: `${mark(now)} → ${mark(then)}`,
    tip: `Its name fits ${now ? 'now' : 'nothing now'}; ${then ? 'it would fit' : 'it would not fit (Rename… would rename it)'}`,
  });
}

/**
 * What numbering the series as IMDb would do (or back as TVmaze), without doing it (orch.md decision 203): every
 * episode as it is beside its season and number then, its file and whether the file's name fits now and would, the
 * episodes only IMDb has, and the folder's files that fit no episode now with those that would fit. The change is
 * made from here.
 *
 * @param {object} s the series
 * @param {object} imdb what IMDb gave it
 */
async function numberingPreview(s, imdb) {
  const asImdb = imdb.numbering === 'imdb';
  const then = asImdb ? 'TVmaze' : 'IMDb';
  const body = el('div', { className: 'numbering-preview' }, [
    el('p', { className: 'muted', textContent: 'Reading…' }),
  ]);
  const change = button(
    asImdb ? 'Number as TVmaze' : 'Number as IMDb',
    asImdb
      ? 'Take TVmaze’s seasons and numbers again; Rename… then shows the files to rename'
      : 'Take IMDb’s seasons and numbers; the indexers search by TheTVDB’s (usually TVmaze’s), so searches may find nothing',
    async () => {
      change.disabled = true;
      try {
        await api('PUT', `/api/v1/series/${s.id}/imdb/numbering`, { numbering: asImdb ? 'tvmaze' : 'imdb' });
        dialog.close();
        toast(asImdb ? 'Numbered as TVmaze' : 'Numbered as IMDb');
        redraw(() => detailPage(s.id));
      } catch (e) {
        change.disabled = false;
        toast(e.message, true);
      }
    },
    'primary',
  );
  change.disabled = true;
  const dialog = modal(
    `Numbering of ${s.title}: now and as ${then}`,
    [body, el('div', { className: 'toolbar' }, [change, button('Cancel', 'Change nothing', () => dialog.close())])],
    'wide numbering-dialog',
  );
  let p;
  try {
    p = await api('GET', `/api/v1/series/${s.id}/imdb/preview`);
  } catch (e) {
    body.replaceChildren(el('p', { className: 'test-result failed', textContent: e.message }));
    return;
  }
  const sum = p.summary;
  const rows = p.rows.map((r) =>
    el('tr', { className: r.changed ? 'changed' : '' }, [
      el('td', { textContent: seasonEpisode(r.now) }),
      el('td', { textContent: r.now ? r.now.title : '' }),
      el('td', { textContent: r.now ? r.now.airDate : '' }),
      el('td', { className: 'then', textContent: r.after ? seasonEpisode(r.after) : 'goes' }),
      el('td', { textContent: r.after ? r.after.title : '' }),
      el(
        'td',
        {},
        r.file ? [el('code', { textContent: r.file.path }), ' ', fitMark(r.file.fitsNow, r.file.fitsAfter)] : [],
      ),
    ]),
  );
  const unlinked = [...p.unlinked].sort((a, b) => Number(b.fitsAfter) - Number(a.fitsAfter));
  body.replaceChildren(
    el('p', {
      textContent: `${sum.changed} of ${sum.episodes} episodes change season or number${sum.imdbOnly ? `, ${sum.imdbOnly} only ${then} has` : ''}. Files whose name fits: ${sum.filesFitNow} of ${sum.files} now, ${sum.filesFitAfter} as ${then}. Files that fit no episode: ${sum.unlinked}, of which ${sum.unlinkedWouldFit} would fit.`,
    }),
    el('div', { className: 'numbering-table' }, [
      el('table', { className: 'activity' }, [
        el('thead', {}, [
          el(
            'tr',
            {},
            ['Now', 'Title', 'Aired', `As ${then}`, `${then}’s title`, 'File (fits now → then)'].map((t) =>
              el('th', { textContent: t }),
            ),
          ),
        ]),
        el('tbody', {}, rows),
      ]),
    ]),
    unlinked.length
      ? el('section', { className: 'numbering-files' }, [
          el('h3', { textContent: 'Files that fit no episode now' }),
          button(
            'Import files…',
            'Choose the episode of each, and import it where it is (orch.md decision 206)',
            () => {
              dialog.close();
              importFilesDialog(s);
            },
          ),
          el(
            'ul',
            { className: 'numbering-unlinked' },
            unlinked.map((u) =>
              el('li', { className: u.fitsAfter ? 'fit yes' : 'fit no' }, [
                el('code', { textContent: u.path }),
                ` ${u.fitsAfter ? `✓ would fit as ${then}` : '✗ would still fit none'}`,
              ]),
            ),
          ),
        ])
      : null,
  );
  change.disabled = false;
}

/**
 * Compare numbering… from outside the series' IMDb line (the Library check, the banner of files not recognised):
 * reads what IMDb gave the series first (orch.md decision 205).
 *
 * @param {object} s the series: id and title
 */
async function openNumberingPreview(s) {
  let imdb = { numbering: 'tvmaze' };
  try {
    imdb = await api('GET', `/api/v1/series/${s.id}/imdb`);
  } catch {
    // as TVmaze, then
  }
  await numberingPreview(s, imdb);
}
