// How series are monitored and upgraded (orch.md decisions 161 and 163), and the search of a series' monitored
// episodes.

/** Sonarr's monitor options when a series is added. */
const MONITOR_OPTIONS = [
  ['all', 'All episodes'],
  ['future', 'Future episodes'],
  ['missing', 'Missing episodes'],
  ['existing', 'Existing episodes'],
  ['recent', 'Recent episodes'],
  ['pilot', 'Pilot episode'],
  ['firstSeason', 'First season'],
  ['lastSeason', 'Last season'],
  ['none', 'None'],
];

/**
 * A monitor option's name (orch.md decision 163).
 *
 * @param {string|null} mode Sonarr's option, e.g. future
 * @returns {string} its name, or Not set
 */
function monitorLabel(mode) {
  if (!mode) {
    return 'Not set';
  }
  const found = MONITOR_OPTIONS.find(([v]) => v === mode);
  return found ? found[1] : mode === 'latestSeason' ? 'Latest season' : mode;
}

/** What each monitor option does to a series already in the library (orch.md decision 163). */
const MONITOR_HELP = {
  all: 'Every episode, aired or not, missing or with a file',
  future: 'Only what has not aired yet, and the seasons to come; the aired ones are unmonitored, even with a file',
  missing: 'The episodes without a file, and those not aired yet',
  existing: 'The episodes with a file, and those not aired yet',
  recent: 'The last 90 days and what has not aired yet',
  pilot: 'Only the first episode',
  firstSeason: 'Only the first season',
  lastSeason: 'Only the last season',
  none: 'No episode',
};

/**
 * Asks what a series' or season's search grabs (orch.md decision 161): only what is missing (the default), or the
 * upgrades too, the files below the cutoff replaced.
 *
 * @param {string} title the dialog's title
 * @param {function(boolean): void} go runs the search, upgrades or not
 */
function searchDialog(title, go) {
  const name = `search-kind-${Date.now()}`;
  const missing = el('input', { type: 'radio', name, checked: true });
  const upgrades = el('input', { type: 'radio', name });
  const dialog = modal(title, [
    el('ul', { className: 'file-picks' }, [
      el('li', { className: 'file-pick' }, [
        el('label', { className: 'choice' }, [missing, ' Only what is missing: nothing on disk is replaced']),
      ]),
      el('li', { className: 'file-pick' }, [
        el('label', { className: 'choice' }, [
          upgrades,
          ' What is missing and the upgrades: files below the cutoff are replaced',
        ]),
      ]),
    ]),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without searching', () => dialog.close()),
      button(
        'Search',
        'Search the indexers now',
        () => {
          dialog.close();
          go(upgrades.checked);
        },
        'primary',
      ),
    ]),
  ]);
}

/**
 * Applies a monitor option to series already in the library (orch.md decision 163), as Add does: e.g. Future episodes
 * unmonitors what has aired and keeps the seasons to come. For one series (its page) only the option is asked; for
 * many (the Series page), every series is listed with how it is monitored now, filtered by name and by that, each
 * ticked to receive the option. Episodes already downloading are left in the queue.
 *
 * @param {Array<{id: number, title: string, monitoring: ?string}>} list the series
 * @param {function(): void} [done] after applying
 * @param {boolean} [one] the series' own page: no list
 */
function monitoringDialog(list, done, one) {
  const mode = el(
    'select',
    { 'aria-label': 'Monitor option' },
    MONITOR_OPTIONS.map(([v, t]) => el('option', { value: v, textContent: t })),
  );
  mode.value = one && list[0].monitoring && MONITOR_HELP[list[0].monitoring] ? list[0].monitoring : 'future';
  const help = el('p', { className: 'muted small' });
  const explain = () => (help.textContent = MONITOR_HELP[mode.value] || '');
  mode.addEventListener('change', explain);
  explain();
  const boxes = new Map(list.map((x) => [x.id, tickBox(one, `Apply to ${x.title}`)]));
  const rows = list.map((x) =>
    el('li', { className: 'file-pick', 'data-title': plainName(x.title), 'data-mode': x.monitoring || 'notSet' }, [
      el('label', { className: 'choice' }, [
        boxes.get(x.id),
        ` ${x.title}`,
        el('span', { className: 'muted small', textContent: ` · ${monitorLabel(x.monitoring)}` }),
      ]),
    ]),
  );
  const nameFilter = el('input', { type: 'search', placeholder: 'Filter', 'aria-label': 'Filter the series' });
  const modeFilter = el(
    'select',
    { 'aria-label': 'Only the series monitored this way' },
    [['', 'Any monitoring'], ...MONITOR_OPTIONS, ['notSet', 'Not set']].map(([v, t]) =>
      el('option', { value: v, textContent: t }),
    ),
  );
  const visible = () => rows.filter((r) => !r.hidden);
  const filterRows = () => {
    const words = plainName(nameFilter.value.trim());
    rows.forEach(
      (r) =>
        (r.hidden =
          (Boolean(words) && !r.dataset.title.includes(words)) ||
          (Boolean(modeFilter.value) && r.dataset.mode !== modeFilter.value)),
    );
  };
  nameFilter.addEventListener('input', filterRows);
  modeFilter.addEventListener('change', filterRows);
  const tickShown = tickBox(false, 'Tick every series shown');
  tickShown.addEventListener('change', () =>
    visible().forEach((r) => (r.querySelector('input[type=checkbox]').checked = tickShown.checked)),
  );
  const apply = async (e) => {
    const seriesIds = list.filter((x) => boxes.get(x.id).checked).map((x) => x.id);
    if (!seriesIds.length) {
      toast('Tick at least one series', true);
      return;
    }
    e.currentTarget.disabled = true;
    try {
      await api('POST', '/api/v1/series/monitoring', { seriesIds, monitor: mode.value });
      dialog.close();
      toast(`${monitorLabel(mode.value)}: applied to ${seriesIds.length} series`);
      if (done) {
        done();
      }
    } catch (err) {
      toast(err.message, true);
      e.currentTarget.disabled = false;
    }
  };
  const dialog = modal(one ? `Monitor ${list[0].title}` : 'Monitoring', [
    el('div', { className: 'toolbar' }, [el('span', { textContent: 'Monitor:' }), mode]),
    help,
    el('p', {
      className: 'muted small',
      textContent:
        'Episodes already in the queue are left there: remove them in Activity → Queue if they are no longer wanted.',
    }),
    ...(one
      ? []
      : [
          el('div', { className: 'toolbar' }, [
            nameFilter,
            modeFilter,
            el('label', { className: 'choice' }, [tickShown, ' All shown']),
          ]),
          el('ul', { className: 'file-picks upgrades-list' }, rows),
        ]),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without changing anything', () => dialog.close()),
      button('Apply', 'Apply the option to the series ticked', apply, 'primary'),
    ]),
  ]);
}

/**
 * Turns the automatic upgrades of many series on or off (orch.md decision 161): every series, those shown by the
 * filter first, each ticked as it is now; Save changes only those whose tick changed, through the series editor.
 *
 * @param {Array<object>} list the series, with autoUpgrades
 * @param {function(): void} [done] after saving
 */
function upgradesDialog(list, done) {
  const filter = el('input', { type: 'search', placeholder: 'Filter', 'aria-label': 'Filter the series' });
  const boxes = new Map(list.map((x) => [x.id, tickBox(x.autoUpgrades, `Upgrade ${x.title} automatically`)]));
  const rows = list.map((x) =>
    el('li', { className: 'file-pick', 'data-title': plainName(x.title) }, [
      el('label', {}, [boxes.get(x.id), ` ${x.title}`]),
    ]),
  );
  filter.addEventListener('input', () => {
    const words = plainName(filter.value.trim());
    rows.forEach((r) => (r.hidden = Boolean(words) && !r.dataset.title.includes(words)));
  });
  const save = async (e) => {
    const on = list.filter((x) => !x.autoUpgrades && boxes.get(x.id).checked).map((x) => x.id);
    const off = list.filter((x) => x.autoUpgrades && !boxes.get(x.id).checked).map((x) => x.id);
    e.currentTarget.disabled = true;
    try {
      if (on.length) {
        await api('PUT', '/api/v3/series/editor', { seriesIds: on, autoUpgrades: true });
      }
      if (off.length) {
        await api('PUT', '/api/v3/series/editor', { seriesIds: off, autoUpgrades: false });
      }
      dialog.close();
      toast(`Upgrade automatically: ${on.length} turned on, ${off.length} turned off`);
      if (done) {
        done();
      }
    } catch (err) {
      toast(err.message, true);
      e.currentTarget.disabled = false;
    }
  };
  const dialog = modal('Upgrade automatically', [
    el('p', {
      className: 'muted small',
      textContent:
        'Ticked, a series grabs better releases of its files below the cutoff by itself (RSS sync). Unticked, only a search you ask for upgrades them.',
    }),
    filter,
    el('ul', { className: 'file-picks upgrades-list' }, rows),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without saving', () => dialog.close()),
      button('Save', 'Save the series whose tick changed', save, 'primary'),
    ]),
  ]);
}

/**
 * Monitors or unmonitors episodes.
 *
 * @param {Array<number>} ids the episodes
 * @param {boolean} monitored the flag
 */
async function monitorEpisodes(ids, monitored) {
  try {
    await api('PUT', '/api/v3/episode/monitor', { episodeIds: ids, monitored });
  } catch (e) {
    toast(e.message, true);
  }
}

/**
 * A name as the series box compares it: lower case, without accents.
 *
 * @param {string} text a name, or what is typed
 * @returns {string} the name to compare
 */
function plainName(text) {
  return (text || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase();
}
