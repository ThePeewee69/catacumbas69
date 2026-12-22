// Editing, refreshing and deleting a series, and deleting its files (orch.md decision 157).

/**
 * Changes a series as Sonarr's Edit does (orch.md decision 152): its quality profile, whether new seasons are
 * monitored, its type and season folders. A new profile grades its files again (Wanted → Cutoff unmet); nothing is
 * searched for. Its file name formats open from here (orch.md decision 209). The folder and tags are not changed
 * here. The titles saved from an interactive search are listed, and any can be forgotten (orch.md decision 181).
 *
 * @param {object} s the series
 */
async function editSeriesDialog(s) {
  let profiles;
  let searchTerms;
  try {
    [profiles, searchTerms] = await Promise.all([
      profilesDefaultFirst(),
      api('GET', `/api/v1/series/${s.id}/search-terms`).then((a) => a.searchTerms),
    ]);
  } catch (e) {
    toast(e.message, true);
    return;
  }
  const profile = select(
    profiles.map((p) => [p.id, p.name]),
    s.qualityProfileId,
    { tip: 'The qualities Catasonarr may download for it, and the one it aims for (★ the default)' },
  );
  const newItems = select(
    [
      ['all', 'Monitored'],
      ['none', 'Not monitored'],
    ],
    s.monitorNewItems || 'all',
    { tip: 'Whether the seasons TVmaze adds later are monitored' },
  );
  const type = select(
    ['standard', 'daily', 'anime'].map((t) => [t, t]),
    s.seriesType || 'standard',
    { tip: 'How episodes are numbered: standard (S01E01), daily (by date) or anime (absolute numbers)' },
  );
  const seasonFolder = el('input', {
    type: 'checkbox',
    checked: s.seasonFolder,
    tip: 'Keep each season in its own folder (Season 01, Season 02, …); files already there are not moved',
  });
  const autoUpgrades = tickBox(
    s.autoUpgrades,
    'Grab better releases of its files below the cutoff by themselves (RSS sync); off, only a search you ask for upgrades them',
  );
  const forgotten = new Set();
  const terms = el('ul', { className: 'search-terms-edit' });
  const drawTerms = () => {
    terms.replaceChildren(
      ...(searchTerms.length
        ? searchTerms.map((t) =>
            el('li', { className: forgotten.has(t) ? 'forgotten' : '' }, [
              el('span', { textContent: t }),
              el('button', {
                type: 'button',
                className: 'search-title-x',
                textContent: forgotten.has(t) ? '↺' : '×',
                tip: forgotten.has(t) ? `Keep ${t}` : `Stop searching ${s.title} by ${t} (on Save)`,
                'aria-label': forgotten.has(t) ? `Keep ${t}` : `Forget ${t}`,
                onclick: () => {
                  if (!forgotten.delete(t)) {
                    forgotten.add(t);
                  }
                  drawTerms();
                },
              }),
            ]),
          )
        : [el('li', { className: 'muted small', textContent: 'None: save one from an interactive search' })]),
    );
  };
  drawTerms();
  // Its file name formats, in their own window (orch.md decision 209)
  const formatsSummary = el('span', { className: 'muted small', textContent: '…' });
  const formatsRow = el('div', { className: 'name-format-row' }, [
    button(
      'File name formats…',
      `How ${s.title}’s file names are read: its own formats, and the others it uses`,
      () => seriesNameFormatsDialog(s), // over Edit…, which keeps what is not saved yet
    ),
    formatsSummary,
  ]);
  nameFormatsSummary(s)
    .then((text) => {
      formatsSummary.textContent = text;
    })
    .catch(() => {
      formatsSummary.textContent = '';
    });
  const save = async (e) => {
    const change = {
      seriesIds: [s.id],
      qualityProfileId: Number(profile.value),
      monitorNewItems: newItems.value,
      seriesType: type.value,
      seasonFolder: seasonFolder.checked,
      autoUpgrades: autoUpgrades.checked,
    };
    e.currentTarget.disabled = true;
    try {
      await api('PUT', '/api/v3/series/editor', change);
      for (const t of forgotten) {
        await api('DELETE', `/api/v1/series/${s.id}/search-terms?term=${encodeURIComponent(t)}`);
      }
      dialog.close();
      toast(
        change.qualityProfileId === s.qualityProfileId
          ? `${s.title} saved`
          : `${s.title} saved: its files are graded again on the new profile`,
      );
      route();
      // Orch.md decision 177: a new type or season folders may want the files moved or renamed; asks, never by itself
      const typeChanged = change.seriesType !== (s.seriesType || 'standard');
      const foldersChanged = change.seasonFolder !== Boolean(s.seasonFolder);
      if (typeChanged || foldersChanged) {
        filesPlaceDialog(
          s,
          typeChanged
            ? `${s.title} is now ${change.seriesType}.`
            : `${s.title} now ${change.seasonFolder ? 'keeps' : 'does not keep'} each season in its own folder.`,
        );
      }
    } catch (err) {
      toast(err.message, true);
      e.currentTarget.disabled = false;
    }
  };
  const dialog = modal(`Edit ${s.title}`, [
    el('div', { className: 'form' }, [
      ...formRow('Quality profile', profile),
      ...formRow('New seasons', newItems),
      ...formRow('Series type', type),
      ...formRow('Season folders', seasonFolder),
      ...formRow('Upgrade automatically', autoUpgrades),
      ...formRow('Search titles', terms),
      ...formRow('File name formats', formatsRow),
    ]),
    el('p', {
      className: 'muted small',
      textContent:
        'A new quality profile grades the files on disk again (Wanted → Cutoff unmet); the searches do the rest, as in Sonarr.',
    }),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without saving', () => dialog.close()),
      button('Save', `Save ${s.title}`, save, 'primary'),
    ]),
  ]);
}

/**
 * Saves a change to a series.
 *
 * @param {object} s the series
 * @param {object} change the fields that change
 * @param {boolean} [reload] draw the page again afterwards
 */
async function saveSeries(s, change, reload = false) {
  try {
    Object.assign(s, await api('PUT', `/api/v3/series/${s.id}`, { ...s, ...change }));
    toast('Saved');
    if (reload) {
      route();
    }
  } catch (e) {
    toast(e.message, true);
  }
}

/**
 * Refreshes one series, or all.
 *
 * @param {number} [seriesId] the series, or none for all
 */
async function refresh(seriesId) {
  try {
    await api('POST', '/api/v3/command', seriesId ? { name: 'RefreshSeries', seriesId } : { name: 'RefreshSeries' });
    toast('Refresh started; it runs in the background');
  } catch (e) {
    toast(e.message, true);
  }
}

/**
 * Deletes a series, after asking. With its folder, its torrents still in the download clients can go too, with
 * their files (orch.md decision 157): ticked when there are some.
 *
 * @param {object} s the series
 * @param {boolean} deleteFiles delete its folder too
 */
async function remove(s, deleteFiles) {
  const go = async (removeTorrents) => {
    try {
      await api('DELETE', `/api/v3/series/${s.id}?deleteFiles=${deleteFiles}&removeTorrents=${removeTorrents}`);
      toast(`${s.title} deleted`);
      window.location.hash = '#/';
    } catch (e) {
      toast(e.message, true);
    }
  };
  if (!deleteFiles) {
    if (window.confirm(`Delete ${s.title} from Catasonarr (files stay)?`)) {
      await go(false);
    }
    return;
  }
  let torrents;
  try {
    torrents = await api('GET', `/api/v3/series/${s.id}/torrents`);
  } catch (e) {
    toast(e.message, true);
    return;
  }
  const tick = tickBox(true, 'Also remove these torrents and what is left of their files from the download clients');
  const dialog = modal(`Delete ${s.title} and its folder?`, [
    el('p', { textContent: `Its folder ${s.path} on the NAS is deleted too: this cannot be undone.` }),
    ...(torrents.length
      ? [
          el('div', { className: 'form' }, [...formRow('Remove its torrents from the client', tick)]),
          el(
            'ul',
            { className: 'muted small torrent-list' },
            torrents.map((t) => el('li', { textContent: `${t.torrent} (${t.client}, ${t.state})` })),
          ),
        ]
      : []),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without deleting', () => dialog.close()),
      button(
        'Delete',
        'Delete the series and its folder',
        async () => {
          dialog.close();
          await go(torrents.length > 0 && tick.checked);
        },
        'danger',
      ),
    ]),
  ]);
}

/**
 * Deletes episode files after asking (to the recycle bin), one or a season's (orch.md decision 157). An import
 * moves the video out of its torrent, so a torrent still in its client keeps only what was left (samples, .nfo,
 * folders): ticked by default, it is removed from the client with its files.
 *
 * @param {Array<{file: object, label: string}>} items the files, each with what to call it
 * @param {string} title the dialog's title
 */
async function deleteFilesDialog(items, title) {
  let sources;
  try {
    const query = new URLSearchParams(items.map((i) => ['episodeFileIds', String(i.file.id)]));
    sources = await api('GET', `/api/v3/episodefile/sources?${query}`);
  } catch (e) {
    toast(e.message, true);
    return;
  }
  const sourceOf = new Map(sources.map((x) => [x.episodeFileId, x]));
  const picks = items.map(() => tickBox(true, 'Delete this file'));
  const chosen = () => items.filter((i, k) => picks[k].checked);
  const torrents = () => [
    ...new Map(
      chosen()
        .map((i) => sourceOf.get(i.file.id))
        .filter((x) => x && x.inClient)
        .map((x) => [x.downloadId, x]),
    ).values(),
  ];
  const torrentTick = tickBox(true, 'Also remove the torrents these files came from, with what is left of them');
  const torrentList = el('ul', { className: 'muted small torrent-list' });
  const torrentPart = el('div', {}, [
    el('div', { className: 'form' }, [...formRow('Remove the torrents from the client', torrentTick)]),
    torrentList,
  ]);
  const show = () => {
    const now = torrents();
    torrentList.replaceChildren(...now.map((x) => el('li', { textContent: `${x.torrent} (${x.client})` })));
    torrentPart.hidden = now.length === 0;
  };
  picks.forEach((p) => p.addEventListener('change', show));
  show();
  const go = async () => {
    const ids = chosen().map((i) => i.file.id);
    if (!ids.length) {
      dialog.close();
      return;
    }
    const removeTorrents = torrentTick.checked && torrents().length > 0;
    try {
      if (ids.length === 1) {
        await api('DELETE', `/api/v3/episodefile/${ids[0]}?removeTorrents=${removeTorrents}`);
      } else {
        await api('DELETE', `/api/v3/episodefile/bulk?removeTorrents=${removeTorrents}`, { episodeFileIds: ids });
      }
      dialog.close();
      toast(ids.length === 1 ? 'File deleted' : `${ids.length} files deleted`);
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const files =
    items.length === 1
      ? el('p', { className: 'release-title', textContent: items[0].label })
      : el(
          'ul',
          { className: 'file-picks' },
          items.map((i, k) => el('li', { className: 'file-pick' }, [el('label', {}, [picks[k], ` ${i.label}`])])),
        );
  const dialog = modal(title, [
    files,
    el('p', { className: 'muted small', textContent: 'The files go to the recycle bin.' }),
    torrentPart,
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without deleting', () => dialog.close()),
      button('Delete', 'Delete the ticked files as asked', go, 'danger'),
    ]),
  ]);
}
