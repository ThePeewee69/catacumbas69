// A series' page: its fanart, facts, actions and seasons.

/**
 * A series with its seasons and episodes.
 *
 * @param {number} id the series
 */
async function detailPage(id) {
  const [s, episodes, profiles, files, queue, suspects] = await Promise.all([
    api('GET', `/api/v3/series/${id}`),
    api('GET', `/api/v3/episode?seriesId=${id}`),
    api('GET', '/api/v3/qualityprofile'),
    api('GET', `/api/v3/episodefile?seriesId=${id}`),
    queueByEpisode(`?seriesId=${id}`),
    readSuspects(),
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
        el('button', {
          type: 'button',
          textContent: 'Refresh',
          tip: 'Read this series again from TVmaze (and TMDB): new episodes, dates and pictures',
          onclick: () => refresh(s.id),
        }),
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
        button('Rescan', "Read the series' folder again: new, changed and missing files", () =>
          command({ name: 'RescanSeries', seriesId: s.id }, `Rescan of ${s.title}`),
        ),
        button('Rename…', 'See what a rename would change (its name, folder and files) and choose what to rename', () =>
          renameDialog(s),
        ),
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
    .map((season) => seasonBlock(s, season, episodes, fileById, profile));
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
 * @returns {HTMLElement} the block
 */
function seasonBlock(s, season, episodes, fileById, profile) {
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
      el('td', { textContent: e.title || 'TBA' }),
      el('td', { textContent: date(e.airDateUtc) }),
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
          ['', '#', 'Title', 'Air date', 'File', ''].map((t) => el('th', { textContent: t })),
        ),
      ]),
      el('tbody', {}, rows),
    ]),
  ]);
}
