// Catasonarr's pages (orch.md decisions 109, 112, 114, 115 and 122): the series, adding a series, importing the series
// already on the NAS, a series with its episodes, files and searches, the activity (queue, history, blocklist) and
// the settings. They use Sonarr's API v3 with the Dex session and the CSRF token, as Sonarr's own page uses it.

/** Grows on every page change, so work a page left behind (the import's searches) stops. */
let generation = 0;

/**
 * What the page shown does when Catasonarr says something changed (orch.md decision 118): set by each page as it is
 * drawn, cleared on every page change.
 *
 * @type {((change: object) => void) | null}
 */
let onChange = null;

/** The series page's filter, kept when the page is drawn again. */
let seriesFilter = '';

/** The cookie Spring Security writes the CSRF token into (SEC-2). */
const CSRF_COOKIE = 'XSRF-TOKEN';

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

/** The series list's filters (orch.md decision 163): empty is any. */
const seriesFilters = { monitoring: '', monitored: '', upgrades: '', profile: '' };

const page = document.getElementById('page');

/**
 * Reads the CSRF token from its cookie.
 *
 * @returns {string} the token, or an empty string when there is none
 */
function csrfToken() {
  const cookie = document.cookie.split('; ').find((c) => c.startsWith(`${CSRF_COOKIE}=`));
  return cookie ? decodeURIComponent(cookie.slice(CSRF_COOKIE.length + 1)) : '';
}

/**
 * Calls Catasonarr's API.
 *
 * @param {string} method GET, POST, PUT or DELETE
 * @param {string} path e.g. /api/v3/series
 * @param {object} [body] sent as JSON
 * @param {{text: boolean}} [options] text: the body is YAML text, and a YAML answer comes back as text (decision 152)
 * @returns {Promise<any>} the answer's JSON, or null when empty
 */
async function api(method, path, body, options = {}) {
  const headers = { Accept: options.text ? 'application/yaml, application/json' : 'application/json' };
  if (body !== undefined) {
    headers['Content-Type'] = options.text ? 'application/yaml' : 'application/json';
  }
  if (method !== 'GET') {
    headers['X-XSRF-TOKEN'] = csrfToken();
  }
  const request = { method, path, time: new Date() };
  let response;
  try {
    response = await fetch(path, {
      method,
      headers,
      body: body === undefined ? undefined : options.text ? body : JSON.stringify(body),
    });
  } catch {
    throw notAnswering(request); // no answer at all: meloes out of reach
  }
  if (response.status === 401) {
    window.location.reload(); // the session expired: the reload goes through Dex
    throw new Error('Signed out');
  }
  request.status = response.status;
  request.traceId = response.headers.get('X-Trace-Id') || '';
  const text = await response.text();
  if (response.status >= 502 && response.status <= 504) {
    throw notAnswering(request);
  }
  if (response.ok && method !== 'GET' && YAML_CHANGES.test(path)) {
    checkYamlSoon();
  }
  if (options.text && response.ok && (response.headers.get('Content-Type') || '').includes('yaml')) {
    return text;
  }
  let json;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    throw notAnswering(request); // a page instead of data: the router's, while Catasonarr restarts
  }
  if (!response.ok) {
    const message = Array.isArray(json) ? json.map((f) => f.errorMessage).join('; ') : json && json.message;
    throw Object.assign(new Error(message || `${response.status} ${response.statusText}`), { request });
  }
  return json;
}

/**
 * The error of a call Catasonarr did not answer: it is restarting (the router answers with its own page) or out of
 * reach.
 *
 * @param {object} request the call: method, path, time, and status when there was one
 * @returns {Error} the error, with unavailable and request set
 */
function notAnswering(request) {
  return Object.assign(new Error('Catasonarr did not answer: it may be restarting'), { unavailable: true, request });
}

/**
 * Creates an element.
 *
 * @param {string} tag the tag
 * @param {object} [props] properties, e.g. className, textContent, href; tip is the tooltip (orch.md decision 121)
 * @param {Array<Node|string>} [children] what goes inside
 * @returns {HTMLElement} the element
 */
function el(tag, props = {}, children = []) {
  const node = document.createElement(tag);
  Object.entries(props).forEach(([key, value]) => {
    if (key === 'dataset') {
      Object.assign(node.dataset, value);
    } else if (key === 'tip') {
      node.dataset.tip = value;
    } else if (key.startsWith('on')) {
      node.addEventListener(key.slice(2), value);
    } else if (key.includes('-')) {
      node.setAttribute(key, value);
    } else {
      node[key] = value;
    }
  });
  children.filter((c) => c !== null && c !== undefined).forEach((c) => node.append(c));
  return node;
}

/**
 * Shows a short message at the bottom right, above any dialog.
 *
 * @param {string} text the message
 * @param {boolean} [error] whether it is an error
 */
function toast(text, error = false) {
  const box = document.getElementById('toast');
  box.textContent = text;
  box.classList.toggle('error', error);
  // A popover, in the top layer: shown again, it comes above a dialog opened since (a test's result, say)
  if (box.matches(':popover-open')) {
    box.hidePopover();
  }
  box.showPopover();
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => {
    if (box.matches(':popover-open')) {
      box.hidePopover();
    }
  }, 6000);
}

/**
 * A poster from TMDB or TVmaze (a series not in the library yet), or a grey box when there is none.
 *
 * @param {string} [url] the poster's address
 * @param {string} title the series' title, for the image's text
 * @returns {HTMLElement} the image
 */
function poster(url, title) {
  return url
    ? el('img', { src: smaller(url, 'w342'), alt: title, loading: 'lazy' })
    : el('div', { className: 'poster-missing' });
}

/**
 * TMDB's address of a smaller size of a picture, when it is TMDB's original; others as they are.
 *
 * @param {string} url the picture's address
 * @param {string} size TMDB's size, e.g. w342
 * @returns {string} the address
 */
function smaller(url, size) {
  return url.replace('image.tmdb.org/t/p/original/', `image.tmdb.org/t/p/${size}/`);
}

/**
 * A short, stable mark of a text, so a picture's address changes when its source does.
 *
 * @param {string} text e.g. the picture's source
 * @returns {string} the mark
 */
function mark(text) {
  let h = 0;
  for (const c of text) {
    h = (Math.imul(31, h) + c.codePointAt(0)) | 0;
  }
  return (h >>> 0).toString(36);
}

/**
 * The address of a series' picture kept by Catasonarr (orch.md decision 128), kept a year by the browser.
 *
 * @param {object} s the series
 * @param {string} type poster or fanart
 * @param {string} remote where the picture comes from
 * @returns {string} the address
 */
function coverUrl(s, type, remote) {
  return `/MediaCover/${s.id}/${type}.jpg?v=${mark(remote)}`;
}

/**
 * A series' poster kept by Catasonarr; TMDB's smaller one when Catasonarr has none, a grey box when there is none.
 *
 * @param {object} s the series, with remotePoster
 * @returns {HTMLElement} the image
 */
function seriesPoster(s) {
  if (!s.remotePoster) {
    return el('div', { className: 'poster-missing' });
  }
  const img = el('img', { src: coverUrl(s, 'poster', s.remotePoster), alt: s.title, loading: 'lazy' });
  img.addEventListener('error', () => img.replaceWith(poster(s.remotePoster, s.title)), { once: true });
  return img;
}

/**
 * Bytes as GB or TB.
 *
 * @param {number} bytes the bytes
 * @returns {string} e.g. 1.2 TB
 */
function size(bytes) {
  if (bytes === null || bytes === undefined) {
    return '?';
  }
  const tb = bytes / 1024 ** 4;
  return tb >= 1 ? `${tb.toFixed(1)} TB` : `${(bytes / 1024 ** 3).toFixed(1)} GB`;
}

/**
 * A date in the user's format.
 *
 * @param {string} [iso] the date
 * @returns {string} the date, or a dash
 */
function date(iso) {
  return iso ? new Date(iso).toLocaleDateString() : '—';
}

// ── Pages ────────────────────────────────────────────────────────────────────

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
  const choice = (key, label, tip, options) => {
    const select = el(
      'select',
      { 'aria-label': label, tip },
      [['', label], ...options].map(([v, t]) => el('option', { value: v, textContent: t })),
    );
    select.value = seriesFilters[key];
    select.addEventListener('change', () => {
      seriesFilters[key] = select.value;
      draw();
    });
    return select;
  };
  const filters = [
    choice('monitoring', 'Any monitoring', 'Only the series monitored this way', [
      ...MONITOR_OPTIONS,
      ['notSet', 'Not set'],
    ]),
    choice('monitored', 'Monitored or not', 'Only the series monitored, or not', [
      ['yes', 'Monitored'],
      ['no', 'Not monitored'],
    ]),
    choice('upgrades', 'Upgrades or not', 'Only the series that upgrade by themselves, or not', [
      ['yes', 'Upgrade automatically'],
      ['no', 'Upgrade on request'],
    ]),
    choice(
      'profile',
      'Any profile',
      'Only the series with this quality profile',
      profiles.map((p) => [String(p.id), p.name]),
    ),
  ];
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
      (!f.profile || String(s.qualityProfileId) === f.profile)
    );
  };
  const draw = () => {
    const words = filter.value.trim().toLowerCase();
    const shown = series.filter((s) => (!words || s.title.toLowerCase().includes(words)) && keeps(s));
    count.textContent =
      shown.length === series.length ? `${series.length} series` : `${shown.length} of ${series.length} series`;
    grid.replaceChildren(...shown.map(seriesCard));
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
  page.replaceChildren(
    el('div', { className: 'toolbar-rows sticky' }, [
      el('div', { className: 'toolbar' }, [filter, ...filters, showAll, count]),
      el('div', { className: 'toolbar actions' }, [
        el('button', {
          type: 'button',
          textContent: 'Refresh all',
          tip: 'Read every series again from TVmaze (and TMDB): new episodes and dates; only the pictures that changed are downloaded again. Runs in the background',
          onclick: () => refresh(),
        }),
        el('button', {
          type: 'button',
          textContent: 'Force refresh all',
          tip: 'As Refresh all, and every picture kept by Catasonarr is deleted and downloaded again. Runs in the background',
          onclick: () => forceRefreshAll(),
        }),
        // Orch.md decision 160: the folders only, without TVmaze, for files put there by someone else
        button(
          'Rescan all',
          'Read every series’ folder again, without TVmaze: new, changed and missing files. A file found that Catasonarr did not import goes to the history (File found on disk), the audit and an alert. Runs in the background',
          () => command({ name: 'RescanSeries' }, 'Rescan of every series'),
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
}

/** Where the browser keeps the last list of series (orch.md decision 128). */
const SERIES_KEPT = 'catasonarr.series.v2';

/**
 * The fields of a series the page's cards need, so the list kept in the browser stays small.
 *
 * @param {object} s a series, as /api/v3/series answers
 * @returns {object} its id, title, year, network, status, poster, episode counts and what the filters read
 */
function slimSeries(s) {
  const stats = s.statistics || {};
  return {
    id: s.id,
    title: s.title,
    originalTitle: s.originalTitle,
    year: s.year,
    network: s.network,
    status: s.status,
    remotePoster: s.remotePoster,
    statistics: { episodeFileCount: stats.episodeFileCount || 0, episodeCount: stats.episodeCount || 0 },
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
    localStorage.setItem(SERIES_KEPT, JSON.stringify(list));
  } catch {
    // private browsing or full: the page just reads the list each time
  }
}

// ── A series' names, and renames (orch.md decisions 146 and 147) ───────────

/** The names a series can go by: its choice, and how the page says it. */
const NAME_CHOICES = [
  ['original', 'Original'],
  ['portuguese', 'Portuguese (pt-PT)'],
  ['english', 'English'],
  ['tvmaze', 'TVmaze'],
];

/**
 * The name a series goes by, as a list of its names: choosing one keeps it on the series and makes it its title; its
 * folder and files follow only with a rename.
 *
 * @param {object} s the series
 * @returns {HTMLElement} the list
 */
function nameChoice(s) {
  const titles = s.titles || {};
  const options = NAME_CHOICES.map(([key, label]) => [
    key,
    `${label}: ${titles[key] || (s.titles ? 'not known (TVmaze’s is used)' : 'not read yet')}`,
  ]);
  const list = select(options, s.titleChoice || 'tvmaze', {
    tip: 'The name it goes by: its title here and for Sonarr’s clients; its folder and files follow with Rename…',
  });
  list.addEventListener('change', () => saveSeries(s, { titleChoice: list.value }, true));
  return list;
}

/**
 * Asks Catasonarr to read a series' names (a refresh), and waits until they are there.
 *
 * @param {number} id the series
 * @returns {Promise<boolean>} whether they came within half a minute
 */
async function readNames(id) {
  await api('POST', '/api/v3/command', { name: 'RefreshSeries', seriesId: id });
  for (let i = 0; i < 15; i++) {
    await new Promise((r) => setTimeout(r, 2000));
    if ((await api('GET', `/api/v3/series/${id}`)).titles) {
      return true;
    }
  }
  return false;
}

/**
 * A rename's preview for one series or one of its seasons: the name it goes by (the series only), its folder, its
 * files, each chosen or not; Rename runs it in the background. Nothing is renamed without it.
 *
 * @param {object} s the series
 * @param {number} [seasonNumber] only this season's files
 */
async function renameDialog(s, seasonNumber) {
  const season = seasonNumber !== undefined && seasonNumber !== null;
  let choice = null;
  const body = el('div', { className: 'rename' });
  const go = button('Rename', 'Rename what is chosen, in the background', () => {}, 'primary');
  const dialog = modal(
    season ? `Rename ${s.title}, season ${seasonNumber}` : `Rename ${s.title}`,
    [body, el('div', { className: 'browser-actions' }, [button('Cancel', 'Close', () => dialog.close()), go])],
    'rename-dialog',
  );
  const draw = async () => {
    body.replaceChildren(el('p', { className: 'muted', textContent: 'Reading what a rename would change…' }));
    go.disabled = true;
    const query = `seriesIds=${s.id}${season ? `&seasonNumber=${seasonNumber}` : ''}${choice ? `&titleChoice=${choice}` : ''}`;
    let p;
    try {
      [p] = await api('GET', `/api/v1/rename?${query}`);
    } catch (e) {
      body.replaceChildren(el('p', { className: 'error', textContent: e.message }));
      return;
    }
    choice = p.titleChoice;
    const parts = [];
    if (!season) {
      const names = NAME_CHOICES.map(([key, label]) => {
        const name = p.titles ? p.titles[key] : null;
        const radio = el('input', { type: 'radio', name: 'rename-name', value: key, checked: key === choice });
        radio.addEventListener('change', () => {
          choice = key;
          draw();
        });
        return el('label', { className: 'rename-name' }, [
          radio,
          ` ${label}: `,
          el('strong', { textContent: name || '—' }),
          name ? null : el('span', { className: 'muted', textContent: p.titles ? ' not known' : ' not read yet' }),
        ]);
      });
      parts.push(
        el('h3', { className: 'rename-section', textContent: 'Name' }),
        el('div', { className: 'rename-names' }, names),
      );
      if (!p.titles) {
        const read = button(
          'Read its names',
          'Refresh the series from TVmaze and TMDB, to know its names',
          async () => {
            read.disabled = true;
            read.textContent = 'Reading…';
            const found = await readNames(s.id);
            toast(found ? 'Names read' : 'Its names did not come yet; try again in a moment', !found);
            draw();
          },
        );
        parts.push(el('div', { className: 'toolbar' }, [read]));
      }
    }
    if (p.warnings.length) {
      parts.push(
        el(
          'ul',
          { className: 'rename-warnings' },
          p.warnings.map((w) => el('li', { textContent: w })),
        ),
      );
    }
    const folderBox = p.folder ? el('input', { type: 'checkbox', checked: true }) : null;
    if (!season) {
      parts.push(el('h3', { className: 'rename-section', textContent: 'Folder' }));
      parts.push(
        p.folder
          ? el('label', { className: 'rename-move' }, [
              folderBox,
              ' Move it: ',
              el('code', { className: 'rename-old', textContent: p.folder.existingPath }),
              ' → ',
              el('code', { textContent: p.folder.newPath }),
            ])
          : el('p', { className: 'muted', textContent: 'It keeps its name.' }),
      );
    }
    const boxes = p.files.map((f) => ({ f, box: el('input', { type: 'checkbox', checked: true }) }));
    parts.push(el('h3', { className: 'rename-section', textContent: `Files (${p.files.length})` }));
    if (boxes.length) {
      const all = el('input', { type: 'checkbox', checked: true, 'aria-label': 'Choose every file' });
      all.addEventListener('change', () => {
        boxes.forEach((b) => (b.box.checked = all.checked));
        count();
      });
      parts.push(
        el('label', {}, [all, ' Every file']),
        el(
          'div',
          { className: 'rename-files' },
          boxes.map(({ f, box }) =>
            el('label', { className: 'rename-file' }, [
              box,
              el('span', {}, [
                el('code', { className: 'rename-old', textContent: f.existingPath }),
                el('code', { textContent: f.newPath }),
              ]),
            ]),
          ),
        ),
      );
    } else {
      parts.push(el('p', { className: 'muted', textContent: 'Every file already has the name the naming gives.' }));
    }
    const newName = !season && choice !== (s.titleChoice || 'tvmaze');
    const count = () => {
      const files = boxes.filter((b) => b.box.checked).length;
      const folder = folderBox && folderBox.checked;
      go.disabled = !files && !folder && !newName;
      go.textContent = `Rename${files ? ` ${files} file${files === 1 ? '' : 's'}` : ''}${folder ? `${files ? ' and' : ''} the folder` : ''}${!files && !folder && newName ? ': only the name' : ''}`;
    };
    boxes.forEach((b) => b.box.addEventListener('change', count));
    if (folderBox) {
      folderBox.addEventListener('change', count);
    }
    count();
    go.onclick = async () => {
      const files = boxes.filter((b) => b.box.checked).map((b) => b.f.episodeFileId);
      const asked = { name: 'Rename', seriesId: s.id, moveFolder: Boolean(folderBox && folderBox.checked), files };
      if (!season) {
        asked.titleChoice = choice;
      }
      dialog.close();
      await command(asked, `Rename of ${s.title}`);
    };
    body.replaceChildren(...parts);
  };
  await draw();
}

/**
 * The renames of several series: every series the naming (or the name chosen for all) would rename, each with its
 * folder and its files, chosen or not; Rename runs one rename per series chosen. Never by itself.
 *
 * @param {string} [why] what to say first, e.g. that the naming changed
 */
async function renameLibraryDialog(why) {
  let choice = '';
  const body = el('div', { className: 'rename' });
  const go = button('Rename', 'Rename the series chosen, one after the other, in the background', () => {}, 'primary');
  const dialog = modal(
    'Rename series',
    [body, el('div', { className: 'browser-actions' }, [button('Cancel', 'Close', () => dialog.close()), go])],
    'rename-dialog',
  );
  const draw = async () => {
    body.replaceChildren(
      el('p', { className: 'muted', textContent: 'Reading what a rename would change in every series…' }),
    );
    go.disabled = true;
    let previews;
    try {
      previews = await api('GET', `/api/v1/rename?all=true${choice ? `&titleChoice=${choice}` : ''}`);
    } catch (e) {
      body.replaceChildren(el('p', { className: 'error', textContent: e.message }));
      return;
    }
    const names = select([['', 'Each keeps the name it goes by'], ...NAME_CHOICES], choice, {
      tip: 'The name every series chosen goes by after the rename',
    });
    names.addEventListener('change', () => {
      choice = names.value;
      draw();
    });
    const rows = previews.map((p) => {
      const box = el('input', { type: 'checkbox', checked: true });
      const files = p.files.map((f) =>
        el('div', { className: 'rename-file' }, [
          el('code', { className: 'rename-old', textContent: f.existingPath }),
          el('code', { textContent: f.newPath }),
        ]),
      );
      return {
        p,
        box,
        row: el('details', { className: 'rename-series' }, [
          el('summary', {}, [
            box,
            ' ',
            el('strong', { textContent: p.title }),
            el('span', {
              className: 'muted',
              textContent: ` · ${p.folder ? 'folder and ' : ''}${p.files.length} file${p.files.length === 1 ? '' : 's'}${p.warnings.length ? ' · ⚠' : ''}`,
            }),
          ]),
          ...p.warnings.map((w) => el('p', { className: 'muted small', textContent: w })),
          p.folder
            ? el('div', { className: 'rename-file' }, [
                el('code', { className: 'rename-old', textContent: p.folder.existingPath }),
                el('code', { textContent: p.folder.newPath }),
              ])
            : null,
          ...files,
        ]),
      };
    });
    const count = () => {
      const n = rows.filter((r) => r.box.checked).length;
      go.disabled = n === 0;
      go.textContent = `Rename ${n} series`;
    };
    rows.forEach((r) => r.box.addEventListener('change', count));
    const all = el('input', { type: 'checkbox', checked: true, 'aria-label': 'Choose every series' });
    all.addEventListener('change', () => {
      rows.forEach((r) => (r.box.checked = all.checked));
      count();
    });
    count();
    go.onclick = async () => {
      const chosen = rows.filter((r) => r.box.checked).map((r) => r.p);
      dialog.close();
      for (const p of chosen) {
        const asked = {
          name: 'Rename',
          seriesId: p.seriesId,
          moveFolder: Boolean(p.folder),
          files: p.files.map((f) => f.episodeFileId),
        };
        if (choice) {
          asked.titleChoice = choice;
        }
        await api('POST', '/api/v3/command', asked).catch((e) => toast(`${p.title}: ${e.message}`, true));
      }
      toast(`Rename of ${chosen.length} series started; they run one after the other in the background`);
    };
    body.replaceChildren(
      ...(why ? [el('p', { textContent: why })] : []),
      el('p', {
        className: 'muted',
        textContent:
          'Only what you choose is renamed. Sonarr, while it runs on the same folders, loses the files renamed here.',
      }),
      el('div', { className: 'toolbar' }, [
        el('label', {}, ['Name: ', names]),
        el('label', {}, [all, ' Every series']),
      ]),
      previews.length
        ? el(
            'div',
            { className: 'rename-list' },
            rows.map((r) => r.row),
          )
        : el('p', {
            className: 'empty',
            textContent: 'Nothing to rename: every folder and file already has its name.',
          }),
    );
  };
  await draw();
}

/** After the naming changed: offers to show what a rename would change, never renames by itself (decision 147). */
function namingChanged() {
  const dialog = modal('The naming changed', [
    el('p', {
      textContent:
        'Nothing is renamed by itself: the files and folders keep their names until you rename them. See what a rename would change now?',
    }),
    el('div', { className: 'browser-actions' }, [
      button('Not now', 'Close; Series → Rename… shows it later', () => dialog.close()),
      button(
        'See the rename…',
        'Show every series the new naming would rename, and choose',
        () => {
          dialog.close();
          renameLibraryDialog('The naming changed: these series would get new names.');
        },
        'primary',
      ),
    ]),
  ]);
}

/**
 * A series' card: its poster, whether it is on air, whether its episodes are on the NAS, and on hover its details.
 *
 * @param {object} s the series, as slimSeries keeps it
 * @returns {HTMLElement} the card
 */
function seriesCard(s) {
  const stats = s.statistics || {};
  const percent = stats.episodeCount ? (stats.episodeFileCount * 100) / stats.episodeCount : 0;
  const ended = s.status === 'ended';
  // The original name, when the series goes by another (orch.md decision 146)
  const original = s.originalTitle && s.originalTitle !== s.title ? s.originalTitle : '';
  const tip = `${s.title}${original ? ` (original: ${original})` : ''}: its seasons and episodes`;
  return el('a', { className: 'card', href: `#/series/${s.id}`, tip }, [
    seriesPoster(s),
    el('span', { className: `card-status ${ended ? 'ended' : ''}`, textContent: ended ? 'Ended' : 'On air' }),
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

/**
 * A select with options.
 *
 * @param {Array<[string|number, string]>} options value and text of each option
 * @param {string|number} [value] the one chosen
 * @param {object} [props] more properties, e.g. aria-label
 * @returns {HTMLSelectElement} the select
 */
function select(options, value, props = {}) {
  const node = el(
    'select',
    props,
    options.map(([v, t]) => el('option', { value: v, textContent: t })),
  );
  if (value !== undefined) {
    node.value = String(value);
  }
  return node;
}

/**
 * Imports the series already on the NAS, as Sonarr's Library Import (orch.md decision 115): a root folder's folders
 * that are no series yet, each matched in TVmaze by its name and year (or the id in its name), one after another;
 * you check the matches, change what is wrong and import the ones ticked.
 */
async function importPage() {
  const mine = generation;
  const [folders, profiles] = await Promise.all([api('GET', '/api/v3/rootfolder'), profilesDefaultFirst()]);
  if (!folders.length) {
    page.replaceChildren(
      el('div', { className: 'empty' }, [
        el('p', { textContent: 'Add a root folder first, in ' }, [
          el('a', { href: '#/settings', textContent: 'Settings', tip: 'Add a root folder in Settings' }),
        ]),
      ]),
    );
    return;
  }
  const profileOptions = profiles.map((p) => [p.id, p.name]);
  const rootPick = select(
    folders.map((f) => [f.id, `${f.path} · ${(f.unmappedFolders || []).length} to import`]),
    folders[0].id,
    { 'aria-label': 'Root folder', tip: 'The root folder whose folders are listed below' },
  );
  const allMonitor = select(MONITOR_OPTIONS, 'all', {
    'aria-label': 'Monitor, for every row',
    tip: "Changes every row's Monitor at once",
  });
  const allProfile = select(profileOptions, profiles[0] && profiles[0].id, {
    'aria-label': 'Quality profile, for every row',
    tip: "Changes every row's quality profile at once",
  });
  const importButton = el('button', {
    type: 'button',
    className: 'primary',
    textContent: 'Import',
    tip: 'Add the ticked folders as series, with their match, monitor and profile; nothing is searched for',
  });
  const summary = el('span', { className: 'muted' });
  const body = el('tbody');
  let rows = [];

  const count = () => {
    const ready = rows.filter((r) => r.tick.checked && r.match() && !r.done);
    importButton.textContent = `Import ${ready.length}`;
    importButton.disabled = ready.length === 0;
    const found = rows.filter((r) => r.searched).length;
    summary.textContent = `${rows.length} folders · ${found} searched`;
  };

  /**
   * One folder: its match, monitor and profile.
   *
   * @param {{name: string, path: string}} folder a folder that is no series yet
   * @returns {object} the row, with its search
   */
  const row = (folder) => {
    const tick = el('input', {
      type: 'checkbox',
      checked: true,
      'aria-label': `Import ${folder.name}`,
      tip: 'Import this folder; untick to leave it out',
    });
    const choice = el('select', {
      'aria-label': `Series for ${folder.name}`,
      hidden: true,
      tip: 'The series in TVmaze this folder is; pick another if it is wrong, or search again below',
    });
    const again = el('input', {
      type: 'search',
      placeholder: 'Search again',
      size: 18,
      'aria-label': `Search again for ${folder.name}`,
    });
    const thumb = el('div', { className: 'thumb' });
    const state = el('span', { className: 'muted', textContent: 'Waiting…' });
    const monitor = select(MONITOR_OPTIONS, allMonitor.value, {
      'aria-label': `Monitor ${folder.name}`,
      tip: 'Which episodes of this series Catasonarr looks out for',
    });
    const profile = select(profileOptions, allProfile.value, {
      'aria-label': `Quality profile of ${folder.name}`,
      tip: "This series' quality profile",
    });
    const item = {
      folder,
      tick,
      monitor,
      profile,
      results: [],
      searched: false,
      done: false,
      match: () => item.results[Number(choice.value)] || null,
    };
    const show = () => {
      const m = item.match();
      thumb.replaceChildren(
        m && m.remotePoster ? el('img', { src: smaller(m.remotePoster, 'w185'), alt: '', loading: 'lazy' }) : '',
      );
      count();
    };
    item.search = async (term) => {
      item.searching = true;
      state.textContent = 'Searching TVmaze…';
      try {
        item.results = (await api('GET', `/api/v3/series/lookup?term=${encodeURIComponent(term)}`)).filter(
          (s) => !s.id,
        );
        choice.replaceChildren(
          ...item.results.map((s, i) =>
            el('option', { value: i, textContent: `${s.title}${s.year ? ` (${s.year})` : ''} · ${s.network || ''}` }),
          ),
        );
        choice.hidden = item.results.length === 0;
        state.textContent = item.results.length ? '' : 'No match: search again';
        tick.checked = tick.checked && item.results.length > 0;
      } catch (e) {
        state.textContent = e.message;
      }
      item.searched = true;
      item.searching = false;
      show();
    };
    choice.addEventListener('change', show);
    tick.addEventListener('change', count);
    again.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' && again.value.trim()) {
        tick.checked = true;
        item.search(again.value.trim());
      }
    });
    item.state = state;
    item.tr = el('tr', {}, [
      el('td', {}, [tick]),
      el('td', {}, [el('div', { className: 'folder-name', textContent: folder.name })]),
      el('td', {}, [
        el('div', { className: 'match' }, [thumb, el('div', { className: 'match-pick' }, [choice, state, again])]),
      ]),
      el('td', {}, [monitor]),
      el('td', {}, [profile]),
    ]);
    return item;
  };

  let pass = 0;
  /**
   * Reads the root folder's folders that are no series yet, from the NAS. Rows already listed keep their match and
   * choices; folders imported since (or gone) leave; new ones are searched, one after another.
   *
   * @param {boolean} [refresh] whether it is the Refresh button, which says what changed
   */
  const load = async (refresh = false) => {
    pass += 1;
    const mineToo = pass;
    const folder = await api('GET', `/api/v3/rootfolder/${rootPick.value}`);
    const known = new Map(rows.filter((r) => !r.done).map((r) => [r.folder.path, r]));
    const before = rows.length;
    rows = (folder.unmappedFolders || []).map((f) => known.get(f.path) || row(f));
    const added = rows.filter((r) => !known.has(r.folder.path)).length;
    body.replaceChildren(...rows.map((r) => r.tr));
    count();
    if (refresh) {
      const left = before - (rows.length - added);
      toast(`${added} new folder(s), ${left} no longer to import, ${rows.length} to import`);
    }
    for (const r of rows) {
      if (generation !== mine || pass !== mineToo) {
        return; // another page, another root folder or a refresh: that one searches now
      }
      if (!r.searched && !r.searching) {
        await r.search(r.folder.name);
      }
    }
  };

  importButton.addEventListener('click', async () => {
    const ready = rows.filter((r) => r.tick.checked && r.match() && !r.done);
    importButton.disabled = true;
    let imported = 0;
    for (const r of ready) {
      const s = r.match();
      r.state.textContent = 'Importing…';
      try {
        await api('POST', '/api/v3/series', {
          tvdbId: s.tvdbId,
          title: s.title,
          qualityProfileId: Number(r.profile.value),
          path: r.folder.path,
          monitored: r.monitor.value !== 'none',
          seasonFolder: true,
          seriesType: 'standard',
          monitorNewItems: 'all',
          addOptions: {
            monitor: r.monitor.value,
            searchForMissingEpisodes: false,
            searchForCutoffUnmetEpisodes: false,
          },
        });
        r.done = true;
        r.tick.checked = false;
        r.tick.disabled = true;
        r.tr.classList.add('imported');
        r.state.textContent = 'Imported';
        imported += 1;
      } catch (e) {
        r.state.textContent = e.message;
      }
      count();
    }
    toast(`${imported} of ${ready.length} series imported`, imported < ready.length);
  });
  allMonitor.addEventListener('change', () => rows.forEach((r) => (r.monitor.value = allMonitor.value)));
  allProfile.addEventListener('change', () => rows.forEach((r) => (r.profile.value = allProfile.value)));
  rootPick.addEventListener('change', () => {
    rows = [];
    load();
  });
  onChange = (change) => {
    if (
      (change.entity === 'series' && ['added', 'deleted'].includes(change.action)) ||
      change.entity === 'rootfolder'
    ) {
      load();
    }
  };

  page.replaceChildren(
    el('div', { className: 'page-head' }, [
      el('h2', { textContent: 'Import library' }),
      el('p', {
        className: 'muted',
        textContent:
          'The folders of a root folder that are no series yet, matched in TVmaze by name and year. Check the matches, then import.',
      }),
    ]),
    el('div', { className: 'toolbar panel sticky' }, [
      rootPick,
      el('label', { className: 'inline' }, ['Monitor ', allMonitor]),
      el('label', { className: 'inline' }, ['Profile ', allProfile]),
      summary,
      el('button', {
        type: 'button',
        textContent: 'Refresh',
        tip: 'Read the folders on the NAS again: what was imported leaves, new folders come in',
        onclick: () => load(true),
      }),
      importButton,
    ]),
    el('table', { className: 'import' }, [
      el('thead', {}, [
        el('tr', {}, [
          el('th', { textContent: '' }),
          el('th', { textContent: 'Folder' }),
          el('th', { textContent: 'Series' }),
          el('th', { textContent: 'Monitor' }),
          el('th', { textContent: 'Quality profile' }),
        ]),
      ]),
      body,
    ]),
  );
  await load();
}

/**
 * A series with its seasons and episodes.
 *
 * @param {number} id the series
 */
async function detailPage(id) {
  const [s, episodes, profiles, files, queue] = await Promise.all([
    api('GET', `/api/v3/series/${id}`),
    api('GET', `/api/v3/episode?seriesId=${id}`),
    api('GET', '/api/v3/qualityprofile'),
    api('GET', `/api/v3/episodefile?seriesId=${id}`),
    queueByEpisode(`?seriesId=${id}`),
  ]);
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
        ['Original name', f.originalFilePath || ''],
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
 * Changes a series as Sonarr's Edit does (orch.md decision 152): its quality profile, whether new seasons are
 * monitored, its type and season folders. A new profile grades its files again (Wanted → Cutoff unmet); nothing is
 * searched for. The folder and tags are not changed here.
 *
 * @param {object} s the series
 */
async function editSeriesDialog(s) {
  let profiles;
  try {
    profiles = await profilesDefaultFirst();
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
      dialog.close();
      toast(
        change.qualityProfileId === s.qualityProfileId
          ? `${s.title} saved`
          : `${s.title} saved: its files are graded again on the new profile`,
      );
      route();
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

/**
 * What a folder holds, from Catasonarr's folder browser (Sonarr's /api/v3/filesystem, orch.md decision 114).
 *
 * @param {string} path the folder, ending with /; or what is typed, whose folder is the text up to its last /
 * @returns {Promise<{parent: string, directories: Array<{name: string, path: string}>}>} the folder's contents
 */
function folderContents(path) {
  return api('GET', `/api/v3/filesystem?${new URLSearchParams({ path })}`);
}

/**
 * Suggests, as it is typed, the folders below what a path field holds.
 *
 * @param {HTMLInputElement} input the field, with an id
 * @returns {HTMLDataListElement} the suggestions, to put in the page next to the field
 */
function suggestFolders(input) {
  const list = el('datalist', { id: `${input.id}-suggestions` });
  input.setAttribute('list', list.id);
  let timer;
  input.addEventListener('input', () => {
    clearTimeout(timer);
    timer = setTimeout(async () => {
      try {
        const contents = await folderContents(input.value);
        list.replaceChildren(...contents.directories.map((d) => el('option', { value: d.path })));
      } catch {
        list.replaceChildren();
      }
    }, 250);
  });
  return list;
}

/**
 * Opens the folder browser at what the field holds (or /); Select puts the chosen folder in the field.
 *
 * @param {HTMLInputElement} input the path field
 */
function browseFolders(input) {
  const where = el('p', { className: 'browser-path' });
  const list = el('ul', { className: 'browser-list' });
  const dialog = el('dialog', { className: 'browser', 'aria-label': 'Choose a folder' });
  let folder = '/';
  const show = async (path) => {
    try {
      const contents = await folderContents(path);
      folder = path;
      where.textContent = folder;
      const up = contents.parent
        ? [
            el('li', {}, [
              el('button', {
                type: 'button',
                textContent: '..',
                tip: 'Up to the folder above',
                onclick: () => show(contents.parent),
              }),
            ]),
          ]
        : [];
      const down = contents.directories.map((d) =>
        el('li', {}, [
          el('button', { type: 'button', textContent: d.name, tip: `Open ${d.path}`, onclick: () => show(d.path) }),
        ]),
      );
      const none = down.length ? [] : [el('li', { className: 'muted', textContent: 'No folders here.' })];
      list.replaceChildren(...up, ...down, ...none);
    } catch (e) {
      toast(e.message, true);
    }
  };
  const select = () => {
    input.value = folder.length > 1 ? folder.replace(/\/$/, '') : folder;
    dialog.close();
  };
  dialog.append(
    el('h2', { textContent: 'Choose a folder' }),
    where,
    list,
    el('div', { className: 'browser-actions' }, [
      el('button', {
        type: 'button',
        textContent: 'Cancel',
        tip: 'Close without choosing',
        onclick: () => dialog.close(),
      }),
      el('button', {
        type: 'button',
        className: 'primary',
        textContent: 'Select',
        tip: 'Put the folder shown at the top in the field',
        onclick: select,
      }),
    ]),
  );
  dialog.addEventListener('close', () => dialog.remove());
  document.body.append(dialog);
  dialog.showModal();
  const typed = input.value.trim();
  show(typed ? `${typed.replace(/\/+$/, '')}/` : '/');
}

/**
 * One connection with its health check (orch.md decision 119): what it is, and UP or DOWN as the server answers.
 *
 * @param {string} title e.g. MongoDB
 * @param {Array<[string, string|undefined]>} rows label and value; empty values are left out
 * @param {string} health the health check's address
 * @returns {HTMLElement} the card, checked once drawn
 */
function connectionCard(title, rows, health) {
  const status = el('span', { className: 'status', textContent: 'Checking…' });
  const check = async () => {
    status.className = 'status';
    status.textContent = 'Checking…';
    try {
      const h = await api('GET', health);
      const up = h.status === 'UP';
      status.className = `status ${up ? 'up' : 'down'}`;
      status.textContent = up
        ? `UP · ${h.latencyMs} ms${h.version ? ` · v${h.version}` : ''}`
        : `DOWN · ${h.error || 'no answer'}`;
    } catch (e) {
      status.className = 'status down';
      status.textContent = `DOWN · ${e.message}`;
    }
  };
  const card = el('div', { className: 'connection' }, [
    el('div', { className: 'connection-head' }, [
      el('h3', { textContent: title }),
      status,
      el('button', {
        type: 'button',
        textContent: 'Check',
        tip: `Check the connection to ${title} again`,
        onclick: check,
      }),
    ]),
    el(
      'dl',
      {},
      rows
        .filter(([, v]) => v !== undefined && v !== null && v !== '')
        .flatMap(([k, v]) => [el('dt', { textContent: k }), el('dd', { textContent: String(v) })]),
    ),
  ]);
  check();
  return card;
}

/** What the API key shows while hidden: as many dots as a Sonarr key has characters. */
const HIDDEN_KEY = '•'.repeat(32);

/**
 * The API key of the API v3 (orch.md decision 123), hidden until Show; Copy puts it on the clipboard without
 * showing it. It is read from Catasonarr only when asked, behind the Dex session.
 *
 * @returns {HTMLElement} the section
 */
function apiKeySection() {
  const value = el('code', { className: 'api-key', textContent: HIDDEN_KEY });
  let shown = false;
  const read = async () => {
    const answer = await api('GET', '/api/v1/apikey');
    if (!answer.apiKey) {
      throw new Error('There is no API key (profile no-auth)');
    }
    return answer.apiKey;
  };
  const show = el('button', {
    type: 'button',
    textContent: 'Show',
    tip: 'Show the API key on the screen; Hide covers it again',
    onclick: async () => {
      if (shown) {
        value.textContent = HIDDEN_KEY;
        show.textContent = 'Show';
        shown = false;
        return;
      }
      try {
        value.textContent = await read();
        show.textContent = 'Hide';
        shown = true;
      } catch (e) {
        toast(e.message, true);
      }
    },
  });
  const copy = button('Copy', 'Copy the API key to the clipboard, without showing it', () => {
    // Safari lets a page write to the clipboard only during the click itself, not after an await: the item is
    // written at once, and its text follows when Catasonarr answers (orch.md decision 123)
    const written =
      typeof ClipboardItem === 'function' && navigator.clipboard.write
        ? navigator.clipboard.write([
            new ClipboardItem({ 'text/plain': read().then((key) => new Blob([key], { type: 'text/plain' })) }),
          ])
        : read().then((key) => navigator.clipboard.writeText(key));
    written.then(
      () => toast('API key copied'),
      (e) => toast(e.message, true),
    );
  });
  return el('section', {}, [
    el('h2', { textContent: 'API key' }),
    el('p', {
      className: 'muted',
      textContent:
        'The key of the API v3, the same as the Sonarr Catasonarr replaces: Prowlarr, Bazarr, Seerr and Homarr send it. It is in the Secret catasonarr-api-key (catasonarr-secret.sh api-key).',
    }),
    el('div', { className: 'toolbar' }, [value, show, copy]),
  ]);
}

/**
 * Catasonarr's version and build: General → About (orch.md decision 150); the side bar shows them too, except on
 * a phone, where it is a bar of icons (decision 127).
 *
 * @returns {HTMLElement} the section
 */
function aboutSection() {
  return el('section', {}, [
    el('h2', { textContent: 'About' }),
    el('p', { className: 'muted', textContent: versionText() }),
  ]);
}

/**
 * Pulsar's addresses and MongoDB's connection (without its password), each with a health check.
 *
 * @param {object} c the connections, from /api/v1/connections
 * @returns {HTMLElement} the section
 */
function connectionsSection(c) {
  const m = c.mongodb || {};
  const yes = (b) => (b ? 'yes' : 'no');
  return el('section', {}, [
    el('h2', { textContent: 'Connections' }),
    el('p', {
      className: 'muted',
      textContent:
        'Where Catasonarr connects, inside the cluster, and the same from outside it (IntelliJ, Compass) through ' +
        "meloes' NodePorts. They change in its ConfigMap and in the Secret catacumbas69-apps-mongodb.",
    }),
    el('div', { className: 'connections' }, [
      connectionCard(
        'Pulsar',
        [
          ['Admin API', c.pulsar.serviceUrl],
          ['Broker', c.pulsar.brokerUrl],
          ['Listener', c.pulsar.listenerName],
          ['Admin API, from outside', c.pulsar.outsideServiceUrl],
          ['Broker, from outside', c.pulsar.outsideBrokerUrl && `${c.pulsar.outsideBrokerUrl} (listener external)`],
        ],
        '/api/v1/connections/pulsar/health',
      ),
      connectionCard(
        'MongoDB',
        [
          ['Connection', m.uri],
          ['Hosts', (m.hosts || []).join(', ')],
          ['Database', m.database],
          ['User', m.username],
          ['Auth database', m.authSource],
          ['Replica set', m.replicaSet],
          ['TLS', yes(m.tls)],
          ['Direct connection', m.directConnection === undefined ? undefined : yes(m.directConnection)],
          ['From outside', m.outsideUri],
        ],
        '/api/v1/connections/mongodb/health',
      ),
    ]),
  ]);
}

/**
 * The settings: General, Indexers, Download clients, Profiles, Media management and Plex. Each but Plex has sub-tabs,
 * which stay under the top bar with the section's buttons while the page scrolls (orch.md decision 150).
 *
 * @param {string} [section] which one: general, indexers, clients, profiles, media or plex
 */
async function settingsPage(section = 'general') {
  const tabs = tabBar(SETTINGS_TABS, section);
  if (section === 'indexers') {
    await indexersSettings(tabs);
  } else if (section === 'clients') {
    await clientsSettings(tabs, lastSubTab('clients', CLIENT_SUBTABS));
  } else if (section === 'profiles') {
    await profilesSettings(tabs, lastSubTab('profiles', PROFILE_SUBTABS));
  } else if (section === 'media') {
    await mediaSettings(tabs, lastSubTab('media', MEDIA_SUBTABS));
  } else if (section === 'plex') {
    await plexSettings(tabs);
  } else {
    await generalSettings(tabs, lastSubTab('general', GENERAL_SUBTABS));
  }
}

/** General's sub-tabs (orch.md decision 150): key, label and what it holds. */
const GENERAL_SUBTABS = [
  ['connections', 'Connections', 'Where Catasonarr connects: Pulsar and MongoDB, each with its check'],
  ['apikey', 'API key', 'The key Prowlarr, Bazarr, Seerr and Homarr send'],
  ['about', 'About', 'Catasonarr’s version and build'],
  ['rootfolders', 'Root folders', 'The folders the series live in'],
  ['tags', 'Tags', 'The tags series, profiles and clients share'],
];

/**
 * General: connections, the API key, about, root folders and tags, one sub-tab at a time (orch.md decision 150).
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {string} sub the sub-tab shown
 */
async function generalSettings(tabs, sub) {
  const open = (key) => {
    keepSubTab('general', key);
    generalSettings(tabs, key);
  };
  const subTabs = subTabBar(GENERAL_SUBTABS, sub, open, 'General');
  const notLoaded = (e) => el('p', { className: 'empty', textContent: `Not loaded: ${e.message}` });
  onChange = null;
  if (sub === 'connections') {
    settingsView(tabs, subTabs, connectionsSection(await api('GET', '/api/v1/connections')), null);
    return;
  }
  if (sub === 'apikey') {
    settingsView(tabs, subTabs, apiKeySection(), null);
    return;
  }
  if (sub === 'about') {
    settingsView(tabs, subTabs, aboutSection(), null);
    return;
  }
  if (sub === 'tags') {
    let body;
    try {
      const tags = await api('GET', '/api/v3/tag');
      body = el('section', {}, [
        el('h2', { textContent: 'Tags' }),
        tags.length
          ? el(
              'ul',
              {},
              tags.map((t) => el('li', { textContent: t.label })),
            )
          : el('p', { className: 'muted', textContent: 'No tags.' }),
      ]);
    } catch (e) {
      body = notLoaded(e); // MongoDB down, most likely: Connections still shows its checks
    }
    settingsView(tabs, subTabs, body, null);
    onChange = (change) => {
      if (change.entity === 'tag') {
        redraw(() => generalSettings(tabs, sub));
      }
    };
    return;
  }
  let folders;
  try {
    folders = await api('GET', '/api/v3/rootfolder');
  } catch (e) {
    settingsView(tabs, subTabs, notLoaded(e), null);
    return;
  }
  const path = el('input', {
    id: 'root-folder-path',
    placeholder: '/data/Series',
    size: 30,
    autocomplete: 'off',
    'aria-label': 'Root folder path',
  });
  const addFolder = async () => {
    try {
      await api('POST', '/api/v3/rootfolder', { path: path.value.trim() });
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const deleteFolder = async (f) => {
    if (!window.confirm(`Remove the root folder ${f.path}? Its series and files stay.`)) {
      return;
    }
    try {
      await api('DELETE', `/api/v3/rootfolder/${f.id}`);
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const actions = el('div', { className: 'toolbar' }, [
    path,
    suggestFolders(path),
    el('button', {
      type: 'button',
      textContent: 'Browse…',
      tip: "Choose the folder in Catasonarr's file system",
      onclick: () => browseFolders(path),
    }),
    el('button', {
      type: 'button',
      textContent: 'Add root folder',
      tip: 'Add the path in the field as a root folder',
      onclick: addFolder,
    }),
  ]);
  const body = el('section', {}, [
    el('h2', { textContent: 'Root folders' }),
    el('p', {
      className: 'muted',
      textContent: 'Paths inside Catasonarr: the NAS is mounted as Sonarr mounts it, /data (Media) and /downloads.',
    }),
    folders.length
      ? el('table', {}, [
          el(
            'tbody',
            {},
            folders.map((f) =>
              el('tr', {}, [
                el('td', { textContent: f.path }),
                el('td', {
                  className: f.accessible ? '' : 'muted',
                  textContent: f.accessible ? `${size(f.freeSpace)} free` : 'not accessible',
                }),
                el('td', { textContent: `${(f.unmappedFolders || []).length} unmapped folders` }),
                el('td', {}, [
                  el('button', {
                    type: 'button',
                    className: 'danger',
                    textContent: 'Remove',
                    tip: 'Stop using this root folder; its series and files stay. Asks first',
                    onclick: () => deleteFolder(f),
                  }),
                ]),
              ]),
            ),
          ),
        ])
      : el('p', { className: 'empty', textContent: 'No root folders yet: add one above.' }),
  ]);
  settingsView(tabs, subTabs, body, actions);
  onChange = (change) => {
    const editing =
      document.activeElement === path || path.value.trim() !== '' || document.querySelector('dialog[open]');
    if (!editing && ['rootfolder', 'series', 'import'].includes(change.entity)) {
      redraw(() => generalSettings(tabs, sub));
    }
  };
}

// ── Downloads: helpers (orch.md decision 122) ────────────────────────────────

/**
 * A button with its tooltip.
 *
 * @param {string} text what it says
 * @param {string} tip what it does
 * @param {() => void} onclick what happens on a click
 * @param {string} [className] e.g. primary or danger
 * @returns {HTMLElement} the button
 */
function button(text, tip, onclick, className = '') {
  return el('button', { type: 'button', textContent: text, tip, onclick, className });
}

/**
 * A label and its field, for a form's grid.
 *
 * @param {string} label the label
 * @param {HTMLElement} control the field
 * @returns {Array<HTMLElement>} the label and the field
 */
function formRow(label, control) {
  if (!control.id) {
    control.id = `f-${Math.random().toString(36).slice(2, 9)}`;
  }
  return [el('label', { htmlFor: control.id, textContent: label }), control];
}

/**
 * A text field.
 *
 * @param {string|number} value its value
 * @param {string} tip what it is for
 * @param {object} [props] more properties, e.g. type or placeholder
 * @returns {HTMLInputElement} the field
 */
function textField(value, tip, props = {}) {
  return el('input', { value: value == null ? '' : value, tip, size: 40, autocomplete: 'off', ...props });
}

/**
 * A tick box.
 *
 * @param {boolean} checked whether it is ticked
 * @param {string} tip what it does
 * @returns {HTMLInputElement} the box
 */
function tickBox(checked, tip) {
  return el('input', { type: 'checkbox', checked: Boolean(checked), tip });
}

/**
 * The name of a quality profile's cutoff: its quality's, or its group's (orch.md decision 150).
 *
 * @param {object} p the profile
 * @returns {string} e.g. WEBDL-1080p, or WEB 1080p for a group
 */
function cutoffName(p) {
  for (const i of p.items || []) {
    if ((i.quality && i.quality.id === p.cutoff) || (!i.quality && i.id === p.cutoff)) {
      return i.quality ? i.quality.name : i.name;
    }
    const inGroup = (i.items || []).find((q) => q.quality && q.quality.id === p.cutoff);
    if (inGroup) {
      return inGroup.quality.name;
    }
  }
  return String(p.cutoff);
}

/**
 * A quality profile with its cutoff, as the series page shows it (orch.md decision 150).
 *
 * @param {object} p the profile
 * @returns {string} e.g. HD-1080p · until WEBDL-1080p, or HD-1080p · no upgrades
 */
function profileSummary(p) {
  return p.upgradeAllowed ? `${p.name} · until ${cutoffName(p)}` : `${p.name} · no upgrades`;
}

// ── Scores (orch.md decision 151) ────────────────────────────────────────────

/**
 * A score with its sign, as Sonarr shows it.
 *
 * @param {number} n the score
 * @returns {string} e.g. +50, 0 or −100
 */
function signed(n) {
  if (n > 0) {
    return `+${n}`;
  }
  return n < 0 ? `−${Math.abs(n)}` : '0';
}

/**
 * A score's look: above 0, 0, or below.
 *
 * @param {number} n the score
 * @returns {string} the class
 */
function scoreClass(n) {
  if (n > 0) {
    return 'on';
  }
  return n < 0 ? 'off' : '';
}

/**
 * The points a profile gives each custom format, those that are not 0.
 *
 * @param {object} [profile] the profile
 * @returns {Map<number, {name: string, score: number}>} by format id
 */
function formatPoints(profile) {
  return new Map(
    ((profile && profile.formatItems) || [])
      .filter((f) => f.score !== 0)
      .map((f) => [f.format, { name: f.name, score: f.score }]),
  );
}

/**
 * How a file's score comes about: each of its custom formats with its points in the series' profile.
 *
 * @param {object} f Sonarr's episode file
 * @param {object} [profile] the series' profile
 * @returns {string} the tooltip
 */
function fileScoreTip(f, profile) {
  const points = formatPoints(profile);
  const formats = f.customFormats || [];
  if (!formats.length) {
    return 'No custom format matches this file: its score is 0.';
  }
  const lines = formats.map((c) => `${c.name}: ${signed((points.get(c.id) || { score: 0 }).score)}`);
  return `Score ${signed(f.customFormatScore || 0)}: the points of its custom formats in ${
    profile ? profile.name : 'its profile'
  }\n${lines.join('\n')}`;
}

/**
 * What a file's score is made of (orch.md decision 152): its quality against the profile's cutoff, its score
 * against the score the profile aims for, the custom formats it has with their points and the conditions that
 * matched, the ones with points it lacks and why, and the most in theory.
 *
 * @param {number} id the file
 * @param {string} what the episode, for the title
 */
async function fileScoreDialog(id, what) {
  let sc;
  let formats;
  try {
    [sc, formats] = await Promise.all([
      api('GET', `/api/v1/episodefile/${id}/score`),
      api('GET', '/api/v3/customformat'),
    ]);
  } catch (e) {
    toast(e.message, true);
    return;
  }
  const byId = new Map(formats.map((f) => [f.id, f]));
  const mark = (ok) => el('span', { className: ok ? 'check yes' : 'check no', textContent: ok ? '✓' : '✗' });
  const conditions = (part) => {
    const specs = (byId.get(part.id) || { specifications: [] }).specifications;
    return el(
      'ul',
      { className: 'score-conditions' },
      part.conditions.map((c, i) =>
        el('li', {}, [
          mark(c.satisfied),
          ' ',
          el('span', { textContent: c.name }),
          el('span', { className: 'muted', textContent: specs[i] ? ` — ${conditionText(specs[i])}` : '' }),
        ]),
      ),
    );
  };
  const row = (part) =>
    el('tr', {}, [
      el('td', { className: 'part mark-cell' }, [mark(part.matched)]),
      el('td', { className: 'part' }, [el('div', { textContent: part.name }), conditions(part)]),
      el('td', { className: `part points ${scoreClass(part.points)}`, textContent: signed(part.points) }),
    ]);
  const table = (rows, empty) =>
    rows.length
      ? el('table', { className: 'score-parts' }, [el('tbody', {}, rows.map(row))])
      : el('p', { className: 'muted small', textContent: empty });
  const have = sc.formats.filter((p) => p.matched);
  const lack = sc.formats.filter((p) => !p.matched && p.points > 0).sort((a, b) => b.points - a.points);
  const avoided = sc.formats.filter((p) => !p.matched && p.points < 0);
  const line = (label, ok, text, tip) =>
    el('div', { className: 'score-line', tip }, [mark(ok), ' ', el('strong', { textContent: `${label}: ` }), text]);
  const dialog = modal(
    `Score of ${what}`,
    [
      el('p', { className: 'muted small', textContent: `${sc.relativePath} · profile ${sc.profileName}` }),
      line(
        'Quality',
        sc.qualityMet,
        `${sc.quality}${sc.qualityAllowed ? '' : ' (not allowed in the profile)'} · cutoff ${sc.cutoff}`,
        sc.upgradeAllowed
          ? 'With upgrades, the file is replaced until its quality reaches the cutoff'
          : 'Without upgrades: the cutoff is the worst quality the profile allows',
      ),
      line(
        'Score',
        sc.scoreMet,
        `${signed(sc.score)} of ${signed(sc.untilScore)} aimed for${sc.missingPoints ? ` · ${sc.missingPoints} points short` : ''} · ${signed(sc.maxScore)} at most in theory`,
        `Aimed for: ${sc.upgradeAllowed ? 'the profile’s Upgrade until score' : 'the profile’s minimum score'}. At most: every custom format with points above 0, though not all can come together (e.g. WEB and Bluray)`,
      ),
      el('p', {
        className: sc.cutoffMet ? 'score-verdict met' : 'score-verdict',
        textContent: sc.cutoffMet
          ? 'Cutoff met: no release replaces it unless asked.'
          : sc.upgradable
            ? 'Below the cutoff: a better release replaces it (Wanted → Cutoff unmet).'
            : 'Below the cutoff, but the profile allows no upgrades.',
      }),
      el('h3', { textContent: `Its custom formats (${signed(sc.score)})` }),
      table(have, 'None: no custom format matches this file.'),
      el('h3', { textContent: 'With points, not matched' }),
      table(lack, 'None: every custom format with points above 0 is here, or the profile has none.'),
      avoided.length
        ? el('details', {}, [
            el('summary', { textContent: `Penalties avoided (${avoided.length})` }),
            table(avoided, ''),
          ])
        : null,
      el('p', {
        className: 'muted small',
        textContent: `Release titles are checked against: ${sc.checkedName}${sc.releaseGroup ? ` · group ${sc.releaseGroup}` : ''}`,
      }),
      el('div', { className: 'browser-actions' }, [button('Close', 'Close', () => dialog.close(), 'primary')]),
    ],
    'quality-profile',
  );
}

/**
 * A series' files summed up as Catasonarr's /api/v1/series/scores does: the lowest and the average score, the files
 * by score and by quality, and how many are below the cutoff.
 *
 * @param {object} s the series
 * @param {Array<object>} files its files
 * @returns {object} the summary
 */
function fileSummary(s, files) {
  const byScore = new Map();
  const byQuality = new Map();
  let total = 0;
  files.forEach((f) => {
    const score = f.customFormatScore || 0;
    byScore.set(score, (byScore.get(score) || 0) + 1);
    const name = qualityName(f.quality);
    byQuality.set(name, (byQuality.get(name) || 0) + 1);
    total += score;
  });
  const scores = [...byScore].sort((a, b) => b[0] - a[0]).map(([score, n]) => ({ score, files: n }));
  return {
    seriesId: s.id,
    title: s.title,
    qualityProfileId: s.qualityProfileId,
    files: files.length,
    minScore: scores.length ? scores[scores.length - 1].score : null,
    averageScore: files.length ? Math.round((total * 10) / files.length) / 10 : null,
    cutoffUnmet: files.filter((f) => f.qualityCutoffNotMet).length,
    scores,
    qualities: [...byQuality].sort((a, b) => b[1] - a[1]).map(([name, n]) => ({ name, files: n })),
  };
}

/**
 * How a series' score comes about: its lowest and average file score, its files by score, and the points its
 * profile gives each custom format.
 *
 * @param {object} sum the series' summary (fileSummary, or /api/v1/series/scores)
 * @param {object} [profile] its profile
 * @returns {string} the tooltip
 */
function seriesScoreTip(sum, profile) {
  if (!sum.files) {
    return 'No files yet: no score.';
  }
  const plural = (n) => (n === 1 ? '1 file' : `${n} files`);
  const points = [...formatPoints(profile).values()];
  return [
    `Lowest ${signed(sum.minScore)}, average ${signed(sum.averageScore)} over ${plural(sum.files)}.`,
    sum.scores.map((x) => `${signed(x.score)}: ${plural(x.files)}`).join(' · '),
    profile && points.length
      ? `A file's score is the sum of the points its custom formats have in ${profile.name}: ${points
          .map((x) => `${x.name} ${signed(x.score)}`)
          .join(', ')}.`
      : `${profile ? profile.name : 'Its profile'} gives no custom format any points, so every score is 0.`,
  ].join('\n');
}

/**
 * A series' score: lowest and average, with how it comes about in its tooltip.
 *
 * @param {object} sum the series' summary
 * @param {object} [profile] its profile
 * @returns {HTMLElement} the badge
 */
function seriesScoreBadge(sum, profile) {
  if (!sum.files) {
    return el('span', { className: 'muted', textContent: 'no files', title: seriesScoreTip(sum, profile) });
  }
  return el('span', {
    className: `badge score ${scoreClass(sum.minScore)}`,
    textContent: `${signed(sum.minScore)} · avg ${signed(sum.averageScore)}`,
    title: seriesScoreTip(sum, profile),
  });
}

/**
 * A series' files by quality: e.g. WEBDL-1080p ×10, HDTV-720p ×2.
 *
 * @param {object} sum the series' summary
 * @returns {Array<HTMLElement>} one badge per quality
 */
function qualityBadges(sum) {
  return sum.qualities.map((q) =>
    el('span', {
      className: 'badge',
      textContent: `${q.name} ×${q.files}`,
      title: `${q.files === 1 ? '1 file' : `${q.files} files`} in ${q.name}`,
    }),
  );
}

/**
 * What a series has on disk, on its page: its score and its files by quality, and how many are below the cutoff.
 *
 * @param {object} sum the series' summary
 * @param {object} [profile] its profile
 * @returns {HTMLElement} the line
 */
function onDisk(sum, profile) {
  return el('div', { className: 'on-disk' }, [
    'On disk: ',
    seriesScoreBadge(sum, profile),
    ' ',
    ...qualityBadges(sum),
    sum.cutoffUnmet
      ? el('span', {
          className: 'muted',
          textContent: ` ${sum.cutoffUnmet} below the cutoff`,
          title: 'Files Wanted → Cutoff unmet lists: below the quality or the score the profile upgrades to',
        })
      : null,
  ]);
}

/**
 * A quality's name.
 *
 * @param {object} [q] Sonarr's quality ({quality, revision})
 * @returns {string} e.g. WEBDL-1080p, or WEBDL-1080p v2
 */
function qualityName(q) {
  if (!q || !q.quality) {
    return '—';
  }
  const v = q.revision && q.revision.version > 1 ? ` v${q.revision.version}` : '';
  return `${q.quality.name}${v}`;
}

/**
 * An episode's number.
 *
 * @param {object} [e] the episode
 * @returns {string} e.g. S01E02
 */
function episodeCode(e) {
  if (!e) {
    return '';
  }
  const two = (n) => String(n).padStart(2, '0');
  return `S${two(e.seasonNumber)}E${two(e.episodeNumber)}`;
}

/**
 * Bytes as MB, GB or TB.
 *
 * @param {number} bytes the bytes
 * @returns {string} e.g. 850 MB
 */
function bytes(bytes) {
  if (bytes == null) {
    return '?';
  }
  return bytes < 1024 ** 3 ? `${Math.round(bytes / 1024 ** 2)} MB` : size(bytes);
}

/**
 * A date and time in the user's format.
 *
 * @param {string} [iso] the time
 * @returns {string} the time, or a dash
 */
function dateTime(iso) {
  return iso ? new Date(iso).toLocaleString() : '—';
}

/**
 * Tabs that are links to pages.
 *
 * @param {Array<[string, string, string, string]>} tabs key, label, address and tooltip of each
 * @param {string} current the key shown
 * @returns {HTMLElement} the tabs
 */
function tabBar(tabs, current) {
  return el(
    'nav',
    { className: 'tabs', 'aria-label': 'Sections' },
    tabs.map(([key, label, href, tip]) =>
      el('a', { href, textContent: label, tip, className: key === current ? 'tab active' : 'tab' }),
    ),
  );
}

/**
 * Runs a command and tells the user.
 *
 * @param {object} body the command, e.g. {name: 'EpisodeSearch', episodeIds: [1]}
 * @param {string} what what it does, for the message
 */
async function command(body, what) {
  try {
    await api('POST', '/api/v3/command', body);
    toast(`${what} started; it runs in the background`);
  } catch (e) {
    toast(e.message, true);
  }
}

/**
 * A modal dialog, removed when closed.
 *
 * @param {string} title its title
 * @param {Array<Node>} content what is inside
 * @param {string} [className] more classes, e.g. wide
 * @returns {HTMLDialogElement} the dialog, shown
 */
function modal(title, content, className = '') {
  const dialog = el('dialog', { className: `browser ${className}`, 'aria-label': title }, [
    el('h2', { textContent: title }),
    ...content,
  ]);
  dialog.addEventListener('close', () => dialog.remove());
  document.body.append(dialog);
  dialog.showModal();
  return dialog;
}

// ── Activity: queue, history, blocklist (orch.md decision 122) ──────────────

/** The history page shown, kept when the page is drawn again. */
let historyPageNumber = 1;

/** The history's event filter. */
let historyEvent = '';

/** Sonarr's history events, by its numbers. */
const HISTORY_EVENTS = [
  ['', 'All events'],
  ['1', 'Grabbed'],
  ['2', 'Found on disk'],
  ['3', 'Imported'],
  ['4', 'Download failed'],
  ['5', 'File deleted'],
];

/** Where the browser keeps the order of each activity list (orch.md decision 139). */
const ACTIVITY_KEPT = 'catasonarr.activity.v1';

/** Each quality's weight, as Sonarr's defaults, by its id: the quality columns sort by it. */
const QUALITY_WEIGHTS = {
  0: 1,
  1: 2,
  12: 3,
  8: 3,
  2: 4,
  13: 5,
  22: 6,
  4: 7,
  9: 8,
  10: 9,
  14: 10,
  5: 10,
  6: 11,
  15: 12,
  3: 12,
  7: 13,
  20: 14,
  16: 15,
  17: 16,
  18: 16,
  19: 17,
  21: 18,
};

/**
 * What a quality sorts by: its weight, then its revision.
 *
 * @param {object} [q] Sonarr's quality ({quality, revision})
 * @returns {Array<number>} the weight and the version
 */
function qualityOrder(q) {
  return [q && q.quality ? QUALITY_WEIGHTS[q.quality.id] || 0 : -1, q && q.revision ? q.revision.version : 0];
}

/**
 * An activity list's order, as last chosen.
 *
 * @param {string} list queue, history or blocklist
 * @param {{sort: string|null, desc: boolean}} start the order at first
 * @returns {{sort: string|null, desc: boolean}} the order
 */
function activityOrder(list, start) {
  try {
    return { ...start, ...(JSON.parse(localStorage.getItem(ACTIVITY_KEPT)) || {})[list] };
  } catch {
    return { ...start };
  }
}

/**
 * Keeps an activity list's order; nothing happens when the browser refuses.
 *
 * @param {string} list queue, history or blocklist
 * @param {{sort: string|null, desc: boolean}} order the order
 */
function keepActivityOrder(list, order) {
  try {
    const all = JSON.parse(localStorage.getItem(ACTIVITY_KEPT)) || {};
    all[list] = { sort: order.sort, desc: order.desc };
    localStorage.setItem(ACTIVITY_KEPT, JSON.stringify(all));
  } catch {
    // private browsing: the order lasts until the page is closed
  }
}

/**
 * Compares two values to sort by: numbers, text (as a person reads it), or lists of them, one after the other.
 *
 * @param {*} a one
 * @param {*} b the other
 * @returns {number} below, at or above zero
 */
function compareValues(a, b) {
  if (Array.isArray(a)) {
    for (let i = 0; i < a.length; i++) {
      const c = compareValues(a[i], b[i]);
      if (c) {
        return c;
      }
    }
    return 0;
  }
  if (typeof a === 'string' || typeof b === 'string') {
    return String(a ?? '').localeCompare(String(b ?? ''), undefined, { numeric: true, sensitivity: 'base' });
  }
  return (a ?? 0) - (b ?? 0);
}

/**
 * The records in an order, without changing the list given; the list as it came when there is no order.
 *
 * @param {Array<object>} records the records
 * @param {Object<string, function(object): *>} by what each column sorts by
 * @param {{sort: string|null, desc: boolean}} order the order
 * @returns {Array<object>} the records sorted
 */
function sortedRecords(records, by, order) {
  const key = by[order.sort];
  if (!key) {
    return records;
  }
  return [...records].sort((a, b) => (order.desc ? -1 : 1) * compareValues(key(a), key(b)));
}

/**
 * Headings that sort (orch.md decision 139): a click sorts by the column, again reverses it; the order is kept.
 *
 * @param {Array<Array>} columns each column's key (or null when it does not sort), heading and whether it starts
 *     with the highest (dates, sizes) rather than A to Z
 * @param {{sort: string|null, desc: boolean}} order the order, changed by the clicks
 * @param {string} list queue, history or blocklist, where the order is kept
 * @param {function(): void} sorted called after a click
 * @returns {HTMLElement} the headings' row
 */
function sortingHeadings(columns, order, list, sorted) {
  return el(
    'tr',
    {},
    columns.map(([key, label, highestFirst]) => {
      if (!key) {
        return el('th', { scope: 'col', textContent: label });
      }
      const on = key === order.sort;
      const th = el('th', {
        scope: 'col',
        className: 'sortable',
        textContent: label,
        tip: `Sort by ${label.toLowerCase()}; again to reverse`,
        dataset: { sort: on ? (order.desc ? 'desc' : 'asc') : '' },
      });
      th.setAttribute('aria-sort', on ? (order.desc ? 'descending' : 'ascending') : 'none');
      th.addEventListener('click', () => {
        order.desc = on ? !order.desc : Boolean(highestFirst);
        order.sort = key;
        keepActivityOrder(list, order);
        sorted();
      });
      return th;
    }),
  );
}

/**
 * The tabs and the buttons of an activity list, which stay in place while the list scrolls, as its headings do
 * (orch.md decision 139): their height is given to the headings, which stop right under them.
 *
 * @param {HTMLElement} tabs the tabs
 * @param {HTMLElement} toolbar the buttons
 * @returns {HTMLElement} the two together
 */
function activityHead(tabs, toolbar) {
  const head = el('div', { className: 'activity-head' }, [tabs, toolbar]);
  const tell = () => document.documentElement.style.setProperty('--activity-head-h', `${head.offsetHeight}px`);
  new ResizeObserver(tell).observe(head);
  return head;
}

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

/** The queue's next reading, so only one is waiting. */
let queueTimer;

/** The queue items ticked for a batch (orch.md decision 156), kept while the queue is read again. */
const queueSelected = new Set();

/** The history's columns: Sonarr's sort key, heading, highest first; sorted by Catasonarr over every page. */
const HISTORY_COLUMNS = [
  ['date', 'Date', true],
  ['eventType', 'Event'],
  ['series', 'Series'],
  ['episode', 'Episode'],
  ['sourceTitle', 'Source'],
  ['quality', 'Quality', true],
  [null, 'Details'],
  [null, ''],
];

/** The most history records read at once and sorted in the browser (orch.md decision 144). */
const HISTORY_IN_BROWSER = 2000;

/** The history read whole, with the event filter it was read for; null when it is to be read again. */
let historyAll = null;

/** What each of the history's columns sorts by in the browser: as Catasonarr does over every page. */
const HISTORY_SORT = {
  date: (h) => Date.parse(h.date) || 0,
  eventType: (h) => h.eventType || '',
  series: (h) => (h.series ? h.series.sortTitle || h.series.title : ''),
  episode: (h) => [
    h.series ? h.series.sortTitle || h.series.title : '',
    h.episode ? h.episode.seasonNumber : -1,
    h.episode ? h.episode.episodeNumber : -1,
  ],
  sourceTitle: (h) => h.sourceTitle || '',
  quality: (h) => qualityOrder(h.quality),
};

/** The blocklist's columns: key, heading, highest first. */
const BLOCKLIST_COLUMNS = [
  ['date', 'Date', true],
  ['series', 'Series'],
  ['sourceTitle', 'Source'],
  ['quality', 'Quality', true],
  ['indexer', 'Indexer'],
  ['message', 'Why'],
  [null, ''],
];

/** What each of the blocklist's columns sorts by. */
const BLOCKLIST_SORT = {
  date: (b) => Date.parse(b.date) || 0,
  series: (b) => (b.series ? b.series.sortTitle || b.series.title : ''),
  sourceTitle: (b) => b.sourceTitle,
  quality: (b) => qualityOrder(b.quality),
  indexer: (b) => b.indexer || '',
  message: (b) => b.message || '',
};

/**
 * The activity: what is downloading, what happened, what is blocked.
 *
 * @param {string} tab queue, history or blocklist
 */
async function activityPage(tab) {
  const tabs = tabBar(
    [
      ['queue', 'Queue', '#/activity', 'What is downloading now, and the releases held back'],
      ['history', 'History', '#/activity/history', 'Grabs, imports, failures and deleted files'],
      ['blocklist', 'Blocklist', '#/activity/blocklist', 'Releases that failed: never grabbed again'],
    ],
    tab,
  );
  if (tab === 'history') {
    historyAll = null; // read again each time the page is opened
    await historyView(tabs);
  } else if (tab === 'blocklist') {
    await blocklistView(tabs);
  } else {
    await queueView(tabs);
  }
}

// ── System → Tasks: the background work (orch.md decision 153) ──────────────

/** Each kind of background work, as the page names it; its colour is the CSS class kind-<key>. */
const TASK_KINDS = [
  ['scheduled', 'Scheduled', 'A task Catasonarr runs on its own, again and again'],
  ['command', 'Command', 'Asked for on a page or through the API: a search, a rescan, a rename…'],
  [
    'internal',
    'Catasonarr',
    'Catasonarr’s own work after a change: Wanted graded again, the TRaSH Guides, catasonarr.yml',
  ],
  ['recyclarr', 'Recyclarr', 'A Recyclarr sync through /recyclarr'],
];

/** The statuses of a run that ended. */
const TASK_ENDED = [
  ['completed', 'Completed'],
  ['failed', 'Failed'],
  ['cancelled', 'Cancelled'],
  ['interrupted', 'Interrupted'],
];

/** The history's filters and page, kept while the page is open. */
const taskHistory = { kind: '', status: '', task: '', page: 1 };

/**
 * A time span in words.
 *
 * @param {number} ms milliseconds
 * @returns {string} e.g. 85 ms, 3.2 s, 4 min 10 s, 2 h 5 min
 */
function span(ms) {
  if (ms == null) {
    return '—';
  }
  if (ms < 1000) {
    return `${Math.round(ms)} ms`;
  }
  const s = ms / 1000;
  if (s < 60) {
    return `${s.toFixed(s < 10 ? 1 : 0)} s`;
  }
  const m = Math.floor(s / 60);
  if (m < 60) {
    return `${m} min ${Math.round(s % 60)} s`;
  }
  return `${Math.floor(m / 60)} h ${m % 60} min`;
}

/**
 * When something happens or happened, from now.
 *
 * @param {string} iso the time
 * @returns {string} e.g. in 3 min, 5 s ago
 */
function fromNow(iso) {
  if (!iso) {
    return '—';
  }
  const ms = new Date(iso).getTime() - Date.now();
  return ms >= 0 ? `in ${span(ms)}` : `${span(-ms)} ago`;
}

/**
 * A kind's badge.
 *
 * @param {string} kind the kind
 * @returns {HTMLElement} the badge
 */
function kindBadge(kind) {
  const k = TASK_KINDS.find(([key]) => key === kind) || [kind, kind, ''];
  return el('span', { className: `badge kind kind-${kind}`, textContent: k[1], tip: k[2] });
}

/**
 * A run's status, with its icon, so it is never told by colour alone.
 *
 * @param {string} status the status
 * @returns {HTMLElement} the badge
 */
function runStatus(status) {
  const icons = { completed: '✓', failed: '✗', cancelled: '–', interrupted: '!', running: '●', queued: '…' };
  return el('span', {
    className: `badge run-${status}`,
    textContent: `${icons[status] || ''} ${status}`.trim(),
  });
}

/**
 * Who asked, as a person reads it.
 *
 * @param {object} r the run
 * @returns {string} e.g. schedule, hugo (manual)
 */
function runCause(r) {
  const triggers = {
    schedule: 'on its schedule',
    manual: actorName(r.actor),
    event: `after a change by ${actorName(r.actor)}`,
    start: 'when Catasonarr started',
    recyclarr: 'by Recyclarr',
  };
  return triggers[r.trigger] || `${r.trigger} · ${actorName(r.actor)}`;
}

/**
 * Cancels a queued command.
 *
 * @param {object} r the run
 */
async function cancelRun(r) {
  try {
    await api('DELETE', `/api/v3/command/${r.commandId}`);
    toast(`${r.name} cancelled`);
  } catch (e) {
    toast(e.message, true);
  }
}

/**
 * The runs open now as rows: what runs, since when, and what waits.
 *
 * @param {Array<object>} runs the open runs
 * @returns {Array<HTMLElement>} the rows
 */
function openRows(runs) {
  return runs.map((r) =>
    el('tr', {}, [
      el('td', {}, [runStatus(r.status)]),
      el('td', {}, [kindBadge(r.kind)]),
      el('td', { textContent: r.name }),
      el('td', { className: 'muted', textContent: runCause(r) }),
      el('td', {
        className: 'muted run-since',
        dataset: { since: r.status === 'running' ? r.startedAt : r.queuedAt },
        textContent: r.status === 'running' ? `for ${span(Date.now() - new Date(r.startedAt))}` : fromNow(r.queuedAt),
      }),
      el('td', {}, [
        r.status === 'queued' && r.commandId
          ? button('Cancel', 'Take this command out of the queue', () => cancelRun(r), 'danger')
          : null,
      ]),
    ]),
  );
}

/** Keeps the times of the runs shown counting, while the page stays the same. */
function tickRunTimes() {
  const mine = generation;
  const timer = setInterval(() => {
    if (mine !== generation) {
      clearInterval(timer);
      return;
    }
    document.querySelectorAll('.run-since').forEach((td) => {
      const running = td.textContent.startsWith('for ');
      td.textContent = running ? `for ${span(Date.now() - new Date(td.dataset.since))}` : fromNow(td.dataset.since);
    });
  }, 1000);
}

/**
 * System → Tasks: what runs now and what waits, the scheduled tasks, the history and the dashboard.
 *
 * @param {string} tab now, scheduled, history or dashboard
 */
async function systemPage(tab) {
  const tabs = tabBar(
    [
      ['now', 'Now', '#/system', 'What runs in the background now, what waits, and what comes next'],
      ['scheduled', 'Scheduled', '#/system/scheduled', 'The tasks Catasonarr runs on its own: last and next run'],
      ['history', 'History', '#/system/history', 'Every run of the last 7 days'],
      ['dashboard', 'Dashboard', '#/system/dashboard', 'The runs in figures: by hour, by day, by task'],
    ],
    tab,
  );
  const views = { scheduled: tasksScheduledView, history: tasksHistoryView, dashboard: tasksDashboardView };
  await (views[tab] || tasksNowView)(tabs);
  tickRunTimes();
}

/**
 * Now: what runs, what waits, and the next scheduled runs.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function tasksNowView(tabs) {
  const [runs, scheduled] = await Promise.all([api('GET', '/api/v1/tasks/now'), api('GET', '/api/v1/tasks/scheduled')]);
  const next = scheduled
    .filter((t) => t.enabled && t.next)
    .sort((a, b) => new Date(a.next) - new Date(b.next))
    .slice(0, 6);
  const running = runs.filter((r) => r.status === 'running').length;
  const toolbar = el('div', { className: 'toolbar' }, [
    el('span', {
      className: 'muted',
      textContent: runs.length ? `${running} running, ${runs.length - running} waiting` : 'Nothing runs now',
    }),
  ]);
  page.replaceChildren(
    activityHead(tabs, toolbar),
    el('section', {}, [
      el('h2', { textContent: 'Running and waiting' }),
      runs.length
        ? el('table', { className: 'activity tasks' }, [el('tbody', {}, openRows(runs))])
        : el('p', { className: 'empty', textContent: 'Nothing runs in the background now.' }),
    ]),
    el('section', {}, [
      el('h2', { textContent: 'Next' }),
      el('table', { className: 'activity tasks' }, [
        el(
          'tbody',
          {},
          next.map((t) =>
            el('tr', {}, [
              el('td', { className: 'muted run-since', dataset: { since: t.next }, textContent: fromNow(t.next) }),
              el('td', {}, [kindBadge(t.external ? 'recyclarr' : 'scheduled')]),
              el('td', { textContent: t.name, tip: t.description }),
              el('td', { className: 'muted', textContent: dateTime(t.next) }),
            ]),
          ),
        ),
      ]),
    ]),
  );
  onChange = (change) => {
    if (['task', 'command'].includes(change.entity)) {
      redraw(() => tasksNowView(tabs));
    }
  };
}

/**
 * Scheduled: each task with its last run, its next one, Run now, and switched on or off.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function tasksScheduledView(tabs) {
  const tasks = await api('GET', '/api/v1/tasks/scheduled');
  const runNow = async (t) => {
    try {
      await api('POST', `/api/v1/tasks/scheduled/${t.key}/run`);
      toast(`${t.name}: started`);
    } catch (e) {
      toast(e.message, true);
    }
  };
  const rows = tasks.map((t) => {
    const enabled = tickBox(
      t.enabled,
      t.canSwitch
        ? 'On: it runs on its schedule. Off: skipped until switched on'
        : 'Switched in Recyclarr’s settings.yml',
    );
    enabled.disabled = !t.canSwitch;
    enabled.addEventListener('change', async () => {
      try {
        await api('PUT', `/api/v1/tasks/scheduled/${t.key}`, { enabled: enabled.checked });
        toast(`${t.name} ${enabled.checked ? 'on' : 'off'}`);
      } catch (e) {
        enabled.checked = !enabled.checked;
        toast(e.message, true);
      }
    });
    const last = t.last;
    return el('tr', {}, [
      el('td', {}, [enabled]),
      el('td', {}, [
        el('div', { textContent: t.name, tip: t.description }),
        kindBadge(t.external ? 'recyclarr' : 'scheduled'),
      ]),
      el('td', { className: 'muted', textContent: t.schedule }),
      el(
        'td',
        {},
        last
          ? [
              runStatus(last.status),
              el('div', {
                className: 'muted small',
                textContent: `${fromNow(last.endedAt || last.queuedAt)} · ${span(last.durationMs)}`,
              }),
            ]
          : [el('span', { className: 'muted', textContent: 'not yet' })],
      ),
      el('td', { className: 'muted small', textContent: last ? last.message || '' : '' }),
      el(
        'td',
        { className: 'muted' },
        t.running
          ? [runStatus('running')]
          : [
              el('span', {
                className: t.enabled && t.next ? 'run-since' : '',
                dataset: { since: t.next || '' },
                textContent: !t.enabled ? 'off' : t.next ? fromNow(t.next) : '—',
                tip: t.next ? dateTime(t.next) : '',
              }),
            ],
      ),
      el('td', {}, [button('Run now', `Run ${t.name} now; it waits for the one running`, () => runNow(t))]),
    ]);
  });
  page.replaceChildren(
    activityHead(
      tabs,
      el('div', { className: 'toolbar' }, [el('span', { className: 'muted', textContent: `${tasks.length} tasks` })]),
    ),
    el('table', { className: 'activity tasks sticky-head' }, [
      el('thead', {}, [
        el(
          'tr',
          {},
          ['On', 'Task', 'Schedule', 'Last run', 'What it did', 'Next', ''].map((h) => el('th', { textContent: h })),
        ),
      ]),
      el('tbody', {}, rows),
    ]),
  );
  onChange = (change) => {
    if (change.entity === 'task' && !document.querySelector('dialog[open]')) {
      redraw(() => tasksScheduledView(tabs));
    }
  };
}

/**
 * History: every run that ended in the last 7 days, newest first, with filters.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function tasksHistoryView(tabs) {
  const f = taskHistory;
  const query = new URLSearchParams({ page: f.page, pageSize: 50 });
  ['kind', 'status', 'task'].forEach((k) => f[k] && query.set(k, f[k]));
  const [data, names] = await Promise.all([
    api('GET', `/api/v1/tasks/history?${query}`),
    api('GET', '/api/v1/tasks/names'),
  ]);
  const again = () => tasksHistoryView(tabs);
  const filter = (key, options, tip) => {
    const node = select(options, f[key], { tip });
    node.addEventListener('change', () => {
      f[key] = node.value;
      f.page = 1;
      again();
    });
    return node;
  };
  const pages = Math.max(1, Math.ceil(data.totalRecords / data.pageSize));
  const toolbar = el('div', { className: 'toolbar' }, [
    filter('kind', [['', 'Every kind'], ...TASK_KINDS.map(([k, n]) => [k, n])], 'Only this kind'),
    filter('status', [['', 'Every status'], ...TASK_ENDED], 'Only this outcome'),
    filter(
      'task',
      [['', 'Every task'], ...Object.entries(names).sort((a, b) => a[1].localeCompare(b[1]))],
      'Only this task',
    ),
    el('span', { className: 'muted', textContent: `${data.totalRecords} runs · page ${data.page} of ${pages}` }),
    button('Newer', 'The page before', () => {
      f.page -= 1;
      again();
    }),
    button('Older', 'The next page', () => {
      f.page += 1;
      again();
    }),
  ]);
  const [newer, older] = toolbar.querySelectorAll('button');
  newer.disabled = f.page <= 1;
  older.disabled = f.page >= pages;
  page.replaceChildren(
    activityHead(tabs, toolbar),
    data.records.length
      ? el('table', { className: 'activity tasks sticky-head' }, [
          el('thead', {}, [
            el(
              'tr',
              {},
              ['When', 'Task', 'Kind', 'Why', 'Outcome', 'Took', 'What it did'].map((h) =>
                el('th', { textContent: h }),
              ),
            ),
          ]),
          el(
            'tbody',
            {},
            data.records.map((r) =>
              el('tr', {}, [
                el('td', { className: 'muted', textContent: dateTime(r.startedAt || r.queuedAt) }),
                el('td', { textContent: r.name }),
                el('td', {}, [kindBadge(r.kind)]),
                el('td', { className: 'muted', textContent: runCause(r) }),
                el('td', {}, [runStatus(r.status)]),
                el('td', { className: 'muted', textContent: span(r.durationMs) }),
                el('td', { className: 'muted small', textContent: r.message || '' }),
              ]),
            ),
          ),
        ])
      : el('p', { className: 'empty', textContent: 'No run matches.' }),
  );
  onChange = (change) => {
    if (change.entity === 'task' && f.page === 1 && ['completed', 'failed', 'cancelled'].includes(change.action)) {
      redraw(again);
    }
  };
}

/**
 * Stacked bars of the runs in time, by kind, with a tooltip per bar (a chart drawn in SVG, no library).
 *
 * @param {Array<object>} buckets the runs by time and kind
 * @param {Array<string>} slots every time, in order
 * @param {function(string): string} label a time's label on the axis
 * @param {number} every label one time in this many
 * @param {string} noun what is counted, for the tooltip: runs or failed
 * @returns {HTMLElement} the chart
 */
function runsChart(buckets, slots, label, every, noun = 'runs') {
  const w = 1000;
  const h = 200;
  const pad = { l: 36, r: 8, t: 8, b: 24 };
  const byAt = new Map(slots.map((s) => [s, new Map()]));
  buckets.forEach((b) => byAt.has(b.at) && byAt.get(b.at).set(b.kind, b));
  const totals = slots.map((s) => [...byAt.get(s).values()].reduce((n, b) => n + b.runs, 0));
  const max = Math.max(1, ...totals);
  const step = Math.pow(10, Math.floor(Math.log10(max)));
  const top = Math.ceil(max / step) * step;
  const band = (w - pad.l - pad.r) / slots.length;
  const bar = Math.max(2, Math.min(28, band - 4));
  const y = (v) => pad.t + (h - pad.t - pad.b) * (1 - v / top);
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', `0 0 ${w} ${h}`);
  svg.setAttribute('class', 'runs-chart');
  svg.setAttribute('role', 'img');
  const add = (tag, attrs, text) => {
    const n = document.createElementNS('http://www.w3.org/2000/svg', tag);
    Object.entries(attrs).forEach(([k, v]) => n.setAttribute(k, v));
    if (text !== undefined) {
      n.textContent = text;
    }
    svg.append(n);
    return n;
  };
  [0, top / 2, top].forEach((v) => {
    add('line', { x1: pad.l, x2: w - pad.r, y1: y(v), y2: y(v), class: 'grid' });
    add('text', { x: pad.l - 6, y: y(v) + 4, class: 'axis', 'text-anchor': 'end' }, String(Math.round(v)));
  });
  slots.forEach((s, i) => {
    const x = pad.l + band * i + (band - bar) / 2;
    let base = 0;
    const parts = [];
    TASK_KINDS.forEach(([kind, name]) => {
      const b = byAt.get(s).get(kind);
      if (!b || !b.runs) {
        return;
      }
      const y0 = y(base);
      const y1 = y(base + b.runs);
      // A 2 px gap of the panel between the parts, the top one rounded
      add('rect', {
        x,
        y: y1 + 1,
        width: bar,
        height: Math.max(1, y0 - y1 - 2),
        rx: 2,
        class: `kind-fill kind-${kind}`,
      });
      base += b.runs;
      parts.push(`${name}: ${b.runs}${b.failed && noun === 'runs' ? ` (${b.failed} failed)` : ''}`);
    });
    // The hover target is the whole column, wider than the bar
    const hit = add('rect', { x: pad.l + band * i, y: pad.t, width: band, height: h - pad.t - pad.b, class: 'hit' });
    hit.dataset.tip = `${label(s)}: ${totals[i]} ${noun}${parts.length ? ` · ${parts.join(' · ')}` : ''}`;
    if (i % every === 0) {
      add('text', { x: x + bar / 2, y: h - 6, class: 'axis', 'text-anchor': 'middle' }, label(s));
    }
  });
  add('line', { x1: pad.l, x2: w - pad.r, y1: y(0), y2: y(0), class: 'baseline' });
  if (!totals.some((n) => n)) {
    add(
      'text',
      { x: w / 2, y: h / 2, class: 'axis', 'text-anchor': 'middle' },
      `No ${noun === 'runs' ? 'runs' : 'failures'}`,
    );
  }
  return svg;
}

/**
 * The legend of the kinds, so a colour is never the only clue.
 *
 * @returns {HTMLElement} the legend
 */
function kindsLegend() {
  return el(
    'div',
    { className: 'chart-legend' },
    TASK_KINDS.map(([kind, name, tip]) =>
      el('span', { tip }, [el('span', { className: `swatch kind-fill kind-${kind}` }), ` ${name}`]),
    ),
  );
}

/** The dashboard's sub-tabs, as Settings' (orch.md decision 153): key, label and what each chart holds. */
const DASHBOARD_SUBTABS = [
  ['all', 'Every run', 'Every run, by kind'],
  ['failures', 'Failures', 'Only the runs that failed, by kind'],
  ['lessfrequent', 'Without frequent', 'Without the scheduled tasks run every 10 minutes or more often'],
  ['bytask', 'By task', 'Each task’s runs, failures and times, last 7 days'],
];

/**
 * Dashboard: four figures and the sub-tabs, which stay under the top bar while the page scrolls; one pair of charts at
 * a time (every run, only the failures, without the frequent scheduled tasks), by hour of the last 24 hours and by
 * day of the 7 days, by kind; or, in By task, each task's runs, failures and times. It opens on the sub-tab last used
 * in this browser.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function tasksDashboardView(tabs) {
  const s = await api('GET', '/api/v1/tasks/stats');
  const draw = (sub) => {
    const subTabs = subTabBar(
      DASHBOARD_SUBTABS,
      sub,
      (key) => {
        keepSubTab('dashboard', key);
        draw(key);
      },
      'Dashboard',
    );
    // The figures and the sub-tabs stay under the top bar while the charts scroll
    page.replaceChildren(activityHead(tabs, el('div', {}, [dashboardFigures(s), subTabs])), dashboardBody(s, sub));
  };
  draw(lastSubTab('dashboard', DASHBOARD_SUBTABS));
  onChange = null;
}

/**
 * The dashboard's four figures: runs and failures in 24 hours and in 7 days.
 *
 * @param {object} s the figures, from /api/v1/tasks/stats
 * @returns {HTMLElement} the figures
 */
function dashboardFigures(s) {
  const sum = (list, key) => list.reduce((n, b) => n + b[key], 0);
  const tile = (value, label, tip) =>
    el('div', { className: 'stat-tile', tip }, [
      el('div', { className: 'stat-value', textContent: value }),
      el('div', { className: 'muted small', textContent: label }),
    ]);
  return el('div', { className: 'dashboard-figures' }, [
    el('div', { className: 'stat-tiles' }, [
      tile(String(sum(s.byHour, 'runs')), 'runs in 24 h', 'Every run that started in the last 24 hours'),
      tile(String(sum(s.byHour, 'failed')), 'failed in 24 h', 'Runs that failed in the last 24 hours'),
      tile(String(sum(s.byDay, 'runs')), 'runs in 7 days', 'Every run kept'),
      tile(String(sum(s.byDay, 'failed')), 'failed in 7 days', 'Runs that failed in the 7 days kept'),
    ]),
    el('span', { className: 'muted small', textContent: 'Times in UTC hours and days' }),
  ]);
}

/**
 * The dashboard under its sub-tabs: the sub-tab's pair of charts, or the table of the tasks (By task).
 *
 * @param {object} s the figures, from /api/v1/tasks/stats
 * @param {string} sub all, failures, lessfrequent or bytask
 * @returns {HTMLElement} the body
 */
function dashboardBody(s, sub) {
  const hours = [];
  for (let i = 23; i >= 0; i -= 1) {
    hours.push(new Date(Date.now() - i * 3600000).toISOString().slice(0, 13));
  }
  const days = [];
  for (let i = 6; i >= 0; i -= 1) {
    days.push(new Date(Date.now() - i * 86400000).toISOString().slice(0, 10));
  }
  const maxMean = Math.max(1, ...s.byTask.map((t) => t.meanMs));
  // The failures alone, counted as runs, so the same chart draws them
  const failures = (list) => list.filter((b) => b.failed).map((b) => ({ ...b, runs: b.failed, failed: 0 }));
  const hourLabel = (at) => `${at.slice(11, 13)}h`;
  const dayLabel = (at) => at.slice(5);
  const pair = (title, tip, hourly, daily, noun) =>
    el('section', {}, [
      el('h2', { textContent: title, tip }),
      kindsLegend(),
      el('h3', { className: 'muted small', textContent: 'By hour, last 24 hours' }),
      runsChart(hourly, hours, hourLabel, 3, noun),
      el('h3', { className: 'muted small', textContent: 'By day, last 7 days' }),
      runsChart(daily, days, dayLabel, 1, noun),
    ]);
  const lessFrequent = `Without ${s.frequent.join(', ')}: they run every few minutes and would hide the rest`;
  const charts = {
    all: () => pair('Every run', 'Every run, by kind', s.byHour, s.byDay, 'runs'),
    failures: () =>
      pair('Failures', 'Only the runs that failed, by kind', failures(s.byHour), failures(s.byDay), 'failed'),
    lessfrequent: () =>
      pair('Without the frequent tasks', lessFrequent, s.byHourLessFrequent, s.byDayLessFrequent, 'runs'),
  };
  if (sub !== 'bytask') {
    return el('div', {}, [(charts[sub] || charts.all)()]);
  }
  return el('div', {}, [
    el('section', {}, [
      el('h2', { textContent: 'By task, last 7 days' }),
      el('table', { className: 'activity tasks' }, [
        el('thead', {}, [
          el(
            'tr',
            {},
            ['Task', 'Kind', 'Runs', 'Failed', 'Mean time', 'Longest'].map((h) => el('th', { textContent: h })),
          ),
        ]),
        el(
          'tbody',
          {},
          s.byTask.map((t) =>
            el('tr', {}, [
              el('td', { textContent: t.name }),
              el('td', {}, [kindBadge(t.kind)]),
              el('td', { className: 'number', textContent: String(t.runs) }),
              el('td', { className: t.failed ? 'number failed-count' : 'number muted', textContent: String(t.failed) }),
              el('td', {}, [
                el('div', { className: 'mean-bar' }, [
                  el('span', {
                    className: `kind-fill kind-${t.kind}`,
                    style: `width: ${Math.max(2, (t.meanMs / maxMean) * 100)}%`,
                  }),
                ]),
                el('span', { className: 'muted small', textContent: span(t.meanMs) }),
              ]),
              el('td', { className: 'muted', textContent: span(t.maxMs) }),
            ]),
          ),
        ),
      ]),
    ]),
  ]);
}

// ── The badge of what runs in the background (orch.md decision 153) ─────────

/** When the badge reads again: once a burst of task events is over. */
let tasksBadgeTimer = null;

/** Reads what runs and waits, and shows the badge; hidden when nothing does. */
async function refreshTasksBadge() {
  const box = document.querySelector('[data-testid="tasks"]');
  if (!box) {
    return;
  }
  let runs;
  try {
    runs = await api('GET', '/api/v1/tasks/now');
  } catch {
    return;
  }
  const running = runs.filter((r) => r.status === 'running');
  if (!runs.length) {
    box.replaceChildren();
    return;
  }
  const panel = el('div', { className: 'tasks-panel', hidden: !box.querySelector('.tasks-panel:not([hidden])') }, [
    el('table', { className: 'activity tasks' }, [el('tbody', {}, openRows(runs))]),
    el('a', {
      className: 'tasks-panel-link',
      href: '#/system',
      textContent: 'System → Tasks',
      tip: 'What runs, what is scheduled, the history',
    }),
  ]);
  const badge = el('button', {
    type: 'button',
    className: running.length ? 'tasks-badge busy' : 'tasks-badge',
    textContent: String(runs.length),
    tip: `${running.length} running, ${runs.length - running.length} waiting: click to see them`,
    'aria-label': `${runs.length} background tasks`,
    onclick: (e) => {
      e.stopPropagation();
      panel.hidden = !panel.hidden;
    },
  });
  box.replaceChildren(badge, panel);
}

/** Reads the badge again soon: after a task or command changes. */
function tasksBadgeSoon() {
  clearTimeout(tasksBadgeTimer);
  tasksBadgeTimer = setTimeout(refreshTasksBadge, 400);
}

document.addEventListener('click', (e) => {
  const panel = document.querySelector('.tasks-panel');
  if (panel && !panel.hidden && !e.target.closest('.tasks-indicator')) {
    panel.hidden = true;
  }
});

// ── Wanted: missing and cutoff unmet (orch.md decisions 145 and 149) ────────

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
 * Wanted → Upgrading (orch.md decision 161): the series that grab better releases of their files below the cutoff
 * by themselves, each with Turn off; Change… turns any series on or off. Every other series is upgraded only by a
 * search someone asks for.
 */
async function wantedUpgradingView() {
  const [counts, all] = await Promise.all([
    api('GET', `/api/v3/wanted/count?monitored=${!wantedUnmonitored}`),
    api('GET', '/api/v1/series/upgrades'),
  ]);
  const on = all.filter((x) => x.autoUpgrades);
  const again = () => redraw(() => wantedUpgradingView());
  const turnOff = async (x) => {
    try {
      await api('PUT', '/api/v3/series/editor', { seriesIds: [x.id], autoUpgrades: false });
      toast(`${x.title} now upgrades only on request`);
      again();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const toolbar = el('div', { className: 'toolbar' }, [
    button('Change…', 'Choose which series upgrade by themselves', () => upgradesDialog(all, again)),
    el('span', {
      className: 'muted small',
      textContent: 'The others are upgraded only by a search you ask for (Cutoff unmet, or the series’ page).',
    }),
  ]);
  page.replaceChildren(
    activityHead(wantedTabs(counts, on.length, 'upgrading'), toolbar),
    on.length
      ? el('table', { className: 'activity sticky-head wanted' }, [
          el('thead', {}, [el('tr', {}, [el('th', { textContent: 'Series' }), el('th')])]),
          el(
            'tbody',
            {},
            on.map((x) =>
              el('tr', {}, [
                el('td', {}, [el('a', { href: `#/series/${x.id}`, textContent: x.title, tip: 'Open the series' })]),
                el('td', { className: 'actions' }, [
                  button('Turn off', 'Upgrade its files only when you ask', () => turnOff(x)),
                ]),
              ]),
            ),
          ),
        ])
      : el('p', {
          className: 'empty',
          textContent: 'No series upgrades by itself: only the searches you ask for replace files.',
        }),
  );
  onChange = (change) => {
    if (change.entity === 'series') {
      again();
    }
  };
}

/**
 * Asks before a search of the cutoff unmet (orch.md decision 161), with Keep upgrading these series, unticked: ticked,
 * the series searched upgrade by themselves from then on.
 *
 * @param {string} question what is asked
 * @param {function(boolean): void} go searches; true when Keep upgrading is ticked
 */
function cutoffSearchDialog(question, go) {
  const keep = tickBox(false, 'From now on, these series grab better releases of their files by themselves');
  const dialog = modal('Search for upgrades', [
    el('p', { textContent: question }),
    el('label', {}, [keep, ' Keep upgrading these series']),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without searching', () => dialog.close()),
      button(
        'Search',
        'Search the indexers now',
        () => {
          dialog.close();
          go(keep.checked);
        },
        'primary',
      ),
    ]),
  ]);
}

/**
 * Turns on the automatic upgrades of some series (Keep upgrading these series, orch.md decision 161).
 *
 * @param {Array<number>} ids the series
 */
async function keepUpgrading(ids) {
  const seriesIds = [...new Set(ids)].filter((id) => id);
  if (!seriesIds.length) {
    return;
  }
  try {
    await api('PUT', '/api/v3/series/editor', { seriesIds, autoUpgrades: true });
    toast(`${seriesIds.length} series now upgrade by themselves`);
  } catch (e) {
    toast(e.message, true);
  }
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

/**
 * The queue: each download's episodes, with its progress, state and messages; held-back releases too.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function queueView(tabs) {
  const mine = generation;
  const data = await api(
    'GET',
    '/api/v3/queue?page=1&pageSize=500&includeSeries=true&includeEpisode=true&includeUnknownSeriesItems=true',
  );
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
      el('td', {}, [
        q.series
          ? el('a', { href: `#/series/${q.seriesId}`, textContent: q.series.title, tip: 'Open the series' })
          : '?',
      ]),
      el('td', { textContent: q.episode ? `${episodeCode(q.episode)} ${q.episode.title || ''}` : '' }),
      el('td', { className: 'release-title', textContent: q.title }),
      el('td', { textContent: qualityName(q.quality) }),
      el('td', {}, [
        el('div', { textContent: state }),
        ...messages.map((m) => el('div', { className: 'muted small', textContent: m })),
      ]),
      el('td', {}, [
        el('div', { className: 'progress', title: `${done}%` }, [el('span', { style: `width:${done}%` })]),
        el('div', { className: 'muted small', textContent: `${done}% of ${bytes(q.size)}` }),
      ]),
      el('td', { textContent: q.timeleft || '—' }),
      el('td', { textContent: [q.downloadClient, q.indexer].filter(Boolean).join(' · ') }),
      el('td', { className: 'actions' }, [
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
  const selected = () => data.records.filter((q) => queueSelected.has(q.id));
  const allTick = tickBox(false, 'Tick every item, or none');
  allTick.setAttribute('aria-label', 'Select every item');
  allTick.addEventListener('change', () => {
    data.records.forEach((q) => (allTick.checked ? queueSelected.add(q.id) : queueSelected.delete(q.id)));
    showSelection();
  });
  const seriesPick = el('select', { tip: 'Tick every item of a series' }, [
    el('option', { value: '', textContent: 'Select a series…' }),
    ...[...new Map(data.records.filter((q) => q.series).map((q) => [q.seriesId, q.series.title])).entries()]
      .sort((a, b) => a[1].localeCompare(b[1]))
      .map(([id, title]) => el('option', { value: String(id), textContent: title })),
  ]);
  seriesPick.setAttribute('aria-label', 'Tick every item of a series');
  seriesPick.addEventListener('change', () => {
    data.records.filter((q) => String(q.seriesId) === seriesPick.value).forEach((q) => queueSelected.add(q.id));
    seriesPick.value = '';
    showSelection();
  });
  const count = el('span', { className: 'muted' });
  const grabSelected = button('Grab selected', 'Grab the ticked held-back releases now, without waiting', async () => {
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
  const removeSelected = button(
    'Remove selected…',
    'Remove the ticked items from the queue; asks what else to do',
    () => removeFromQueue(selected()),
    'danger',
  );
  const clearSelection = button('Clear', 'Untick every item', () => {
    queueSelected.clear();
    showSelection();
  });
  const showSelection = () => {
    const chosen = selected();
    ticks.forEach((box, id) => (box.checked = queueSelected.has(id)));
    allTick.checked = chosen.length > 0 && chosen.length === data.records.length;
    allTick.indeterminate = chosen.length > 0 && chosen.length < data.records.length;
    count.textContent = chosen.length ? `${chosen.length} selected` : '';
    grabSelected.disabled = !chosen.some((q) => !q.downloadId);
    removeSelected.disabled = chosen.length === 0;
    clearSelection.disabled = chosen.length === 0;
  };
  // Each column sorts in the browser, as the whole queue is here; the order is kept (orch.md decision 139)
  const order = activityOrder('queue', { sort: null, desc: false });
  const thead = el('thead');
  const tbody = el('tbody');
  // Each row is made once: a new order only moves them (orch.md decision 142)
  const made = new Map(data.records.map((q) => [q, rowOf(q)]));
  const draw = () => {
    const headings = sortingHeadings(QUEUE_COLUMNS, order, 'queue', draw);
    headings.firstChild.replaceChildren(allTick);
    headings.firstChild.className = 'select';
    thead.replaceChildren(headings);
    tbody.replaceChildren(...sortedRecords(data.records, QUEUE_SORT, order).map((q) => made.get(q)));
  };
  draw();
  const toolbar = el('div', { className: 'toolbar' }, [
    button('Refresh', 'Read the download clients now (done every minute anyway)', async () => {
      await command({ name: 'RefreshMonitoredDownloads' }, 'Reading the clients');
      setTimeout(route, 2000);
    }),
    button('RSS sync', 'Read every indexer’s newest releases now and grab what is wanted', () =>
      command({ name: 'RssSync' }, 'RSS sync'),
    ),
    el('span', { className: 'muted', textContent: `${data.totalRecords} items` }),
    el('span', { className: 'queue-batch' }, [seriesPick, count, grabSelected, removeSelected, clearSelection]),
  ]);
  showSelection();
  page.replaceChildren(
    activityHead(tabs, toolbar),
    data.records.length
      ? el('table', { className: 'activity sticky-head' }, [thead, tbody])
      : el('p', { className: 'empty', textContent: 'Nothing is downloading.' }),
  );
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
  queueTimer = setTimeout(tick, 20000);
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

/** The history's events by their name, where Sonarr's name says less than it should (orch.md decision 160). */
const HISTORY_EVENT_NAMES = { seriesFolderImported: 'File found on disk' };

/**
 * A history record's event, as the history shows it.
 *
 * @param {string} eventType Sonarr's name, e.g. grabbed
 * @returns {string} its name
 */
function historyEventName(eventType) {
  return HISTORY_EVENT_NAMES[eventType] || eventType;
}

/**
 * What a history record says beyond its title.
 *
 * @param {object} h the record
 * @returns {string} e.g. the message, or where it was imported
 */
function historyDetail(h) {
  const d = h.data || {};
  if (h.eventType === 'downloadFolderImported') {
    return d.importedPath || '';
  }
  if (h.eventType === 'seriesFolderImported') {
    return d.path || '';
  }
  if (h.eventType === 'episodeFileDeleted') {
    return d.reason || '';
  }
  if (h.eventType === 'grabbed') {
    return [d.indexer, d.downloadClientName].filter(Boolean).join(' · ');
  }
  return d.message || '';
}

/**
 * The history, a page at a time.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function historyView(tabs) {
  const pageSize = 50;
  const order = activityOrder('history', { sort: 'date', desc: true });
  const eventQuery = historyEvent ? `&eventType=${historyEvent}` : '';
  // lightSeries: only each series' id and titles, Catasonarr's own (orch.md decision 142)
  const base = '/api/v3/history?includeSeries=true&lightSeries=true&includeEpisode=true';
  // Up to HISTORY_IN_BROWSER records the history is read once and sorted and paged here, at once; beyond that
  // Catasonarr sorts it over every page (orch.md decisions 139 and 144)
  if (!historyAll || historyAll.event !== historyEvent) {
    const first = await api(
      'GET',
      `${base}&page=1&pageSize=${HISTORY_IN_BROWSER}&sortKey=date&sortDirection=descending${eventQuery}`,
    );
    historyAll = {
      event: historyEvent,
      records: first.totalRecords <= HISTORY_IN_BROWSER ? first.records : null,
    };
  }
  let records;
  let total;
  if (historyAll.records) {
    const all = sortedRecords(historyAll.records, HISTORY_SORT, order);
    total = all.length;
    records = all.slice((historyPageNumber - 1) * pageSize, historyPageNumber * pageSize);
  } else {
    const sortQuery = `&sortKey=${order.sort || 'date'}&sortDirection=${order.desc ? 'descending' : 'ascending'}`;
    const data = await api('GET', `${base}&page=${historyPageNumber}&pageSize=${pageSize}${sortQuery}${eventQuery}`);
    records = data.records;
    total = data.totalRecords;
  }
  const pages = Math.max(1, Math.ceil(total / pageSize));
  const filter = select(HISTORY_EVENTS, historyEvent, { tip: 'Show only one kind of event' });
  filter.addEventListener('change', () => {
    historyEvent = filter.value;
    historyPageNumber = 1;
    historyView(tabs);
  });
  const rows = records.map((h) =>
    el('tr', {}, [
      el('td', { textContent: dateTime(h.date) }),
      el('td', { textContent: historyEventName(h.eventType) }),
      el('td', {}, [
        h.series
          ? el('a', { href: `#/series/${h.seriesId}`, textContent: h.series.title, tip: 'Open the series' })
          : '',
      ]),
      el('td', { textContent: h.episode ? episodeCode(h.episode) : '' }),
      el('td', { className: 'release-title', textContent: h.sourceTitle }),
      el('td', { textContent: qualityName(h.quality) }),
      el('td', { className: 'muted small', textContent: historyDetail(h) }),
      el('td', {}, [
        h.eventType === 'grabbed'
          ? button(
              'Mark as failed',
              'Blocklist this release and search for another one; asks first',
              async () => {
                if (!window.confirm(`Mark ${h.sourceTitle} as failed?`)) {
                  return;
                }
                try {
                  await api('POST', `/api/v3/history/failed/${h.id}`);
                  toast('Marked as failed');
                  route();
                } catch (e) {
                  toast(e.message, true);
                }
              },
              'danger',
            )
          : null,
      ]),
    ]),
  );
  const go = async (n) => {
    historyPageNumber = n;
    await historyView(tabs);
    window.scrollTo(0, 0);
  };
  const thead = el('thead');
  const tbody = el('tbody', {}, rows);
  const sorted = async () => {
    historyPageNumber = 1;
    if (!historyAll.records) {
      // Catasonarr sorts it: the arrow moves at once, and the rows shown fade until the new order comes
      thead.replaceChildren(sortingHeadings(HISTORY_COLUMNS, order, 'history', sorted));
      tbody.classList.add('reordering');
    }
    const y = window.scrollY;
    await historyView(tabs);
    window.scrollTo(0, y);
  };
  thead.append(sortingHeadings(HISTORY_COLUMNS, order, 'history', sorted));
  const toolbar = el('div', { className: 'toolbar' }, [
    filter,
    button('‹ Previous', 'The previous page', () => go(historyPageNumber - 1)),
    el('span', { className: 'muted', textContent: `Page ${historyPageNumber} of ${pages} (${total})` }),
    button('Next ›', 'The next page', () => go(historyPageNumber + 1)),
  ]);
  page.replaceChildren(
    activityHead(tabs, toolbar),
    rows.length
      ? el('table', { className: 'activity sticky-head' }, [thead, tbody])
      : el('p', { className: 'empty', textContent: 'No history yet.' }),
  );
  page.querySelectorAll('.toolbar button')[0].disabled = historyPageNumber <= 1;
  page.querySelectorAll('.toolbar button')[1].disabled = historyPageNumber >= pages;
  onChange = (change) => {
    if (['download', 'release', 'episodefile', 'blocklist'].includes(change.entity)) {
      historyAll = null; // read again, with what changed
      if (historyPageNumber === 1) {
        redraw(() => historyView(tabs));
      }
    }
  };
}

/**
 * The blocklist.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function blocklistView(tabs) {
  const data = await api('GET', '/api/v3/blocklist?page=1&pageSize=500&includeSeries=true');
  const unblock = async (ids) => {
    try {
      await api('DELETE', '/api/v3/blocklist/bulk', { ids });
      toast('Removed from the blocklist');
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const rowOf = (b) =>
    el('tr', {}, [
      el('td', { textContent: dateTime(b.date) }),
      el('td', {}, [
        b.series
          ? el('a', { href: `#/series/${b.seriesId}`, textContent: b.series.title, tip: 'Open the series' })
          : '',
      ]),
      el('td', { className: 'release-title', textContent: b.sourceTitle }),
      el('td', { textContent: qualityName(b.quality) }),
      el('td', { textContent: b.indexer || '' }),
      el('td', { className: 'muted small', textContent: b.message || '' }),
      el('td', {}, [button('Remove', 'Let this release be grabbed again', () => unblock([b.id]), 'danger')]),
    ]);
  // Each column sorts in the browser, as the whole blocklist is here; the order is kept (orch.md decision 139)
  const order = activityOrder('blocklist', { sort: 'date', desc: true });
  const thead = el('thead');
  const tbody = el('tbody');
  const made = new Map(data.records.map((b) => [b, rowOf(b)]));
  const draw = () => {
    thead.replaceChildren(sortingHeadings(BLOCKLIST_COLUMNS, order, 'blocklist', draw));
    tbody.replaceChildren(...sortedRecords(data.records, BLOCKLIST_SORT, order).map((b) => made.get(b)));
  };
  draw();
  const toolbar = el('div', { className: 'toolbar' }, [
    el('span', { className: 'muted', textContent: `${data.totalRecords} releases blocked` }),
    data.records.length
      ? button(
          'Clear the blocklist',
          'Let every release on the blocklist be grabbed again; asks first',
          () => window.confirm('Clear the whole blocklist?') && unblock(data.records.map((b) => b.id)),
          'danger',
        )
      : null,
  ]);
  page.replaceChildren(
    activityHead(tabs, toolbar),
    data.records.length
      ? el('table', { className: 'activity sticky-head' }, [thead, tbody])
      : el('p', { className: 'empty', textContent: 'The blocklist is empty.' }),
  );
  onChange = (change) => {
    if (change.entity === 'blocklist') {
      redraw(() => blocklistView(tabs));
    }
  };
}

// ── Interactive search (orch.md decision 122) ───────────────────────────────

/** What each state of an indexer's answer says (orch.md decision 131). */
const INDEXER_ANSWERS = {
  ok: 'answered',
  failed: 'failed',
  timedOut: 'did not answer in time',
  disabled: 'not asked: it failed lately',
};

/**
 * How the indexers answered a search: a line with the count, and the list (those with a problem first) behind it.
 *
 * @param {Array<object>} indexers each indexer's answer: name, state, releases, message, disabledTill
 * @param {number} releases releases found
 * @returns {HTMLElement} the summary
 */
function indexerAnswers(indexers, releases) {
  const count = (state) => indexers.filter((i) => i.state === state).length;
  // Only the indexers asked are listed: those not asked (not tested, test failed) are in Settings → Indexers
  const asked = indexers.filter((i) => i.state !== 'disabled');
  const problems = [
    count('failed') && `${count('failed')} failed`,
    count('timedOut') && `${count('timedOut')} did not answer in time`,
  ].filter(Boolean);
  const left = count('disabled') ? ` · ${count('disabled')} not asked (see Settings → Indexers)` : '';
  const line = `${releases} release${releases === 1 ? '' : 's'} from ${count('ok')} of ${asked.length} indexers${
    problems.length ? ` · ${problems.join(' · ')}` : ''
  }${left}`;
  return el('details', { className: `indexer-answers${problems.length ? ' with-problems' : ''}` }, [
    el('summary', { textContent: line, tip: 'Show how each indexer asked answered' }),
    el('ul', {}, asked.map(indexerAnswer)),
  ]);
}

/**
 * An indexer's answer, as one line: what it did, how many releases, how long it took, or why not.
 *
 * @param {object} i the answer: name, state, releases, message, disabledTill, millis
 * @returns {HTMLElement} the line
 */
function indexerAnswer(i) {
  const state = i.state.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`);
  const took = i.millis != null ? ` in ${(i.millis / 1000).toFixed(1)} s` : '';
  return el('li', { className: `indexer-answer answer-${state}` }, [
    el('strong', { textContent: i.name }),
    i.state === 'searching'
      ? el('span', { className: 'searching-dots', textContent: ' searching' })
      : ` ${INDEXER_ANSWERS[i.state] || i.state}${i.state === 'ok' ? ` (${i.releases})` : ''}${took}`,
    i.message ? el('div', { className: 'muted small', textContent: i.message }) : null,
    i.disabledTill
      ? el('div', {
          className: 'muted small',
          textContent: `Asked again after ${new Date(i.disabledTill).toLocaleString()}`,
        })
      : null,
  ]);
}

/** The order of the answers while a search runs: those still searching first, those not asked last. */
const ANSWER_ORDER = { searching: 0, ok: 1, failed: 2, timedOut: 3, disabled: 4 };

/**
 * Searches every indexer with interactive search on and shows every release found, best first, with why a release
 * was rejected; any can be grabbed. While it runs, each indexer is shown as it answers, with Stop waiting; it waits
 * at most 45 s (orch.md decisions 131 and 133). Only the indexers that work are asked: those that failed lately, or
 * whose test failed, are left out.
 *
 * @param {string} query episodeId=… or seriesId=…&seasonNumber=…
 * @param {string} label what is searched, for the title
 */
async function interactiveSearch(query, label) {
  let searchId = null;
  let closed = false;
  const status = el('p', { className: 'muted', textContent: 'Searching the indexers…' });
  const list = el('ul', { className: 'indexer-progress' });
  const stop = button('Stop waiting', 'Decide on the releases found so far, without waiting for the others', () =>
    searchId ? api('POST', `/api/v1/release/search/${searchId}/stop`).catch(() => {}) : null,
  );
  const body = el('div', { className: 'search-results' }, [
    el('div', { className: 'search-status' }, [status, stop]),
    list,
  ]);
  const dialog = modal(
    `Interactive search: ${label}`,
    [body, el('div', { className: 'browser-actions' }, [button('Close', 'Close the search', () => dialog.close())])],
    'wide',
  );
  dialog.addEventListener('close', () => {
    closed = true;
    if (searchId) {
      api('POST', `/api/v1/release/search/${searchId}/stop`).catch(() => {});
    }
  });
  let found;
  try {
    searchId = (await api('POST', `/api/v1/release/search?${query}`)).id;
    for (;;) {
      found = await api('GET', `/api/v1/release/search/${searchId}`);
      if (found.done || closed) {
        break;
      }
      // Only the indexers asked: those whose last test passed (orch.md decision 136)
      const asked = found.indexers.filter((i) => i.state !== 'disabled');
      const answered = asked.filter((i) => i.state !== 'searching').length;
      status.textContent = `Searching ${asked.length} indexers… ${answered} answered · ${found.seconds} s (at most 45 s)`;
      list.replaceChildren(
        ...asked
          .sort((a, b) => ANSWER_ORDER[a.state] - ANSWER_ORDER[b.state] || a.name.localeCompare(b.name))
          .map(indexerAnswer),
      );
      await new Promise((resolve) => {
        setTimeout(resolve, 700);
      });
    }
  } catch (e) {
    body.replaceChildren(el('p', { className: 'empty', textContent: `Search failed: ${e.message}` }));
    return;
  }
  if (closed) {
    return;
  }
  if (found.error) {
    body.replaceChildren(el('p', { className: 'empty', textContent: `Search failed: ${found.error}` }));
    return;
  }
  const releases = found.releases;
  const answers = indexerAnswers(found.indexers, releases.length);
  if (!releases.length) {
    answers.open = true;
    body.replaceChildren(el('p', { className: 'empty', textContent: 'No releases found.' }), answers);
    return;
  }
  const grab = async (r, row) => {
    if (r.rejections.length && !window.confirm(`Grab it anyway?\n\n${r.rejections.join('\n')}`)) {
      return;
    }
    try {
      await api('POST', '/api/v3/release', { guid: r.guid, indexerId: r.indexerId });
      row.classList.add('grabbed');
      toast(`Grabbed ${r.title}`);
    } catch (e) {
      toast(e.message, true);
    }
  };
  const rowOf = (r) => {
    const row = el('tr', { className: r.approved ? '' : 'rejected' });
    row.append(
      el('td', { textContent: r.age < 1 ? `${Math.round(r.ageHours)} h` : `${r.age} d` }),
      el('td', { className: 'release-title' }, [
        el('div', { textContent: r.title }),
        ...r.rejections.map((x) => el('div', { className: 'muted small', textContent: `✘ ${x}` })),
      ]),
      el('td', { textContent: r.indexer }),
      el('td', { textContent: bytes(r.size) }),
      el('td', { textContent: r.seeders == null ? '?' : `${r.seeders}/${r.leechers == null ? '?' : r.leechers}` }),
      el('td', { textContent: qualityName(r.quality) }),
      el('td', { textContent: (r.languages || []).map((l) => l.name).join(', ') }),
      el('td', {
        textContent: `${r.customFormatScore >= 0 ? '+' : ''}${r.customFormatScore}`,
        title: r.customFormats.map((c) => c.name).join(', '),
      }),
      el('td', {}, [
        button(
          'Grab',
          r.approved ? 'Send this release to the download client' : 'Send it anyway; it was rejected (asks first)',
          () => grab(r, row),
          r.approved ? 'primary' : '',
        ),
      ]),
    );
    return row;
  };
  // Each column sorts, and the choice is kept; only the approved ones, by default (orch.md decision 137)
  const choices = releaseChoices();
  const tbody = el('tbody');
  const shown = el('span', { className: 'muted small' });
  const approvedOnly = el('input', { type: 'checkbox', checked: choices.approvedOnly, id: 'releases-approved' });
  const headings = RELEASE_COLUMNS.map(([key, label, tip]) => {
    const th = el('th', key ? { tip: `Sort by ${tip}`, className: 'sortable' } : {}, [label]);
    if (key) {
      th.addEventListener('click', () => {
        choices.desc = choices.sort === key ? !choices.desc : key !== 'title' && key !== 'indexer';
        choices.sort = key;
        keepReleaseChoices(choices);
        draw();
      });
    }
    return th;
  });
  const draw = () => {
    const approved = releases.filter((r) => r.approved).length;
    const list = choices.approvedOnly ? releases.filter((r) => r.approved) : [...releases];
    const by = RELEASE_SORT[choices.sort];
    if (by) {
      list.sort((a, b) => {
        const x = by(a);
        const y = by(b);
        const c = typeof x === 'string' ? x.localeCompare(y) : x - y;
        return choices.desc ? -c : c;
      });
    }
    headings.forEach((th, i) => {
      const key = RELEASE_COLUMNS[i][0];
      th.dataset.sort = key && key === choices.sort ? (choices.desc ? 'desc' : 'asc') : '';
    });
    shown.textContent = `${list.length} of ${releases.length} shown · ${approved} approved`;
    tbody.replaceChildren(
      ...(list.length
        ? list.map(rowOf)
        : [
            el('tr', {}, [
              el('td', {
                colSpan: 9,
                className: 'empty',
                textContent: 'None is approved: untick “Only approved” to see them all, with why they were rejected.',
              }),
            ]),
          ]),
    );
  };
  approvedOnly.addEventListener('change', () => {
    choices.approvedOnly = approvedOnly.checked;
    keepReleaseChoices(choices);
    draw();
  });
  draw();
  body.replaceChildren(
    answers,
    el('div', { className: 'release-filter' }, [
      el(
        'label',
        {
          htmlFor: 'releases-approved',
          tip: 'Only the releases of the episode searched that the profile and the rules accept',
        },
        [approvedOnly, 'Only approved'],
      ),
      shown,
    ]),
    el('table', { className: 'activity releases' }, [el('thead', {}, [el('tr', {}, headings)]), tbody]),
  );
}

/** The release table's columns: the sort key, the heading and what it sorts by. */
const RELEASE_COLUMNS = [
  ['age', 'Age', 'age'],
  ['title', 'Release', 'name'],
  ['indexer', 'Indexer', 'indexer'],
  ['size', 'Size', 'size'],
  ['peers', 'Peers', 'seeders'],
  ['quality', 'Quality', 'quality'],
  ['languages', 'Languages', 'languages'],
  ['score', 'Score', 'custom format score'],
  [null, '', ''],
];

/** What each column sorts by. */
const RELEASE_SORT = {
  age: (r) => (r.ageHours != null ? r.ageHours : r.age * 24),
  title: (r) => r.title,
  indexer: (r) => r.indexer,
  size: (r) => r.size,
  peers: (r) => (r.seeders == null ? -1 : r.seeders),
  quality: (r) => r.qualityWeight || 0,
  languages: (r) => (r.languages || []).map((l) => l.name).join(', '),
  score: (r) => r.customFormatScore,
};

/** Where the browser keeps the release table's sort and filter. */
const RELEASES_KEPT = 'catasonarr.releases.v1';

/**
 * The release table's sort and filter, as last chosen: Sonarr's order and only the approved ones at first.
 *
 * @returns {{sort: string|null, desc: boolean, approvedOnly: boolean}} the choices
 */
function releaseChoices() {
  const start = { sort: null, desc: false, approvedOnly: true };
  try {
    return { ...start, ...JSON.parse(localStorage.getItem(RELEASES_KEPT)) };
  } catch {
    return start;
  }
}

/**
 * Keeps the release table's choices; nothing happens when the browser refuses.
 *
 * @param {object} choices the choices
 */
function keepReleaseChoices(choices) {
  try {
    localStorage.setItem(RELEASES_KEPT, JSON.stringify(choices));
  } catch {
    // private browsing: the choices last until the page is closed
  }
}

// ── Settings: indexers, clients, profiles, media management, Plex (orch.md decision 122) ──

/** The settings' sections. */
const SETTINGS_TABS = [
  ['general', 'General', '#/settings', 'Connections, the API key, about, root folders and tags'],
  ['indexers', 'Indexers', '#/settings/indexers', 'Torznab indexers (Prowlarr adds them) and the RSS sync'],
  [
    'clients',
    'Download clients',
    '#/settings/clients',
    'qBittorrent and Transmission, and finished or failed downloads',
  ],
  ['profiles', 'Profiles', '#/settings/profiles', 'Release and delay profiles, remote path mappings'],
  [
    'media',
    'Media management',
    '#/settings/media',
    'Episode file names, importing (the recycle bin, extras) and the quality profiles',
  ],
  ['plex', 'Plex', '#/settings/plex', 'Tell Plex to scan a series after each import'],
];

/** Download clients' sub-tabs (orch.md decision 150): key, label and what it holds. */
const CLIENT_SUBTABS = [
  ['clients', 'Clients', 'qBittorrent and Transmission'],
  ['handling', 'Finished and failed', 'What Catasonarr does when a download ends'],
];

/** Profiles' sub-tabs (orch.md decision 150): key, label and what it holds. */
const PROFILE_SUBTABS = [
  ['release', 'Release profiles', 'Terms a release must or must not have'],
  ['delay', 'Delay profiles', 'How long to wait for a better release'],
  ['mappings', 'Remote path mappings', 'When a client sees its downloads under another path'],
];

/** Media management's sub-tabs (orch.md decision 150): key, label and what it holds. */
const MEDIA_SUBTABS = [
  ['naming', 'Episode naming', 'The names of the episode files and folders'],
  ['importing', 'Importing', 'The recycle bin, extras, free space and empty folders'],
  [
    'quality',
    'Quality profiles',
    'Which qualities a series wants, until which one it upgrades, and the formats’ scores',
  ],
  ['formats', 'Custom formats', 'Conditions a release meets or not, which the profiles give points'],
  [
    'qualities',
    'Qualities',
    'The sizes of each quality (MB per minute), and which series have files of each, with their scores',
  ],
];

/** Where each settings page's last sub-tab is kept, in this browser (orch.md decision 150). */
const SETTINGS_SUBTABS_KEY = 'catasonarr.settings.v1';

/**
 * The sub-tab a settings page opens on: the last one used in this browser, else the first.
 *
 * @param {string} pageKey e.g. general
 * @param {Array<[string, string, string]>} defs the page's sub-tabs
 * @returns {string} the sub-tab's key
 */
function lastSubTab(pageKey, defs) {
  const keys = defs.map(([key]) => key);
  try {
    const kept = JSON.parse(localStorage.getItem(SETTINGS_SUBTABS_KEY) || '{}')[pageKey];
    return keys.includes(kept) ? kept : keys[0];
  } catch {
    return keys[0];
  }
}

/**
 * Keeps the sub-tab a settings page shows, for the next time it opens.
 *
 * @param {string} pageKey e.g. general
 * @param {string} key the sub-tab
 */
function keepSubTab(pageKey, key) {
  try {
    const kept = JSON.parse(localStorage.getItem(SETTINGS_SUBTABS_KEY) || '{}');
    kept[pageKey] = key;
    localStorage.setItem(SETTINGS_SUBTABS_KEY, JSON.stringify(kept));
  } catch {
    // Storage refused (private browsing): the first sub-tab opens next time
  }
}

/**
 * A settings page's sub-tabs, as Indexers' (orch.md decisions 140 and 150).
 *
 * @param {Array<[string, string, string]>} defs key, label and tooltip of each
 * @param {string} current the one shown
 * @param {function(string): void} open draws another
 * @param {string} label what they are, for a screen reader
 * @returns {HTMLElement} the sub-tabs
 */
function subTabBar(defs, current, open, label) {
  return el(
    'div',
    { className: 'sub-tabs', role: 'tablist', 'aria-label': label },
    defs.map(([key, text, tip]) => {
      const className = key === current ? 'tab active' : 'tab';
      const tab = el('button', { type: 'button', role: 'tab', className, textContent: text, tip });
      tab.setAttribute('aria-selected', String(key === current));
      tab.addEventListener('click', () => open(key));
      return tab;
    }),
  );
}

/**
 * Draws a settings page: its tabs, its sub-tabs and the section's buttons stay under the top bar while it scrolls
 * (orch.md decision 150), as the activity's do.
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {HTMLElement} subTabs the page's sub-tabs
 * @param {HTMLElement} body the section shown
 * @param {HTMLElement|null} [actions] the section's buttons; by default its own toolbar (a form's Save)
 */
function settingsView(tabs, subTabs, body, actions) {
  const buttons = actions === undefined ? body.querySelector(':scope > .toolbar') : actions;
  page.replaceChildren(activityHead(tabs, el('div', {}, [subTabs, buttons])), body);
}

/**
 * A form over one of the settings' addresses: what is shown is read from it, and Save sends it back.
 *
 * @param {string} title the section's title
 * @param {string} intro what it is about
 * @param {string} path e.g. /api/v3/config/indexer
 * @param {Array<object>} spec each field: key, label, type (bool, number, text or select), tip and options
 * @param {function(object, object): void} [saved] called after a save, with the values before and after
 * @returns {Promise<HTMLElement>} the section
 */
async function settingsForm(title, intro, path, spec, saved) {
  const values = await api('GET', path);
  const controls = new Map();
  const rows = spec.flatMap((f) => {
    let control;
    if (f.type === 'bool') {
      control = tickBox(values[f.key], f.tip);
    } else if (f.type === 'select') {
      control = select(f.options, values[f.key], { tip: f.tip });
    } else {
      control = textField(values[f.key], f.tip, f.type === 'number' ? { type: 'number', size: 8 } : {});
    }
    controls.set(f.key, control);
    return formRow(f.label, control);
  });
  const save = async () => {
    const body = { ...values };
    spec.forEach((f) => {
      const c = controls.get(f.key);
      body[f.key] = f.type === 'bool' ? c.checked : f.type === 'number' ? Number(c.value) : c.value;
      if (f.type === 'select' && typeof values[f.key] === 'number') {
        body[f.key] = Number(c.value);
      }
    });
    try {
      await api('PUT', path, body);
      toast(`${title} saved`);
    } catch (e) {
      toast(e.message, true);
      return;
    }
    if (saved) {
      saved(values, body);
    }
  };
  return el('section', {}, [
    el('h2', { textContent: title }),
    el('p', { className: 'muted', textContent: intro }),
    el('div', { className: 'form' }, rows),
    el('div', { className: 'toolbar' }, [button('Save', `Save the ${title.toLowerCase()}`, save, 'primary')]),
  ]);
}

/**
 * Tick boxes for the tags.
 *
 * @param {Array<object>} tags every tag
 * @param {Array<number>} chosen the ones ticked
 * @returns {{node: HTMLElement, value: () => Array<number>}} the boxes, and what is ticked
 */
function tagPicker(tags, chosen) {
  const boxes = tags.map((t) => [
    t.id,
    tickBox((chosen || []).includes(t.id), `Only for series with the tag ${t.label}`),
  ]);
  const node = el(
    'div',
    { className: 'inline' },
    boxes.length
      ? boxes.map(([id, box]) => el('label', {}, [box, ` ${tags.find((t) => t.id === id).label}`]))
      : [el('span', { className: 'muted', textContent: 'No tags: for every series' })],
  );
  return { node, value: () => boxes.filter(([, box]) => box.checked).map(([id]) => id) };
}

/**
 * The field of a provider's setting (Sonarr's fields), by its type.
 *
 * @param {object} f the field
 * @returns {HTMLElement} the control
 */
function providerField(f) {
  const tip = `${f.label}${f.advanced ? ' (advanced)' : ''}`;
  if (f.type === 'checkbox') {
    return tickBox(f.value, tip);
  }
  if (f.type === 'password' || f.privacy === 'apiKey' || f.privacy === 'password') {
    return textField(f.value, `${tip}; ******** keeps the one saved`, { type: 'password' });
  }
  if (Array.isArray(f.value)) {
    return textField(f.value.join(','), `${tip}, separated by commas`);
  }
  return textField(f.value, tip, f.type === 'number' ? { type: 'number', size: 10 } : {});
}

/**
 * The value a provider's field holds.
 *
 * @param {object} f the field as it was
 * @param {HTMLInputElement} control its control
 * @returns {any} the value to send
 */
function providerValue(f, control) {
  if (f.type === 'checkbox') {
    return control.checked;
  }
  if (Array.isArray(f.value)) {
    return control.value
      .split(',')
      .map((v) => v.trim())
      .filter(Boolean)
      .map((v) => (Number.isNaN(Number(v)) ? v : Number(v)));
  }
  if (f.type === 'number' || typeof f.value === 'number') {
    return control.value === '' ? null : Number(control.value);
  }
  return control.value;
}

/**
 * Adds or edits an indexer or a download client: it is tested when saved, and can be saved anyway.
 *
 * @param {string} kind indexer or downloadclient
 * @param {object} resource the resource (from the schema, for a new one)
 * @param {Array<object>} tags every tag
 * @param {Array<object>} clients the download clients, for an indexer's own client
 */
function providerDialog(kind, resource, tags, clients) {
  const isIndexer = kind === 'indexer';
  const name = textField(resource.name, 'The name shown in Catasonarr');
  const priority = textField(resource.priority, 'Lower comes first, 1 to 50', { type: 'number', size: 6 });
  const flags = isIndexer
    ? [
        ['enableRss', 'RSS', 'Read its newest releases at each RSS sync'],
        ['enableAutomaticSearch', 'Automatic search', 'Use it when Catasonarr searches by itself'],
        ['enableInteractiveSearch', 'Interactive search', 'Use it in the interactive search'],
      ]
    : [
        ['enable', 'Enabled', 'Send downloads to this client'],
        ['removeCompletedDownloads', 'Remove completed', 'Remove the torrent once imported (it stops seeding)'],
        ['removeFailedDownloads', 'Remove failed', 'Remove a failed torrent and its data'],
      ];
  const boxes = flags.map(([key, label, tip]) => [key, label, tickBox(resource[key], tip)]);
  const ownClient = isIndexer
    ? select([[0, 'Any'], ...clients.map((c) => [c.id, c.name])], resource.downloadClientId || 0, {
        tip: 'The client its releases go to; Any picks by tags and priority',
      })
    : null;
  const controls = resource.fields.map((f) => [f, providerField(f)]);
  const picker = tagPicker(tags, resource.tags);
  const body = () => ({
    ...resource,
    name: name.value.trim(),
    priority: Number(priority.value),
    ...Object.fromEntries(boxes.map(([key, , box]) => [key, box.checked])),
    ...(ownClient ? { downloadClientId: Number(ownClient.value) } : {}),
    fields: controls.map(([f, c]) => ({ ...f, value: providerValue(f, c) })),
    tags: picker.value(),
  });
  const save = async () => {
    const path = resource.id ? `/api/v3/${kind}/${resource.id}` : `/api/v3/${kind}`;
    const method = resource.id ? 'PUT' : 'POST';
    try {
      await api(method, path, body());
    } catch (e) {
      if (!window.confirm(`The test failed: ${e.message}\n\nSave anyway?`)) {
        return;
      }
      try {
        await api(method, `${path}?forceSave=true`, body());
      } catch (again) {
        toast(again.message, true);
        return;
      }
    }
    dialog.close();
    toast(`${body().name} saved`);
    route();
  };
  // The test's answer also stays in the dialog, next to its buttons
  const result = el('p', { className: 'test-result', role: 'status' });
  const test = async () => {
    result.className = 'test-result';
    result.textContent = 'Testing…';
    try {
      await api('POST', `/api/v3/${kind}/test`, body());
      result.className = 'test-result passed';
      result.textContent = 'The test passed';
      toast('The test passed');
    } catch (e) {
      result.className = 'test-result failed';
      result.textContent = `The test failed: ${e.message}`;
      toast(`The test failed: ${e.message}`, true);
    }
  };
  const dialog = modal(
    `${resource.id ? 'Edit' : 'Add'} ${resource.implementationName || resource.implementation}`,
    [
      el('div', { className: 'form' }, [
        ...formRow('Name', name),
        ...boxes.flatMap(([, label, box]) => formRow(label, box)),
        ...formRow('Priority', priority),
        ...(ownClient ? formRow('Download client', ownClient) : []),
        ...controls.flatMap(([f, c]) => formRow(f.label, c)),
        el('span', { textContent: 'Tags' }),
        picker.node,
      ]),
      result,
      el('div', { className: 'browser-actions' }, [
        button('Cancel', 'Close without saving', () => dialog.close()),
        button('Test', 'Check that it answers, without saving', test),
        button('Save', 'Test it and save it', save, 'primary'),
      ]),
    ],
    'wide',
  );
}

/**
 * Deletes something after asking.
 *
 * @param {string} path its address
 * @param {string} what its name, for the question
 */
async function deleteAfterAsking(path, what) {
  if (!window.confirm(`Delete ${what}?`)) {
    return;
  }
  try {
    await api('DELETE', path);
    toast(`${what} deleted`);
    route();
  } catch (e) {
    toast(e.message, true);
  }
}

/**
 * An indexer's health under its name (orch.md decision 134): its last test (when, passed or why it failed), or that
 * it was never tested; and, while it is left out of the searches, until when and why.
 *
 * @param {object} [h] its status from /api/v3/indexerstatus
 * @returns {Array<HTMLElement>} the lines
 */
function indexerHealth(h) {
  const when = (t) => new Date(t).toLocaleString();
  const lines = [];
  if (!h || !h.lastTest) {
    lines.push(el('div', { className: 'indexer-test small', textContent: 'Not tested yet: tested within a minute' }));
  } else if (h.lastTestPassed) {
    lines.push(el('div', { className: 'indexer-test small passed', textContent: `✓ Test passed ${when(h.lastTest)}` }));
  } else {
    lines.push(
      el('div', {
        className: 'indexer-test small failed',
        textContent: `✗ Test failed ${when(h.lastTest)}: ${h.lastTestMessage || ''}`,
      }),
    );
  }
  if (h && h.disabledTill && new Date(h.disabledTill) > new Date()) {
    const why = h.lastError && h.lastError !== h.lastTestMessage ? `: ${h.lastError}` : '';
    lines.push(
      el('div', { className: 'indexer-off small', textContent: `Left out until ${when(h.disabledTill)}${why}` }),
    );
  }
  return lines;
}

/** The indexers' groups (orch.md decision 140): key, heading and what it holds. */
const INDEXER_GROUPS = [
  ['ok', 'OK', 'Their last test passed: the searches and the RSS sync ask them'],
  ['quarantine', 'Quarantine', 'Their last test failed, or a search failure leaves them out for a while: not asked'],
  ['untested', 'Untested', 'New ones, tested within a minute: not asked until their test passes'],
];

/** The other tabs of Settings → Indexers (orch.md decision 142): key, heading and what it holds. */
const INDEXER_PAGES = [
  ['jackett', 'Jackett', 'Jackett read by Catasonarr itself: its address, API key and sync'],
  ['rss', 'RSS and releases', 'How often the RSS sync runs, and which releases are too new or too big'],
];

/**
 * Which group an indexer is in (orch.md decision 140), as the searches decide whom to ask (decision 136).
 *
 * @param {object} [h] its status from /api/v3/indexerstatus
 * @returns {string} ok, quarantine or untested
 */
function indexerGroup(h) {
  if (!h || !h.lastTest) {
    return 'untested';
  }
  const leftOut = h.disabledTill && new Date(h.disabledTill) > new Date();
  return h.lastTestPassed && !leftOut ? 'ok' : 'quarantine';
}

/**
 * The indexers, in three groups (OK, Quarantine, Untested), Jackett and the RSS sync's settings, each in its tab; the
 * tabs and the indexers' buttons stay under the top bar while the page scrolls (orch.md decisions 140 and 142).
 *
 * @param {HTMLElement} tabs the tabs
 * @param {string} [group] the tab shown: OK when the page is opened, the same one when it is drawn again
 */
async function indexersSettings(tabs, group = 'ok') {
  const [indexers, schema, tags, clients, statuses] = await Promise.all([
    api('GET', '/api/v3/indexer'),
    api('GET', '/api/v3/indexer/schema'),
    api('GET', '/api/v3/tag'),
    api('GET', '/api/v3/downloadclient'),
    api('GET', '/api/v3/indexerstatus'),
  ]);
  // Each indexer's health (orch.md decisions 131 and 134): its last test, and until when it is left out
  const health = new Map(statuses.map((s) => [s.indexerId, s]));
  // Where Test all writes "Testing…" while it runs
  const marks = new Map(indexers.map((i) => [i.id, el('div', { className: 'indexer-test small', role: 'status' })]));
  // Each indexer goes by itself to the group its health says, each time the page is drawn (orch.md decision 140)
  const groups = Object.fromEntries(INDEXER_GROUPS.map(([key]) => [key, []]));
  indexers.forEach((i) => groups[indexerGroup(health.get(i.id))].push(i));
  const again = () => indexersSettings(tabs, group);
  const testOne = async (i, event) => {
    const runButton = event.currentTarget;
    runButton.disabled = true;
    marks.get(i.id).className = 'indexer-test small';
    marks.get(i.id).textContent = 'Testing…';
    try {
      await api('POST', '/api/v3/indexer/test', i);
      toast(`${i.name} works: back in OK`);
    } catch (e) {
      toast(`${i.name}: ${e.message}`, true);
    }
    await again(); // its test, as kept, decides its group
  };
  const rows = (groups[group] || []).map((i) =>
    el('tr', {}, [
      el('td', {}, [i.name, marks.get(i.id), ...indexerHealth(health.get(i.id))]),
      el(
        'td',
        {},
        [
          ['enableRss', 'RSS'],
          ['enableAutomaticSearch', 'Automatic'],
          ['enableInteractiveSearch', 'Interactive'],
        ].map(([k, t]) => el('span', { className: `badge ${i[k] ? 'on' : ''}`, textContent: t })),
      ),
      el('td', { textContent: `Priority ${i.priority}` }),
      el('td', { className: 'actions' }, [
        group === 'quarantine'
          ? button('Test', 'Test this indexer now; when it passes it goes back to OK', (e) => testOne(i, e))
          : null,
        button('Edit', 'Change this indexer', () => providerDialog('indexer', i, tags, clients)),
        button(
          'Delete',
          'Delete this indexer; asks first',
          () => deleteAfterAsking(`/api/v3/indexer/${i.id}`, i.name),
          'danger',
        ),
      ]),
    ]),
  );
  const testAll = async (event) => {
    const runButton = event.currentTarget;
    runButton.disabled = true;
    runButton.textContent = `Testing ${indexers.length}…`;
    marks.forEach((m) => {
      m.className = 'indexer-test small';
      m.textContent = 'Testing…';
    });
    try {
      const results = await api('POST', '/api/v3/indexer/testall');
      const bad = results.filter((r) => !r.isValid).length;
      toast(bad ? `${bad} of ${results.length} failed: see each one in the list` : 'Every indexer works', bad > 0);
      await again(); // each one's test, as kept, under its name and in its group
    } catch (e) {
      marks.forEach((m) => {
        m.textContent = '';
      });
      toast(e.message, true);
    } finally {
      runButton.disabled = false;
      runButton.textContent = 'Test all';
    }
  };
  const testQuarantined = async (event) => {
    const runButton = event.currentTarget;
    const which = groups.quarantine;
    runButton.disabled = true;
    runButton.textContent = `Testing ${which.length}…`;
    which.forEach((i) => {
      marks.get(i.id).className = 'indexer-test small';
      marks.get(i.id).textContent = 'Testing…';
    });
    // Each one's test is kept by Catasonarr, which decides its group
    const results = await Promise.allSettled(which.map((i) => api('POST', '/api/v3/indexer/test', i)));
    const back = results.filter((r) => r.status === 'fulfilled').length;
    toast(back ? `${back} of ${which.length} back in OK` : `None of ${which.length} works yet`, back < which.length);
    await again();
  };
  const groupTabs = el(
    'div',
    { className: 'sub-tabs', role: 'tablist', 'aria-label': 'Indexers by health' },
    [...INDEXER_GROUPS, ...INDEXER_PAGES].map(([key, label, tip]) => {
      const tab = el('button', {
        type: 'button',
        role: 'tab',
        className: key === group ? 'tab active' : 'tab',
        textContent: groups[key] ? `${label} (${groups[key].length})` : label,
        tip,
      });
      tab.setAttribute('aria-selected', String(key === group));
      tab.addEventListener('click', () => indexersSettings(tabs, key));
      return tab;
    }),
  );
  const none = {
    ok: indexers.length ? 'No indexer works now: see Quarantine.' : 'No indexers yet.',
    quarantine: 'None in quarantine: every tested indexer works.',
    untested: 'None waiting for its first test.',
  };
  const isGroup = Boolean(groups[group]);
  const toolbar = el('div', { className: 'toolbar' }, [
    button(
      'Add Torznab',
      'Add a Torznab indexer by hand',
      () => providerDialog('indexer', { ...schema[0], name: '' }, tags, clients),
      'primary',
    ),
    indexers.length ? button('Test all', 'Check that every indexer answers', testAll) : null,
    groups.quarantine.length
      ? button(
          'Test quarantined',
          'Test only the indexers in quarantine; those that pass go back to OK',
          testQuarantined,
        )
      : null,
  ]);
  let body;
  if (group === 'jackett') {
    body = await jackettSection();
  } else if (group === 'rss') {
    body = await settingsForm(
      'RSS and releases',
      'How often the indexers’ newest releases are read, and which are too new or too big.',
      '/api/v3/config/indexer',
      [
        {
          key: 'rssSyncInterval',
          label: 'RSS sync interval (minutes)',
          type: 'number',
          tip: 'Every how many minutes; 0 turns it off, else at least 10',
        },
        {
          key: 'minimumAge',
          label: 'Minimum age (minutes)',
          type: 'number',
          tip: 'Wait until a release is this old before grabbing it',
        },
        {
          key: 'maximumSize',
          label: 'Maximum size (MB)',
          type: 'number',
          tip: 'Never grab a release bigger than this; 0 for no limit',
        },
      ],
    );
  } else {
    body = el('section', {}, [
      el('h2', { textContent: 'Indexers' }),
      el('p', {
        className: 'muted',
        textContent:
          'Torznab only. Prowlarr adds and updates them here as it does in Sonarr (Prowlarr → Apps → Sonarr, with Catasonarr’s address and API key).',
      }),
      rows.length
        ? el('table', {}, [el('tbody', {}, rows)])
        : el('p', { className: 'empty', textContent: none[group] }),
    ]);
  }
  // The tabs, and the indexers' buttons, stay in place while the page scrolls (orch.md decision 142)
  page.replaceChildren(activityHead(tabs, el('div', {}, [groupTabs, isGroup ? toolbar : null])), body);
  onChange = (change) => {
    // Not while something is being typed in Jackett's or the RSS sync's settings
    const typing = document.activeElement && page.contains(document.activeElement);
    const editing = typing && document.activeElement.matches('input, select, textarea');
    if (['indexer', 'settings'].includes(change.entity) && !document.querySelector('dialog[open]') && !editing) {
      redraw(() => indexersSettings(tabs, group));
    }
  };
}

/**
 * Jackett, read by Catasonarr itself (orch.md decision 132): its address and API key (never shown; read from Jackett
 * when it has no admin password), whether its indexers are kept here (Prowlarr's full sync: every hour and on save),
 * Test, Sync now, and what the last sync did.
 *
 * @returns {Promise<HTMLElement>} the section
 */
async function jackettSection() {
  const jackett = await api('GET', '/api/v1/jackett');
  const url = el('input', {
    type: 'url',
    value: jackett.url,
    placeholder: 'http://host:port/base',
    'aria-label': 'Jackett’s address',
    tip: 'Jackett’s address with its base path, as the browser opens Jackett without /UI/Dashboard',
  });
  const apiKey = el('input', {
    type: 'password',
    value: jackett.apiKey,
    autocomplete: 'off',
    'aria-label': 'Jackett’s API key',
    tip: 'Kept by Catasonarr and never shown; ******** keeps the one kept',
  });
  const enabled = el('input', {
    type: 'checkbox',
    checked: jackett.enabled,
    tip: 'Keep a “<name> (Jackett)” indexer for each of Jackett’s, in step every hour and on save',
  });
  const result = el('p', { className: 'test-result', role: 'status' });
  const last = el('p', { className: 'muted small' });
  const showLast = (j) => {
    last.textContent = j.lastSync
      ? `Last sync ${new Date(j.lastSync).toLocaleString()}: ${j.lastResult || ''}`
      : 'Never synced';
  };
  showLast(jackett);
  const say = (text, state) => {
    result.className = `test-result ${state || ''}`;
    result.textContent = text;
  };
  const busy = async (event, doing, work) => {
    const b = event.currentTarget;
    const label = b.textContent;
    b.disabled = true;
    b.textContent = doing;
    say('');
    try {
      await work();
    } catch (e) {
      say(e.message, 'failed');
    } finally {
      b.disabled = false;
      b.textContent = label;
    }
  };
  const fetchKey = (event) =>
    busy(event, 'Asking Jackett…', async () => {
      const j = await api('POST', '/api/v1/jackett/apikey', { url: url.value });
      apiKey.value = j.apiKey;
      say('API key read from Jackett and kept', 'passed');
    });
  const test = (event) =>
    busy(event, 'Testing…', async () => {
      const t = await api('POST', '/api/v1/jackett/test', { url: url.value, apiKey: apiKey.value });
      say(`Jackett answers: ${t.indexers} of its indexers search TV`, 'passed');
    });
  const save = (event) =>
    busy(event, enabled.checked ? 'Saving and syncing…' : 'Saving…', async () => {
      const j = await api('PUT', '/api/v1/jackett', {
        url: url.value,
        apiKey: apiKey.value,
        enabled: enabled.checked,
      });
      apiKey.value = j.apiKey;
      showLast(j);
      say(`Saved. ${j.lastResult || ''}`, 'passed');
    });
  const sync = (event) =>
    busy(event, 'Syncing…', async () => {
      const j = await api('POST', '/api/v1/jackett/sync');
      showLast(j);
      say(j.lastResult, 'passed');
    });
  return el('section', { className: 'jackett' }, [
    el('h2', { textContent: 'Jackett' }),
    el('p', {
      className: 'muted',
      textContent:
        'Catasonarr reads Jackett itself: each indexer configured in Jackett that searches TV is kept here as “<name> (Jackett)”, every hour and on save, as Prowlarr’s full sync (those removed from Jackett are deleted, and changes made here are put back).',
    }),
    el('div', { className: 'form' }, [
      ...formRow('Address', url),
      ...formRow('API key', apiKey),
      ...formRow('Sync Jackett’s indexers', enabled),
      el('span'),
      el('p', {
        className: 'muted small form-note',
        textContent:
          'Unticked and saved, every “(Jackett)” indexer is deleted here; the address and the API key are kept, so ticking it again brings them back.',
      }),
    ]),
    result,
    last,
    el('div', { className: 'toolbar' }, [
      button('Save', 'Save; when on, sync Jackett’s indexers now', save, 'primary'),
      button('Get API key from Jackett', 'Read the API key from Jackett (when it has no admin password)', fetchKey),
      button('Test', 'Check that Jackett answers with this address and key', test),
      jackett.enabled ? button('Sync now', 'Read Jackett’s indexers now', sync) : null,
    ]),
  ]);
}

/**
 * The download clients, and what happens to finished and failed downloads, each in its sub-tab (orch.md
 * decision 150).
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {string} sub the sub-tab shown: clients or handling
 */
async function clientsSettings(tabs, sub) {
  const open = (key) => {
    keepSubTab('clients', key);
    clientsSettings(tabs, key);
  };
  const subTabs = subTabBar(CLIENT_SUBTABS, sub, open, 'Download clients');
  if (sub === 'handling') {
    const form = await settingsForm(
      'Finished and failed downloads',
      'What Catasonarr does when a download ends.',
      '/api/v3/config/downloadclient',
      [
        {
          key: 'enableCompletedDownloadHandling',
          label: 'Import finished downloads',
          type: 'bool',
          tip: 'Move finished downloads into the series’ folders',
        },
        {
          key: 'autoRedownloadFailed',
          label: 'Search again after a failure',
          type: 'bool',
          tip: 'Blocklist a failed release and search for another',
        },
        {
          key: 'autoRedownloadFailedFromInteractiveSearch',
          label: '… also when grabbed by hand',
          type: 'bool',
          tip: 'Search again even for a release grabbed in the interactive search',
        },
      ],
    );
    settingsView(tabs, subTabs, form);
    onChange = null; // not while its boxes are being changed
    return;
  }
  const [clients, schema, tags] = await Promise.all([
    api('GET', '/api/v3/downloadclient'),
    api('GET', '/api/v3/downloadclient/schema'),
    api('GET', '/api/v3/tag'),
  ]);
  const value = (c, name) => (c.fields.find((f) => f.name === name) || {}).value;
  const rows = clients.map((c) =>
    el('tr', {}, [
      el('td', { textContent: c.name }),
      el('td', { textContent: c.implementationName }),
      el('td', { textContent: `${value(c, 'useSsl') ? 'https' : 'http'}://${value(c, 'host')}:${value(c, 'port')}` }),
      el('td', { textContent: `Category ${value(c, 'tvCategory')}` }),
      el('td', {}, [
        el('span', { className: `badge ${c.enable ? 'on' : ''}`, textContent: c.enable ? 'Enabled' : 'Off' }),
      ]),
      el('td', { className: 'actions' }, [
        button('Edit', 'Change this client', () => providerDialog('downloadclient', c, tags, [])),
        button(
          'Delete',
          'Delete this client; asks first',
          () => deleteAfterAsking(`/api/v3/downloadclient/${c.id}`, c.name),
          'danger',
        ),
      ]),
    ]),
  );
  const actions = el(
    'div',
    { className: 'toolbar' },
    schema.map((s) =>
      button(`Add ${s.implementationName}`, `Add a ${s.implementationName} client`, () =>
        providerDialog('downloadclient', { ...s, name: s.implementationName }, tags, []),
      ),
    ),
  );
  const body = el('section', {}, [
    el('h2', { textContent: 'Download clients' }),
    el('p', {
      className: 'muted',
      textContent:
        'Catasonarr only touches the torrents of its own category (catasonarr), so it lives next to Sonarr in the same client.',
    }),
    rows.length
      ? el('table', {}, [el('tbody', {}, rows)])
      : el('p', { className: 'empty', textContent: 'No download clients yet.' }),
  ]);
  settingsView(tabs, subTabs, body, actions);
  onChange = (change) => {
    if (change.entity === 'downloadclient' && !document.querySelector('dialog[open]')) {
      redraw(() => clientsSettings(tabs, sub));
    }
  };
}

/**
 * Edits a release profile, a delay profile or a remote path mapping in a dialog.
 *
 * @param {string} path e.g. /api/v3/releaseprofile
 * @param {object} item the item (id 0 for a new one)
 * @param {string} title the dialog's title
 * @param {Array<[string, string, HTMLElement, (control: HTMLElement) => any]>} fields key, label, control, reader
 */
function itemDialog(path, item, title, fields) {
  const save = async () => {
    const body = { ...item };
    fields.forEach(([key, , control, read]) => {
      body[key] = read(control);
    });
    try {
      await api(item.id ? 'PUT' : 'POST', item.id ? `${path}/${item.id}` : path, body);
      dialog.close();
      toast('Saved');
      route();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const dialog = modal(title, [
    el(
      'div',
      { className: 'form' },
      fields.flatMap(([, label, control]) => formRow(label, control)),
    ),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Close without saving', () => dialog.close()),
      button('Save', 'Save it', save, 'primary'),
    ]),
  ]);
}

/**
 * Release and delay profiles, and remote path mappings, each in its sub-tab (orch.md decision 150).
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {string} sub the sub-tab shown: release, delay or mappings
 */
async function profilesSettings(tabs, sub) {
  const open = (key) => {
    keepSubTab('profiles', key);
    profilesSettings(tabs, key);
  };
  const [release, delay, mappings, tags] = await Promise.all([
    api('GET', '/api/v3/releaseprofile'),
    api('GET', '/api/v3/delayprofile'),
    api('GET', '/api/v3/remotepathmapping'),
    api('GET', '/api/v3/tag'),
  ]);
  const tagNames = (ids) =>
    (ids || [])
      .map((id) => (tags.find((t) => t.id === id) || {}).label)
      .filter(Boolean)
      .join(', ') || 'every series';
  const lines = (c) =>
    c.value
      .split('\n')
      .map((t) => t.trim())
      .filter(Boolean);
  const tagsField = (chosen) => {
    const picker = tagPicker(tags, chosen);
    picker.node.value = picker.value;
    return picker.node;
  };
  const editRelease = (p) =>
    itemDialog('/api/v3/releaseprofile', p, p.id ? `Edit ${p.name || 'release profile'}` : 'Add a release profile', [
      ['name', 'Name', textField(p.name, 'A name, for you'), (c) => c.value],
      ['enabled', 'Enabled', tickBox(p.enabled !== false, 'Use this profile'), (c) => c.checked],
      [
        'required',
        'Must contain',
        el('textarea', {
          value: (p.required || []).join('\n'),
          rows: 3,
          tip: 'One term or /regex/ per line: a release needs one of them',
        }),
        lines,
      ],
      [
        'ignored',
        'Must not contain',
        el('textarea', {
          value: (p.ignored || []).join('\n'),
          rows: 3,
          tip: 'One term or /regex/ per line: a release with any is rejected',
        }),
        lines,
      ],
      ['tags', 'Tags', tagsField(p.tags), (c) => c.value()],
    ]);
  const editDelay = (p) =>
    itemDialog('/api/v3/delayprofile', p, p.id ? 'Edit the delay profile' : 'Add a delay profile', [
      [
        'torrentDelay',
        'Torrent delay (minutes)',
        textField(p.torrentDelay || 0, 'Wait this long after a release appears, for a better one', {
          type: 'number',
          size: 8,
        }),
        (c) => Number(c.value),
      ],
      [
        'bypassIfHighestQuality',
        'Skip the wait for the best quality',
        tickBox(p.bypassIfHighestQuality, 'Grab at once a release of the profile’s best quality'),
        (c) => c.checked,
      ],
      [
        'bypassIfAboveCustomFormatScore',
        'Skip the wait above a score',
        tickBox(p.bypassIfAboveCustomFormatScore, 'Grab at once a release with a custom format score high enough'),
        (c) => c.checked,
      ],
      [
        'minimumCustomFormatScore',
        'Minimum score',
        textField(p.minimumCustomFormatScore || 0, 'The score that skips the wait', { type: 'number', size: 8 }),
        (c) => Number(c.value),
      ],
      ...(p.id === 1 ? [] : [['tags', 'Tags', tagsField(p.tags), (c) => c.value()]]),
    ]);
  const editMapping = (m) =>
    itemDialog('/api/v3/remotepathmapping', m, m.id ? 'Edit the mapping' : 'Add a remote path mapping', [
      ['host', 'Host', textField(m.host, 'The download client’s host, as in its settings'), (c) => c.value.trim()],
      [
        'remotePath',
        'Remote path',
        textField(m.remotePath, 'The folder as the client sees it, e.g. /downloads/'),
        (c) => c.value.trim(),
      ],
      [
        'localPath',
        'Local path',
        textField(m.localPath, 'The same folder as Catasonarr sees it'),
        (c) => c.value.trim(),
      ],
    ]);
  const table = (rows, empty) =>
    rows.length ? el('table', {}, [el('tbody', {}, rows)]) : el('p', { className: 'empty', textContent: empty });
  const sections = {
    release: () =>
      el('section', {}, [
        el('h2', { textContent: 'Release profiles' }),
        el('p', { className: 'muted', textContent: 'Terms a release must or must not have, per tag.' }),
        table(
          release.map((p) =>
            el('tr', {}, [
              el('td', { textContent: p.name || '(no name)' }),
              el('td', {
                textContent: `Must: ${(p.required || []).join(', ') || '—'} · Not: ${(p.ignored || []).join(', ') || '—'}`,
              }),
              el('td', { textContent: tagNames(p.tags) }),
              el('td', {}, [
                el('span', { className: `badge ${p.enabled ? 'on' : ''}`, textContent: p.enabled ? 'On' : 'Off' }),
              ]),
              el('td', { className: 'actions' }, [
                button('Edit', 'Change this profile', () => editRelease(p)),
                button(
                  'Delete',
                  'Delete this profile; asks first',
                  () => deleteAfterAsking(`/api/v3/releaseprofile/${p.id}`, p.name || 'the profile'),
                  'danger',
                ),
              ]),
            ]),
          ),
          'No release profiles.',
        ),
        el('div', { className: 'toolbar' }, [
          button(
            'Add',
            'Add a release profile',
            () => editRelease({ id: 0, enabled: true, required: [], ignored: [], indexerId: 0, tags: [] }),
            'primary',
          ),
        ]),
      ]),
    delay: () =>
      el('section', {}, [
        el('h2', { textContent: 'Delay profiles' }),
        el('p', {
          className: 'muted',
          textContent: 'How long to wait for a better release; the first one whose tags match wins, the default last.',
        }),
        table(
          delay.map((p, i) =>
            el('tr', {}, [
              el('td', { textContent: `${p.torrentDelay} min` }),
              el('td', {
                textContent: [
                  p.bypassIfHighestQuality ? 'not for the best quality' : '',
                  p.bypassIfAboveCustomFormatScore ? `not above ${p.minimumCustomFormatScore}` : '',
                ]
                  .filter(Boolean)
                  .join(', '),
              }),
              el('td', { textContent: p.id === 1 ? 'default' : tagNames(p.tags) }),
              el('td', { className: 'actions' }, [
                p.id !== 1 && i > 0
                  ? button('↑', 'Check this profile before the one above', async () => {
                      try {
                        const above = delay[i - 2];
                        await api('PUT', `/api/v3/delayprofile/reorder/${p.id}${above ? `?after=${above.id}` : ''}`);
                        route();
                      } catch (e) {
                        toast(e.message, true);
                      }
                    })
                  : null,
                button('Edit', 'Change this profile', () => editDelay(p)),
                p.id === 1
                  ? null
                  : button(
                      'Delete',
                      'Delete this profile; asks first',
                      () => deleteAfterAsking(`/api/v3/delayprofile/${p.id}`, 'the delay profile'),
                      'danger',
                    ),
              ]),
            ]),
          ),
          'No delay profiles.',
        ),
        el('div', { className: 'toolbar' }, [
          button(
            'Add',
            'Add a delay profile for some tags',
            () =>
              editDelay({
                id: 0,
                enableUsenet: false,
                enableTorrent: true,
                preferredProtocol: 'torrent',
                usenetDelay: 0,
                torrentDelay: 0,
                tags: [],
              }),
            'primary',
          ),
        ]),
      ]),
    mappings: () =>
      el('section', {}, [
        el('h2', { textContent: 'Remote path mappings' }),
        el('p', {
          className: 'muted',
          textContent: 'When a client sees its downloads under another path than Catasonarr does.',
        }),
        table(
          mappings.map((m) =>
            el('tr', {}, [
              el('td', { textContent: m.host }),
              el('td', { textContent: `${m.remotePath} → ${m.localPath}` }),
              el('td', { className: 'actions' }, [
                button('Edit', 'Change this mapping', () => editMapping(m)),
                button(
                  'Delete',
                  'Delete this mapping; asks first',
                  () => deleteAfterAsking(`/api/v3/remotepathmapping/${m.id}`, 'the mapping'),
                  'danger',
                ),
              ]),
            ]),
          ),
          'No mappings: the clients see /downloads as Catasonarr does.',
        ),
        el('div', { className: 'toolbar' }, [
          button(
            'Add',
            'Add a remote path mapping',
            () => editMapping({ id: 0, host: '', remotePath: '', localPath: '' }),
            'primary',
          ),
        ]),
      ]),
  };
  settingsView(tabs, subTabBar(PROFILE_SUBTABS, sub, open, 'Profiles'), sections[sub]());
  onChange = (change) => {
    if (
      ['releaseprofile', 'delayprofile', 'remotepathmapping'].includes(change.entity) &&
      !document.querySelector('dialog[open]')
    ) {
      redraw(() => profilesSettings(tabs, sub));
    }
  };
}

/**
 * Media management: the naming of episode files and folders, importing, and the quality profiles, each in its
 * sub-tab (orch.md decision 150).
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {string} sub the sub-tab shown: naming, importing or quality
 */
async function mediaSettings(tabs, sub) {
  const open = (key) => {
    keepSubTab('media', key);
    mediaSettings(tabs, key);
  };
  const subTabs = subTabBar(MEDIA_SUBTABS, sub, open, 'Media management');
  onChange = null; // the forms are not drawn again while they are being changed
  if (sub === 'quality') {
    await qualityProfilesSettings(tabs, subTabs, () => mediaSettings(tabs, sub));
    return;
  }
  if (sub === 'formats') {
    await customFormatsSettings(tabs, subTabs, () => mediaSettings(tabs, sub));
    return;
  }
  if (sub === 'qualities') {
    await qualitiesSettings(tabs, subTabs);
    return;
  }
  const forms = {
    naming: () =>
      settingsForm(
        'Episode naming',
        'Sonarr’s tokens, e.g. {Series Title} - S{season:00}E{episode:00} - {Episode Title} {Quality Full}.',
        '/api/v3/config/naming',
        [
          {
            key: 'renameEpisodes',
            label: 'Rename episodes',
            type: 'bool',
            tip: 'Name imported files with the formats below; off keeps the release’s name',
          },
          {
            key: 'standardEpisodeFormat',
            label: 'Standard episode format',
            type: 'text',
            tip: 'The name of a standard series’ episode file',
          },
          {
            key: 'dailyEpisodeFormat',
            label: 'Daily episode format',
            type: 'text',
            tip: 'The name of a daily series’ episode file',
          },
          {
            key: 'animeEpisodeFormat',
            label: 'Anime episode format',
            type: 'text',
            tip: 'The name of an anime episode file',
          },
          {
            key: 'multiEpisodeStyle',
            label: 'Multi-episode style',
            type: 'select',
            tip: 'How a file of several episodes is numbered',
            options: [
              [0, 'Extend: S01E01-02-03'],
              [1, 'Duplicate: S01E01.S01E02'],
              [2, 'Repeat: S01E01E02E03'],
              [3, 'Scene: S01E01-E02-E03'],
              [4, 'Range: S01E01-03'],
              [5, 'Prefixed range: S01E01-E03'],
            ],
          },
          {
            key: 'seriesFolderFormat',
            label: 'Series folder format',
            type: 'text',
            tip: 'The name of a new series’ folder',
          },
          {
            key: 'seasonFolderFormat',
            label: 'Season folder format',
            type: 'text',
            tip: 'The name of a season’s folder',
          },
          {
            key: 'specialsFolderFormat',
            label: 'Specials folder format',
            type: 'text',
            tip: 'The name of the specials’ folder',
          },
          {
            key: 'replaceIllegalCharacters',
            label: 'Replace illegal characters',
            type: 'bool',
            tip: 'Replace characters a file name cannot hold; off deletes them',
          },
          {
            key: 'colonReplacementFormat',
            label: 'Colon replacement',
            type: 'select',
            tip: 'What a colon in a title becomes',
            options: [
              [0, 'Delete'],
              [1, 'Dash'],
              [2, 'Space dash'],
              [3, 'Space dash space'],
              [4, 'Smart'],
              [5, 'Custom'],
            ],
          },
          {
            key: 'customColonReplacementFormat',
            label: 'Custom colon replacement',
            type: 'text',
            tip: 'With Custom, what a colon becomes',
          },
        ],
        // A new naming renames nothing by itself: it offers to show what a rename would change (decision 147)
        (before, after) => {
          const formats = [
            'renameEpisodes',
            'standardEpisodeFormat',
            'dailyEpisodeFormat',
            'animeEpisodeFormat',
            'multiEpisodeStyle',
            'replaceIllegalCharacters',
            'colonReplacementFormat',
          ];
          const folders = ['seriesFolderFormat', 'seasonFolderFormat', 'specialsFolderFormat'];
          if ([...formats, ...folders].some((k) => before[k] !== after[k])) {
            Object.assign(before, after);
            namingChanged();
          }
        },
      ),
    importing: () =>
      settingsForm(
        'Importing',
        'What happens when files are imported, replaced or go missing.',
        '/api/v3/config/mediamanagement',
        [
          {
            key: 'recycleBin',
            label: 'Recycle bin',
            type: 'text',
            tip: 'Where replaced and deleted files go (/data/.recycle); empty deletes them at once',
          },
          {
            key: 'recycleBinCleanupDays',
            label: 'Recycle bin days',
            type: 'number',
            tip: 'Days a file stays in the recycle bin; 0 keeps it for ever',
          },
          {
            key: 'downloadPropersAndRepacks',
            label: 'Propers and repacks',
            type: 'select',
            tip: 'Whether a proper or repack replaces the file',
            options: [
              ['preferAndUpgrade', 'Prefer and upgrade'],
              ['doNotUpgrade', 'Do not upgrade automatically'],
              ['doNotPrefer', 'Do not prefer'],
            ],
          },
          {
            key: 'episodeTitleRequired',
            label: 'Episode title required',
            type: 'select',
            tip: 'Wait for the episode’s title before importing (for 48 h after it airs)',
            options: [
              ['always', 'Always'],
              ['bulkSeasonReleases', 'Only for bulk season releases'],
              ['never', 'Never'],
            ],
          },
          {
            key: 'importExtraFiles',
            label: 'Import extra files',
            type: 'bool',
            tip: 'Import the subtitles and other files next to the episode',
          },
          {
            key: 'extraFileExtensions',
            label: 'Extra file extensions',
            type: 'text',
            tip: 'Which extras, separated by commas, e.g. srt,ass,nfo',
          },
          {
            key: 'skipFreeSpaceCheckWhenImporting',
            label: 'Skip the free space check',
            type: 'bool',
            tip: 'Import even when the disk looks full',
          },
          {
            key: 'minimumFreeSpaceWhenImporting',
            label: 'Minimum free space (MB)',
            type: 'number',
            tip: 'Do not import when less than this would be left',
          },
          {
            key: 'autoUnmonitorPreviouslyDownloadedEpisodes',
            label: 'Unmonitor deleted episodes',
            type: 'bool',
            tip: 'Stop looking for an episode whose file was deleted outside Catasonarr',
          },
          {
            key: 'createEmptySeriesFolders',
            label: 'Create empty series folders',
            type: 'bool',
            tip: 'Create a series’ folder at the rescan, even with no files',
          },
          {
            key: 'deleteEmptyFolders',
            label: 'Delete empty folders',
            type: 'bool',
            tip: 'Delete empty season folders at the rescan',
          },
        ],
      ),
  };
  settingsView(tabs, subTabs, await forms[sub]());
}

// ── Custom formats (orch.md decision 151) ────────────────────────────────────

/**
 * A condition in a few words, for the list: e.g. Release Title \bx265\b, or not Source Web.
 *
 * @param {object} c Sonarr's condition
 * @returns {string} the words
 */
function conditionText(c) {
  const fields = c.fields || [];
  const value = fields.find((f) => f.name === 'value');
  let shown = '';
  if (c.implementation === 'SizeSpecification') {
    const min = fields.find((f) => f.name === 'min');
    const max = fields.find((f) => f.name === 'max');
    shown = `${min ? min.value : 0}–${max ? max.value : 0} GB`;
  } else if (value && value.selectOptions) {
    const option = value.selectOptions.find((o) => o.value === Number(value.value));
    shown = option ? option.name : String(value.value);
  } else if (value) {
    shown = String(value.value);
  }
  const except = fields.find((f) => f.name === 'exceptLanguage' && f.value) ? 'except ' : '';
  return `${c.negate ? 'not ' : ''}${c.required ? 'must ' : ''}${c.implementationName} ${except}${shown}`.trim();
}

/**
 * The custom formats, in Media management (orch.md decision 151), as Sonarr's Settings → Custom Formats: each with
 * its conditions, whether it goes into file names and the points each profile gives it; Add, Import JSON…, and on
 * each Edit, Clone, Export and Delete. Each change sends its customformat event; a change to one a profile scores
 * grades those profiles' files again.
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {HTMLElement} subTabs Media management's sub-tabs
 * @param {function(): Promise<void>} again draws this sub-tab again
 */
async function customFormatsSettings(tabs, subTabs, again) {
  const [formats, schema, profiles, managed] = await Promise.all([
    api('GET', '/api/v3/customformat'),
    api('GET', '/api/v3/customformat/schema'),
    api('GET', '/api/v3/qualityprofile'),
    api('GET', '/api/v1/recyclarr/managed'),
  ]);
  const scoredIn = (f) =>
    profiles
      .map((p) => [p, (p.formatItems || []).find((i) => i.format === f.id)])
      .filter(([, i]) => i && i.score !== 0)
      .map(([p, i]) => `${p.name} ${signed(i.score)}`);
  const rows = formats
    .slice()
    .sort((a, b) => a.name.localeCompare(b.name))
    .map((f) => {
      const scores = scoredIn(f);
      return el('tr', {}, [
        el('td', { textContent: f.name }),
        el('td', { className: 'muted', textContent: (f.specifications || []).map(conditionText).join(' · ') }),
        el('td', {
          textContent: f.includeCustomFormatWhenRenaming ? 'In file names' : '',
          tip: 'Its name goes into {Custom Formats} in the episode file names',
        }),
        el('td', {
          className: scores.length ? '' : 'muted',
          textContent: scores.length ? scores.join(', ') : 'no points in any profile',
          tip: 'The points each quality profile gives it (Quality profiles → Edit → Custom formats)',
        }),
        el('td', {}, [
          f.trashId
            ? el('span', {
                className: 'badge',
                textContent: 'TRaSH',
                tip: `In the TRaSH Guides (trash_id ${f.trashId}): it goes to recyclarr.yml`,
              })
            : el('span', {
                className: 'badge off',
                textContent: 'own',
                tip: 'Not in the TRaSH Guides (or not matched yet): it goes to catasonarr.yml',
              }),
        ]),
        el('td', {}, [recyclarrMark('customformat', f, managed.formats.includes(f.id), again)]),
        el('td', { className: 'actions' }, [
          button('Edit', 'Change this custom format', () => customFormatDialog(f, schema, again)),
          button('Clone', 'A new custom format, the same as this one', () =>
            customFormatDialog({ ...structuredClone(f), id: 0, name: `${f.name} (copy)`, trashId: '' }, schema, again),
          ),
          button('Export', 'Its JSON, as Sonarr exports it (TRaSH Guides take the same)', () => exportFormatDialog(f)),
          button(
            'Delete',
            'Delete this custom format and its points in every profile; asks first',
            () => deleteAfterAsking(`/api/v3/customformat/${f.id}`, `the custom format ${f.name}`),
            'danger',
          ),
        ]),
      ]);
    });
  const empty = { id: 0, name: '', includeCustomFormatWhenRenaming: false, specifications: [] };
  const actions = el('div', { className: 'toolbar' }, [
    button('Add custom format', 'A new custom format, with its conditions', () =>
      customFormatDialog(empty, schema, again),
    ),
    button('Import JSON…', 'Paste a custom format’s JSON, from Sonarr’s Export or the TRaSH Guides', () =>
      customFormatDialog(empty, schema, again, true),
    ),
    button(
      'Match with TRaSH',
      'Give each custom format without a trash_id the one of the TRaSH Guides’ format of the same name (case ignored)',
      async (e) => {
        const b = e.currentTarget;
        b.disabled = true;
        b.textContent = 'Reading the TRaSH Guides…';
        try {
          const m = await api('POST', '/api/v1/customformat/trash/match');
          const found = Object.keys(m.matched).length;
          toast(
            found || m.unmatched.length
              ? `${found} matched${m.unmatched.length ? `; not in the TRaSH Guides: ${m.unmatched.join(', ')}` : ''}`
              : 'Every custom format has its trash_id already',
          );
          await again();
        } catch (err) {
          toast(err.message, true);
          b.disabled = false;
          b.textContent = 'Match with TRaSH';
        }
      },
    ),
  ]);
  const body = el('section', {}, [
    el('h2', { textContent: 'Custom formats' }),
    el('p', {
      className: 'muted',
      textContent:
        'A custom format is a set of conditions a release or a file meets or not. Each quality profile gives it points; a release’s score is the sum of the points of the formats it meets.',
    }),
    rows.length
      ? el('table', {}, [el('tbody', {}, rows)])
      : el('p', { className: 'empty', textContent: 'No custom formats yet: add one, or import its JSON.' }),
  ]);
  settingsView(tabs, subTabs, body, actions);
  onChange = (change) => {
    if (
      ['customformat', 'qualityprofile', 'import'].includes(change.entity) &&
      !document.querySelector('dialog[open]')
    ) {
      redraw(again);
    }
  };
}

/**
 * A custom format as Sonarr exports it: each condition's fields as one object, as the TRaSH Guides publish them.
 *
 * @param {object} f Sonarr's custom format
 * @returns {object} the JSON
 */
function exportedFormat(f) {
  return {
    name: f.name,
    includeCustomFormatWhenRenaming: f.includeCustomFormatWhenRenaming,
    specifications: (f.specifications || []).map((c) => ({
      name: c.name,
      implementation: c.implementation,
      negate: c.negate,
      required: c.required,
      fields: Object.fromEntries((c.fields || []).map((x) => [x.name, x.value])),
    })),
  };
}

/**
 * Shows a custom format's JSON, to copy.
 *
 * @param {object} f Sonarr's custom format
 */
function exportFormatDialog(f) {
  const text = JSON.stringify(exportedFormat(f), null, 2);
  const area = el('textarea', { className: 'json', rows: 18, readOnly: true, value: text, 'aria-label': 'JSON' });
  const dialog = modal(`Export ${f.name}`, [
    area,
    el('div', { className: 'browser-actions' }, [
      button('Copy', 'Copy the JSON', async () => {
        try {
          await navigator.clipboard.writeText(text);
          toast('Copied');
        } catch {
          area.select();
          toast('Select and copy it by hand', true);
        }
      }),
      button('Close', 'Close', () => dialog.close()),
    ]),
  ]);
}

/**
 * A custom format from pasted JSON (Sonarr's export or the TRaSH Guides), its conditions made from the schema.
 *
 * @param {string} text the JSON
 * @param {Array<object>} schema Sonarr's condition templates
 * @returns {object} the format, as Sonarr's API takes it
 */
function importedFormat(text, schema) {
  const json = JSON.parse(text);
  const unknown = [];
  const specifications = (json.specifications || []).flatMap((c) => {
    const template = schema.find((t) => t.implementation === c.implementation);
    if (!template) {
      unknown.push(c.implementation);
      return [];
    }
    const given = Array.isArray(c.fields) ? Object.fromEntries(c.fields.map((x) => [x.name, x.value])) : c.fields || {};
    return [
      {
        ...structuredClone(template),
        name: c.name || template.implementationName,
        negate: Boolean(c.negate),
        required: Boolean(c.required),
        fields: template.fields.map((x) => ({ ...x, value: x.name in given ? given[x.name] : x.value })),
      },
    ];
  });
  if (unknown.length) {
    throw new Error(`Conditions Catasonarr does not know: ${[...new Set(unknown)].join(', ')}`);
  }
  return {
    name: json.name || '',
    includeCustomFormatWhenRenaming: Boolean(json.includeCustomFormatWhenRenaming),
    specifications,
    trashId: typeof json.trash_id === 'string' ? json.trash_id : '',
  };
}

/**
 * One field of a condition, as its type asks: an expression, a choice, a number or a box.
 *
 * @param {object} x Sonarr's field
 * @returns {HTMLElement} the input
 */
function conditionField(x) {
  if (x.type === 'select') {
    const choice = select(
      (x.selectOptions || []).map((o) => [o.value, o.name]),
      Number(x.value),
      { 'aria-label': x.label, onchange: (e) => (x.value = Number(e.target.value)) },
    );
    return el('label', {}, [`${x.label} `, choice]);
  }
  if (x.type === 'checkbox') {
    const box = tickBox(Boolean(x.value), x.label);
    box.addEventListener('change', () => (x.value = box.checked));
    return el('label', {}, [box, ` ${x.label}`]);
  }
  if (x.type === 'number') {
    const n = textField(x.value ?? 0, `${x.label}${x.unit ? ` (${x.unit})` : ''}`, {
      type: 'number',
      step: x.isFloat ? 'any' : '1',
      size: 6,
      oninput: (e) => (x.value = Number(e.target.value)),
    });
    return el('label', {}, [`${x.label} `, n, x.unit ? ` ${x.unit}` : '']);
  }
  const t = textField(x.value ?? '', 'A regular expression, as Sonarr’s (.NET), matched without case', {
    size: 34,
    'aria-label': x.label,
    oninput: (e) => (x.value = e.target.value),
  });
  return el('label', { className: 'condition-expression' }, [`${x.label} `, t]);
}

/**
 * Edits a custom format (orch.md decision 151): its name, whether it goes into file names, and its conditions, each
 * with its name, its value, Negate and Required, as Sonarr's: the format applies when every required condition
 * matches and, of each kind, at least one. Import JSON fills it from a paste; Save sends it through Sonarr's API.
 *
 * @param {object} format the format (id 0 for a new one)
 * @param {Array<object>} schema Sonarr's condition templates
 * @param {function(): Promise<void>} done draws the list again
 * @param {boolean} [importFirst] open with the paste box
 */
function customFormatDialog(format, schema, done, importFirst = false) {
  const f = structuredClone(format);
  const name = textField(f.name, 'A name, different from the other custom formats’');
  const renaming = tickBox(f.includeCustomFormatWhenRenaming, 'Put its name into {Custom Formats} in file names');
  const trashHolder = el('span', { className: 'trash-id' });
  const drawTrash = () => {
    trashHolder.replaceChildren(
      ...(f.trashId
        ? [
            el('code', { textContent: f.trashId, tip: 'Its id in the TRaSH Guides: recyclarr.yml names it so' }),
            button('Clear', 'Forget this trash_id: the format goes to catasonarr.yml until matched again', () => {
              f.trashId = '';
              drawTrash();
            }),
          ]
        : [
            el('span', {
              className: 'muted small',
              textContent: 'none: Match with TRaSH finds it by the name; without one it goes to catasonarr.yml',
            }),
          ]),
    );
  };
  drawTrash();
  const list = el('div', { className: 'conditions' });
  const draw = () => {
    list.replaceChildren(
      ...(f.specifications.length
        ? f.specifications.map((c, i) => {
            const cname = textField(c.name, 'The condition’s name', {
              size: 18,
              'aria-label': 'Condition name',
              oninput: (e) => (c.name = e.target.value),
            });
            const negate = tickBox(c.negate, 'Negate: the condition is met when this does not match');
            negate.addEventListener('change', () => (c.negate = negate.checked));
            const required = tickBox(c.required, 'Required: the format applies only when this matches');
            required.addEventListener('change', () => (c.required = required.checked));
            return el('div', { className: 'condition' }, [
              el('div', { className: 'condition-head' }, [
                el('strong', { textContent: c.implementationName }),
                cname,
                el('label', {}, [negate, ' Negate']),
                el('label', {}, [required, ' Required']),
                button(
                  '✕',
                  'Remove this condition',
                  () => {
                    f.specifications.splice(i, 1);
                    draw();
                  },
                  'danger',
                ),
              ]),
              el('div', { className: 'condition-fields' }, (c.fields || []).map(conditionField)),
            ]);
          })
        : [el('p', { className: 'muted', textContent: 'No conditions yet: add one below.' })]),
    );
  };
  draw();
  const kind = select(
    schema.map((t) => [t.implementation, t.implementationName]),
    schema.length ? schema[0].implementation : '',
    { 'aria-label': 'Kind of condition' },
  );
  const add = button('Add condition', 'Add a condition of the kind chosen', () => {
    const template = schema.find((t) => t.implementation === kind.value);
    f.specifications.push({ ...structuredClone(template), name: template.implementationName });
    draw();
  });
  const paste = el('textarea', {
    className: 'json',
    rows: 8,
    placeholder: '{ "name": "x265", "specifications": [ … ] }',
    'aria-label': 'Custom format JSON',
  });
  const importBox = el('details', { className: 'import-json', open: importFirst }, [
    el('summary', { textContent: 'Import JSON', tip: 'Paste Sonarr’s Export or a TRaSH Guides custom format' }),
    paste,
    button('Fill in', 'Replace what is in this dialog with the JSON pasted', () => {
      try {
        const imported = importedFormat(paste.value, schema);
        name.value = imported.name;
        renaming.checked = imported.includeCustomFormatWhenRenaming;
        f.specifications = imported.specifications;
        if (imported.trashId) {
          f.trashId = imported.trashId;
          drawTrash();
        }
        draw();
        toast(`${imported.specifications.length} conditions filled in: check them and Save`);
      } catch (e) {
        toast(`Not imported: ${e.message}`, true);
      }
    }),
  ]);
  const save = async () => {
    const body = {
      ...f,
      name: name.value.trim(),
      includeCustomFormatWhenRenaming: renaming.checked,
      trashId: f.trashId || '',
    };
    try {
      await api(f.id ? 'PUT' : 'POST', f.id ? `/api/v3/customformat/${f.id}` : '/api/v3/customformat', body);
      dialog.close();
      toast(`${body.name} saved`);
      await done();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const dialog = modal(
    f.id ? `Edit ${f.name}` : 'Add a custom format',
    [
      el('div', { className: 'form' }, [
        ...formRow('Name', name),
        ...formRow('Include in file names', renaming),
        ...formRow('TRaSH Guides id', trashHolder),
      ]),
      importBox,
      el('h3', { textContent: 'Conditions' }),
      el('p', {
        className: 'muted small',
        textContent:
          'It applies when every Required condition matches and, of each kind, at least one condition does. Negate turns a condition around.',
      }),
      list,
      el('div', { className: 'toolbar' }, [kind, add]),
      el('div', { className: 'browser-actions' }, [
        button('Cancel', 'Close without saving', () => dialog.close()),
        button('Save', 'Save the custom format', save, 'primary'),
      ]),
    ],
    'quality-profile',
  );
}

// ── Qualities: sizes (decision 152) and which series have files of each (decision 151) ──

/**
 * The quality sizes, as Sonarr's Settings → Quality: MB per minute of episode, minimum, preferred and maximum, best
 * quality first; an empty maximum or preferred is unlimited. Save sends the changed ones.
 *
 * @param {Array<object>} definitions Sonarr's quality definitions
 * @param {function(): Promise<void>} done draws the sub-tab again
 * @returns {HTMLElement} the section
 */
function qualitySizes(definitions, done) {
  const rows = [...definitions].reverse().map((d) => {
    const field = (value, tip) =>
      textField(value ?? '', tip, { type: 'number', min: 0, step: 'any', size: 6, placeholder: 'unlimited' });
    const min = field(d.minSize ?? 0, `${d.title}: a release below this many MB per minute is refused`);
    const preferred = field(d.preferredSize, `${d.title}: releases nearest this size are preferred; empty: unlimited`);
    const max = field(d.maxSize, `${d.title}: a release above this many MB per minute is refused; empty: unlimited`);
    const hour = el('td', { className: 'muted small' });
    const show = () => {
      hour.textContent = max.value === '' ? 'no limit' : `60 min ≤ ${((Number(max.value) * 60) / 1024).toFixed(1)} GB`;
    };
    max.addEventListener('input', show);
    show();
    return {
      d,
      min,
      preferred,
      max,
      row: el('tr', {}, [
        el('td', { textContent: d.title }),
        el('td', {}, [min]),
        el('td', {}, [preferred]),
        el('td', {}, [max]),
        hour,
      ]),
    };
  });
  const number = (input) => (input.value === '' ? null : Number(input.value));
  const save = async () => {
    const changed = rows
      .map((r) => ({ ...r.d, minSize: number(r.min) ?? 0, preferredSize: number(r.preferred), maxSize: number(r.max) }))
      .filter((n, i) => {
        const d = rows[i].d;
        return (
          n.minSize !== (d.minSize ?? 0) ||
          n.preferredSize !== (d.preferredSize ?? null) ||
          n.maxSize !== (d.maxSize ?? null)
        );
      });
    if (!changed.length) {
      toast('Nothing changed');
      return;
    }
    try {
      await api('PUT', '/api/v3/qualitydefinition/update', changed);
      toast(`Sizes of ${changed.length === 1 ? changed[0].title : `${changed.length} qualities`} saved`);
      await done();
    } catch (e) {
      toast(e.message, true);
    }
  };
  return el('section', {}, [
    el('h2', { textContent: 'Sizes' }),
    el('p', {
      className: 'muted',
      textContent:
        'MB per minute of episode, as Sonarr’s: a release outside minimum and maximum is refused, and the one nearest the preferred size wins a tie. Recyclarr’s quality_definition syncs these.',
    }),
    el('table', { className: 'quality-sizes' }, [
      el('thead', {}, [
        el(
          'tr',
          {},
          ['Quality', 'Minimum', 'Preferred', 'Maximum', ''].map((t) => el('th', { textContent: t })),
        ),
      ]),
      el(
        'tbody',
        {},
        rows.map((r) => r.row),
      ),
    ]),
    el('div', { className: 'browser-actions' }, [button('Save sizes', 'Save the sizes changed', save, 'primary')]),
  ]);
}

/**
 * The quality sizes, then each quality with how many files and series have it; a quality's series in a list with
 * their scores.
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {HTMLElement} subTabs Media management's sub-tabs
 */
async function qualitiesSettings(tabs, subTabs) {
  const [all, profiles, definitions] = await Promise.all([
    api('GET', '/api/v1/series/scores'),
    api('GET', '/api/v3/qualityprofile'),
    api('GET', '/api/v3/qualitydefinition'),
  ]);
  const byQuality = new Map();
  all.forEach((sum) =>
    sum.qualities.forEach((q) => {
      const kept = byQuality.get(q.name) || { name: q.name, id: q.qualityId, files: 0, series: 0 };
      kept.files += q.files;
      kept.series += 1;
      byQuality.set(q.name, kept);
    }),
  );
  const rows = [...byQuality.values()]
    .sort((a, b) => b.files - a.files)
    .map((q) =>
      el('tr', {}, [
        el('td', {}, [el('span', { className: 'badge', textContent: q.name })]),
        el('td', { textContent: q.files === 1 ? '1 file' : `${q.files} files` }),
        el('td', {}, [
          el('button', {
            type: 'button',
            className: 'text-link',
            textContent: q.series === 1 ? '1 series' : `${q.series} series`,
            tip: 'The series with files in this quality, with their scores',
            onclick: () =>
              seriesListDialog(
                `Series with ${q.name}`,
                all.filter((sum) => sum.qualities.some((x) => x.name === q.name)),
                profiles,
                q.name,
              ),
          }),
        ]),
      ]),
    );
  const empty = all.filter((sum) => !sum.files).length;
  const again = () => qualitiesSettings(tabs, subTabs);
  const body = el('div', {}, [
    qualitySizes(definitions, again),
    el('section', {}, [
      el('h2', { textContent: 'Qualities on disk' }),
      el('p', {
        className: 'muted',
        textContent: `What the series have on disk, by quality${empty ? `; ${empty} series have no files yet` : ''}.`,
      }),
      rows.length
        ? el('table', {}, [el('tbody', {}, rows)])
        : el('p', { className: 'empty', textContent: 'No files yet.' }),
    ]),
  ]);
  settingsView(tabs, subTabs, body, null);
  onChange = (change) => {
    const editing = document.activeElement && document.activeElement.closest('.quality-sizes');
    if (
      ['episodefile', 'series', 'wanted', 'qualitydefinition'].includes(change.entity) &&
      !document.querySelector('dialog[open]') &&
      !editing
    ) {
      redraw(again);
    }
  };
}

// ── Quality profiles (orch.md decision 150) ──────────────────────────────────

/**
 * How many qualities a profile allows, a group's counted one by one.
 *
 * @param {object} p the profile
 * @returns {number} how many
 */
function allowedQualities(p) {
  return p.items.reduce((n, i) => n + (i.allowed ? (i.quality ? 1 : (i.items || []).length) : 0), 0);
}

/**
 * The quality profiles, in Media management (orch.md decision 150): each with its cutoff, how many qualities it
 * allows and how many series use it; Edit, Clone, and Delete while no series uses it; Add profile in the head.
 *
 * @param {HTMLElement} tabs the settings' tabs
 * @param {HTMLElement} subTabs Media management's sub-tabs
 * @param {function(): Promise<void>} again draws this sub-tab again
 */
async function qualityProfilesSettings(tabs, subTabs, again) {
  const [profiles, schema, series, chosen, managed] = await Promise.all([
    api('GET', '/api/v3/qualityprofile'),
    api('GET', '/api/v3/qualityprofile/schema'),
    api('GET', '/api/v3/series'),
    api('GET', '/api/v1/qualityprofile/default'),
    api('GET', '/api/v1/recyclarr/managed'),
  ]);
  const used = new Map();
  series.forEach((s) => used.set(s.qualityProfileId, (used.get(s.qualityProfileId) || 0) + 1));
  const makeDefault = async (p) => {
    try {
      await api('PUT', '/api/v1/qualityprofile/default', { id: p.id });
      toast(`${p.name} is now the default profile`);
      await again();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const rows = profiles.map((p) => {
    const users = used.get(p.id) || 0;
    const isDefault = p.id === chosen.id;
    const remove = button(
      'Delete',
      users
        ? `${users} series use this profile: give them another first`
        : isDefault
          ? 'This is the default profile: choose another default first'
          : 'Delete this profile; asks first',
      () => deleteAfterAsking(`/api/v3/qualityprofile/${p.id}`, `the quality profile ${p.name}`),
      'danger',
    );
    remove.disabled = users > 0 || isDefault;
    const star = isDefault
      ? el('span', {
          className: 'default-star on',
          textContent: '★',
          tip: 'The default profile: new series get it unless another is chosen, also when Seerr sends none',
        })
      : el('button', {
          type: 'button',
          className: 'default-star',
          textContent: '☆',
          'aria-label': `Make ${p.name} the default profile`,
          tip: 'Make this the default profile for new series',
          onclick: () => makeDefault(p),
        });
    return el('tr', {}, [
      el('td', {}, [star]),
      el('td', { textContent: p.name }),
      el('td', {}, [recyclarrMark('qualityprofile', p, managed.profiles.includes(p.id), again)]),
      el('td', { textContent: p.upgradeAllowed ? `Upgrades until ${cutoffName(p)}` : 'No upgrades' }),
      el('td', { textContent: `${allowedQualities(p)} qualities allowed` }),
      el('td', {}, [
        users
          ? el('button', {
              type: 'button',
              className: 'text-link',
              textContent: users === 1 ? '1 series' : `${users} series`,
              tip: 'The series of this profile, with their scores and qualities',
              onclick: async () =>
                seriesListDialog(
                  `Series of ${p.name}`,
                  await api('GET', `/api/v1/series/scores?profileId=${p.id}`),
                  profiles,
                ),
            })
          : el('span', { className: 'muted', textContent: 'no series' }),
      ]),
      el('td', { className: 'actions' }, [
        button('Edit', 'Change this profile', () => qualityProfileDialog(p, again)),
        button('Clone', 'A new profile, the same as this one', () =>
          qualityProfileDialog({ ...structuredClone(p), id: 0, name: `${p.name} (copy)` }, again),
        ),
        // A <span> keeps the tooltip of a disabled button
        el('span', { tip: remove.dataset.tip }, [remove]),
      ]),
    ]);
  });
  const fallback = profiles.find((p) => p.id === chosen.id);
  const others = series.filter((s) => s.qualityProfileId !== chosen.id);
  const apply = button(
    'Apply the default…',
    fallback
      ? `Give series the default profile, ${fallback.name}: you choose which; asks first`
      : 'There is no default profile',
    () => applyDefaultDialog(fallback, others, profiles, again),
  );
  apply.disabled = !fallback || !others.length;
  const actions = el('div', { className: 'toolbar' }, [
    button(
      'Add profile',
      'A new profile: every quality, none allowed yet',
      () => qualityProfileDialog({ ...schema, id: 0, name: '' }, again),
      'primary',
    ),
    el('span', { tip: apply.dataset.tip }, [apply]),
    button('Export YAML', 'recyclarr.yml and catasonarr.yml of the profiles and custom formats marked Recyclarr', () =>
      exportYamlDialog(),
    ),
    button('Import YAML…', 'Apply recyclarr.yml and catasonarr.yml, pasted or from files', () =>
      importYamlDialog(again),
    ),
  ]);
  const body = el('section', {}, [
    el('h2', { textContent: 'Quality profiles' }),
    el('p', {
      className: 'muted',
      textContent:
        'Which qualities a series wants, best first; with upgrades, a file is replaced by a better release until it reaches the cutoff (Upgrade until) and the custom formats’ score. A change grades the files of its series again in the background (Wanted → Cutoff unmet). ★ is the profile new series get unless another is chosen.',
    }),
    rows.length
      ? el('table', {}, [el('tbody', {}, rows)])
      : el('p', { className: 'empty', textContent: 'No quality profiles.' }),
  ]);
  settingsView(tabs, subTabs, body, actions);
  onChange = (change) => {
    if (['qualityprofile', 'customformat', 'series', 'import'].includes(change.entity)) {
      if (!document.querySelector('dialog[open]')) {
        redraw(again);
      }
    }
  };
}

// ── recyclarr.yml and catasonarr.yml (orch.md decision 152) ───────────────────

/**
 * Whether a profile or a custom format is Recyclarr's: what recyclarr.yml (and catasonarr.yml, for profiles) is
 * exported with. Marked by itself when Recyclarr or an import of recyclarr.yml creates or changes it; a click
 * changes it.
 *
 * @param {string} kind qualityprofile or customformat
 * @param {object} item the profile or format
 * @param {boolean} on whether it is marked
 * @param {function(): Promise<void>} done draws the list again
 * @returns {HTMLElement} the button
 */
function recyclarrMark(kind, item, on, done) {
  return el('button', {
    type: 'button',
    className: on ? 'badge recyclarr-mark' : 'badge off recyclarr-mark',
    textContent: on ? 'Recyclarr' : 'local',
    tip: on
      ? 'Recyclarr’s: it goes to the exported recyclarr.yml. Click: only Catasonarr’s'
      : 'Only Catasonarr’s: not in the exported recyclarr.yml. Click: Recyclarr’s',
    onclick: async () => {
      try {
        await api('PUT', `/api/v1/${kind}/${item.id}/recyclarr`, { managed: !on });
        toast(`${item.name}: ${on ? 'only Catasonarr’s' : 'Recyclarr’s'}`);
        await done();
      } catch (e) {
        toast(e.message, true);
      }
    },
  });
}

/** The changes that may make the repository's recyclarr.yml or catasonarr.yml differ from Catasonarr. */
const YAML_CHANGES =
  /^\/api\/(v3\/(qualityprofile|customformat|qualitydefinition|delayprofile)|v1\/(qualityprofile|customformat\/trash))/;
let yamlCheck = 0;

/** After a change (several calls of one Save count once), compares the repository's files with Catasonarr. */
function checkYamlSoon() {
  clearTimeout(yamlCheck);
  yamlCheck = setTimeout(showYamlChanges, 700);
}

/**
 * Shows the repository's recyclarr.yml and catasonarr.yml written again, with what differs, when Catasonarr no longer
 * matches them: to commit, or Recyclarr's next sync (and the next start) would undo the change. Nothing when the
 * files are not mounted or still match.
 */
async function showYamlChanges() {
  let files;
  try {
    files = await api('GET', '/api/v1/profiles/changes');
  } catch {
    return;
  }
  const changed = files.filter((f) => f.changed);
  if (!changed.length) {
    return;
  }
  const parts = changed.flatMap((f) => {
    const area = el('textarea', { className: 'json', rows: 12, readOnly: true, value: f.text, 'aria-label': f.name });
    return [
      el('h3', { textContent: f.name, tip: f.path }),
      el(
        'ul',
        { className: 'yaml-differences' },
        f.differences.map((d) =>
          // A profile in the file that Catasonarr does not have yet: not one to remove (orch.md decision 153)
          (f.notYet || []).includes(d)
            ? el('li', { className: 'not-yet' }, [
                el('span', { textContent: `${d.slice(0, d.indexOf(']:') + 1)} ` }),
                el('span', {
                  className: 'badge not-yet-badge',
                  textContent: '⚠ Not in Catasonarr yet',
                  tip: 'In the file, but Catasonarr does not have this profile yet: Recyclarr’s next sync, or Import YAML…, brings it. The text below leaves it out: keep it in the repository’s file.',
                }),
              ])
            : el('li', { textContent: d }),
        ),
      ),
      area,
      el('div', { className: 'toolbar' }, [
        button('Copy', `Copy the new ${f.name}`, async () => {
          try {
            await navigator.clipboard.writeText(f.text);
            toast('Copied');
          } catch {
            area.select();
            toast('Select and copy it by hand', true);
          }
        }),
        button('Download', `Save the new ${f.name}`, () => download(f.name, f.text)),
      ]),
    ];
  });
  const dialog = modal(
    changed.length === 1 ? `${changed[0].name} changed` : 'recyclarr.yml and catasonarr.yml changed',
    [
      el('p', {
        className: 'muted small',
        textContent:
          'Catasonarr no longer matches the repository’s file. Commit the new one in microshift/apps/catacumbas69-apps/catasonarr/profiles/, or Recyclarr’s next sync (and Catasonarr’s next start) undoes the change.',
      }),
      ...parts,
      el('div', { className: 'browser-actions' }, [button('Close', 'Close', () => dialog.close(), 'primary')]),
    ],
    'quality-profile',
  );
}

const YAML_FILES = [
  {
    name: 'recyclarr.yml',
    tip: 'Profiles, sizes of the qualities the TRaSH Guides size, and their custom formats (by trash_id), as Recyclarr reads them',
  },
  {
    name: 'catasonarr.yml',
    tip: 'What Recyclarr does not cover: the cap on each episode, the default profile, delay profiles, other sizes and own custom formats',
  },
];

/**
 * Saves a text as a file in the browser's downloads.
 *
 * @param {string} name the file's name
 * @param {string} text its content
 */
function download(name, text) {
  const url = URL.createObjectURL(new Blob([text], { type: 'application/yaml' }));
  const a = el('a', { href: url, download: name });
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/**
 * Shows recyclarr.yml and catasonarr.yml, each to copy or download. Custom formats without a trash_id are matched
 * with the TRaSH Guides first.
 */
async function exportYamlDialog() {
  let texts;
  try {
    texts = await Promise.all(
      YAML_FILES.map((f) => api('GET', `/api/v1/profiles/${f.name}`, undefined, { text: true })),
    );
  } catch (e) {
    toast(e.message, true);
    return;
  }
  const parts = YAML_FILES.flatMap((f, i) => {
    const area = el('textarea', { className: 'json', rows: 14, readOnly: true, value: texts[i], 'aria-label': f.name });
    return [
      el('h3', { textContent: f.name, tip: f.tip }),
      area,
      el('div', { className: 'toolbar' }, [
        button('Copy', `Copy ${f.name}`, async () => {
          try {
            await navigator.clipboard.writeText(texts[i]);
            toast('Copied');
          } catch {
            area.select();
            toast('Select and copy it by hand', true);
          }
        }),
        button('Download', `Save ${f.name}`, () => download(f.name, texts[i])),
      ]),
    ];
  });
  const dialog = modal(
    'Export YAML',
    [
      el('p', {
        className: 'muted small',
        textContent:
          'Only what is marked Recyclarr (Quality profiles, Custom formats) and those profiles’ own settings. For the repository: recyclarr.yml in microshift/apps/media/recyclarr/ (Recyclarr syncs it through /recyclarr), catasonarr.yml in microshift/apps/catacumbas69-apps/catasonarr/profiles/ (Catasonarr reads it at start).',
      }),
      ...parts,
      el('div', { className: 'browser-actions' }, [button('Close', 'Close', () => dialog.close())]),
    ],
    'quality-profile',
  );
}

/**
 * Applies recyclarr.yml and catasonarr.yml, pasted or read from files, in that order (the second names the profiles
 * the first makes); then shows what changed and what was left out.
 *
 * @param {function(): Promise<void>} done draws the list again
 */
function importYamlDialog(done) {
  const areas = YAML_FILES.map((f) =>
    el('textarea', {
      className: 'json',
      rows: 10,
      placeholder: `Paste ${f.name}, or choose the file`,
      'aria-label': f.name,
    }),
  );
  const parts = YAML_FILES.flatMap((f, i) => {
    const chooser = el('input', {
      type: 'file',
      accept: '.yml,.yaml,text/yaml,application/yaml',
      'aria-label': `Choose ${f.name}`,
      onchange: async (e) => {
        const file = e.target.files[0];
        if (file) {
          areas[i].value = await file.text();
        }
      },
    });
    return [el('h3', { textContent: f.name, tip: f.tip }), areas[i], el('div', { className: 'toolbar' }, [chooser])];
  });
  const report = el('div', { className: 'import-report' });
  const run = async (e) => {
    const b = e.currentTarget;
    const chosen = YAML_FILES.map((f, i) => [f.name, areas[i].value]).filter(([, text]) => text.trim());
    if (!chosen.length) {
      toast('Paste or choose at least one file', true);
      return;
    }
    b.disabled = true;
    const lines = [];
    try {
      for (const [name, text] of chosen) {
        const r = await api('POST', `/api/v1/profiles/${name}`, text, { text: true });
        lines.push(el('h4', { textContent: name }));
        lines.push(
          el(
            'ul',
            {},
            [
              ...r.changes.map((c) => el('li', { textContent: c })),
              ...r.warnings.map((w) => el('li', { className: 'warning', textContent: w })),
              ...(r.missingProfiles || []).map((m) =>
                el('li', { className: 'warning', textContent: `No profile ${m}: import recyclarr.yml first` }),
              ),
            ].concat(r.changes.length || r.warnings.length ? [] : [el('li', { textContent: 'Nothing to change' })]),
          ),
        );
      }
      toast('Imported');
      await done();
    } catch (err) {
      lines.push(el('p', { className: 'warning', textContent: err.message }));
      toast(err.message, true);
    }
    report.replaceChildren(...lines);
    b.disabled = false;
  };
  const dialog = modal(
    'Import YAML',
    [
      el('p', {
        className: 'muted small',
        textContent:
          'recyclarr.yml is applied as Recyclarr would (custom formats by trash_id come from the TRaSH Guides), then catasonarr.yml. Profiles and formats are found by name.',
      }),
      ...parts,
      report,
      el('div', { className: 'browser-actions' }, [
        button('Close', 'Close', () => dialog.close()),
        button('Import', 'Apply the files given', run, 'primary'),
      ]),
    ],
    'quality-profile',
  );
}

/**
 * Series with their scores and qualities, in a dialog (orch.md decision 151): those of a profile, or those with files
 * of a quality. Sorted by title, by the lowest score or by the average; each opens its page.
 *
 * @param {string} title the dialog's title
 * @param {Array<object>} list Catasonarr's series scores
 * @param {Array<object>} profiles the quality profiles
 * @param {string} [quality] the quality the list is of: how many of each series' files have it
 */
function seriesListDialog(title, list, profiles, quality) {
  const byId = new Map(profiles.map((p) => [p.id, p]));
  const order = select(
    [
      ['title', 'By title'],
      ['lowest', 'Lowest score first'],
      ['average', 'Lowest average first'],
      ['unmet', 'Most below the cutoff first'],
    ],
    'title',
    { 'aria-label': 'Order', tip: 'The order of the series' },
  );
  const tbody = el('tbody');
  const draw = () => {
    const by = {
      title: () => 0,
      lowest: (a, b) => (a.minScore ?? Infinity) - (b.minScore ?? Infinity),
      average: (a, b) => (a.averageScore ?? Infinity) - (b.averageScore ?? Infinity),
      unmet: (a, b) => b.cutoffUnmet - a.cutoffUnmet,
    }[order.value];
    tbody.replaceChildren(
      ...[...list].sort(by).map((sum) => {
        const profile = byId.get(sum.qualityProfileId);
        const inQuality = quality ? (sum.qualities.find((q) => q.name === quality) || { files: 0 }).files : null;
        return el('tr', {}, [
          el('td', {}, [
            el('a', {
              href: `#/series/${sum.seriesId}`,
              textContent: sum.title,
              tip: 'Open the series',
              onclick: () => dialog.close(),
            }),
          ]),
          el('td', { textContent: profile ? profile.name : '' }),
          quality ? el('td', { textContent: `${inQuality} of ${sum.files}` }) : null,
          el('td', {}, [seriesScoreBadge(sum, profile)]),
          el('td', { className: 'quality-badges' }, qualityBadges(sum)),
          el('td', {
            className: sum.cutoffUnmet ? '' : 'muted',
            textContent: sum.cutoffUnmet ? `${sum.cutoffUnmet} below the cutoff` : '—',
          }),
        ]);
      }),
    );
  };
  order.addEventListener('change', draw);
  draw();
  const dialog = modal(
    `${title} (${list.length})`,
    [
      el('div', { className: 'toolbar' }, [order]),
      list.length
        ? el('table', { className: 'series-scores' }, [
            el('thead', {}, [
              el('tr', {}, [
                el('th', { textContent: 'Series' }),
                el('th', { textContent: 'Profile' }),
                quality ? el('th', { textContent: `In ${quality}` }) : null,
                el('th', {
                  textContent: 'Score',
                  tip: 'Its files’ lowest custom format score · their average; the tooltip says how it comes about',
                }),
                el('th', { textContent: 'Qualities' }),
                el('th', { textContent: 'Cutoff' }),
              ]),
            ]),
            tbody,
          ])
        : el('p', { className: 'empty', textContent: 'No series.' }),
      el('div', { className: 'browser-actions' }, [button('Close', 'Close the list', () => dialog.close())]),
    ],
    'wide',
  );
}

/**
 * Gives series the default profile (orch.md decision 151): the series on another profile, each chosen or not, then
 * Sonarr's series editor after asking. Each series sends its series.updated, and their files are graded again
 * together, with one wanted.recalculated.
 *
 * @param {object} fallback the default profile
 * @param {Array<object>} others the series on another profile
 * @param {Array<object>} profiles the quality profiles
 * @param {function(): Promise<void>} done draws the list again
 */
function applyDefaultDialog(fallback, others, profiles, done) {
  const byId = new Map(profiles.map((p) => [p.id, p]));
  const chosen = new Set();
  const save = button('Apply', `Give the series chosen ${fallback.name}`, async () => {
    if (!window.confirm(`Give ${chosen.size} series the profile ${fallback.name}? Their files are graded again.`)) {
      return;
    }
    try {
      await api('PUT', '/api/v3/series/editor', { seriesIds: [...chosen], qualityProfileId: fallback.id });
      dialog.close();
      toast(`${chosen.size} series now on ${fallback.name}`);
      await done();
    } catch (e) {
      toast(e.message, true);
    }
  });
  const refresh = () => {
    save.disabled = chosen.size === 0;
    save.textContent = chosen.size ? `Apply to ${chosen.size}` : 'Apply';
  };
  const boxes = others
    .slice()
    .sort((a, b) => a.sortTitle.localeCompare(b.sortTitle))
    .map((s) => {
      const box = el('input', {
        type: 'checkbox',
        'aria-label': `Choose ${s.title}`,
        onchange: (e) => {
          if (e.target.checked) {
            chosen.add(s.id);
          } else {
            chosen.delete(s.id);
          }
          refresh();
        },
      });
      return [s, box];
    });
  const all = el('input', {
    type: 'checkbox',
    'aria-label': 'Choose every series',
    onchange: (e) => {
      boxes.forEach(([s, box]) => {
        box.checked = e.target.checked;
        if (e.target.checked) {
          chosen.add(s.id);
        } else {
          chosen.delete(s.id);
        }
      });
      refresh();
    },
  });
  refresh();
  const dialog = modal(
    `Give series ${fallback.name}`,
    [
      el('p', {
        className: 'muted',
        textContent: `The series on another profile. Those chosen get ${fallback.name}; their files are graded again in the background.`,
      }),
      el('label', {}, [all, ' All of them']),
      el(
        'ul',
        { className: 'choose-list' },
        boxes.map(([s, box]) =>
          el('li', {}, [
            el('label', {}, [
              box,
              ` ${s.title} `,
              el('span', {
                className: 'muted',
                textContent: (byId.get(s.qualityProfileId) || { name: '' }).name,
              }),
            ]),
          ]),
        ),
      ),
      el('div', { className: 'browser-actions' }, [button('Cancel', 'Change nothing', () => dialog.close()), save]),
    ],
    'quality-profile',
  );
}

/**
 * The id a profile's item is chosen by as a cutoff: its quality's, or its group's.
 *
 * @param {object} i the item
 * @returns {number} the id
 */
function itemId(i) {
  return i.quality ? i.quality.id : i.id;
}

/**
 * An item's name: its quality's, or its group's.
 *
 * @param {object} i the item
 * @returns {string} the name
 */
function itemName(i) {
  return i.quality ? i.quality.name : i.name;
}

/**
 * Edits a quality profile in a dialog (orch.md decision 150): its name; upgrades and until which quality or group
 * (the cutoff); which qualities it allows, best first, moved with ▲▼, grouped with the one below or ungrouped as
 * Sonarr's groups; and the custom formats' scores. Saved as Sonarr's API takes it; Catasonarr sends its event.
 *
 * @param {object} profile the profile (id 0 for a new one)
 * @param {function(): Promise<void>} done draws the list again after a save
 */
function qualityProfileDialog(profile, done) {
  const p = structuredClone(profile);
  const name = textField(p.name, 'A name, different from the other profiles’');
  const upgrade = tickBox(p.upgradeAllowed, 'Replace a file by a better release, until the cutoff');
  const cutoffHolder = el('span');
  const list = el('ol', { className: 'quality-items' });
  let cutoff;
  const groupIds = () => p.items.filter((i) => !i.quality).map((i) => i.id);
  const draw = () => {
    // The allowed ones, best first, are the cutoff's choices; one no longer allowed gives way to the best
    const choices = [...p.items]
      .reverse()
      .filter((i) => i.allowed)
      .map((i) => [itemId(i), itemName(i)]);
    if (choices.length && !choices.some(([id]) => id === p.cutoff)) {
      p.cutoff = choices[0][0];
    }
    cutoff = select(choices, p.cutoff, {
      'aria-label': 'Upgrade until',
      tip: 'Stop upgrading once a file has this quality (or one of this group)',
      onchange: (e) => {
        p.cutoff = Number(e.target.value);
      },
    });
    cutoff.disabled = !upgrade.checked || !choices.length;
    cutoffHolder.replaceChildren(cutoff);
    const shown = [...p.items].reverse();
    list.replaceChildren(
      ...shown.map((item, row) => {
        const at = p.items.indexOf(item);
        const move = (by) => {
          const to = at + by;
          if (to < 0 || to >= p.items.length) {
            return;
          }
          [p.items[at], p.items[to]] = [p.items[to], p.items[at]];
          draw();
        };
        const allowed = tickBox(item.allowed, `Allow ${itemName(item)}`);
        allowed.addEventListener('change', () => {
          item.allowed = allowed.checked;
          draw();
        });
        const label = item.quality
          ? el('span', { className: 'quality-name', textContent: item.quality.name })
          : el('span', { className: 'quality-group' }, [
              textField(item.name, 'The group’s name', {
                size: 18,
                'aria-label': 'Group name',
                oninput: (e) => {
                  item.name = e.target.value;
                },
              }),
              el('span', {
                className: 'muted small',
                textContent: (item.items || []).map((q) => q.quality.name).join(', '),
              }),
            ]);
        const below = shown[row + 1];
        const group = () => {
          // The one below is lower: the group holds the lower first, as Sonarr's
          const lower = below;
          const members = [lower, item].flatMap((i) => (i.quality ? [i] : i.items || []));
          const existing = !item.quality ? item : !lower.quality ? lower : null;
          const merged = {
            id: existing ? existing.id : Math.max(999, ...groupIds()) + 1,
            name: existing ? existing.name : `${itemName(lower)} / ${itemName(item)}`,
            items: members.map((q) => ({ ...q, items: [], allowed: item.allowed || lower.allowed })),
            allowed: item.allowed || lower.allowed,
          };
          if ([itemId(item), itemId(lower)].includes(p.cutoff)) {
            p.cutoff = merged.id;
          }
          p.items.splice(p.items.indexOf(lower), 2, merged);
          draw();
        };
        const ungroup = () => {
          const members = (item.items || []).map((q) => ({ ...q, items: [], allowed: item.allowed }));
          if (p.cutoff === item.id && members.length) {
            p.cutoff = members[members.length - 1].quality.id;
          }
          p.items.splice(at, 1, ...members);
          draw();
        };
        const up = button('▲', 'Higher: wanted before the one above', () => move(1));
        const down = button('▼', 'Lower: wanted after the one below', () => move(-1));
        up.disabled = row === 0;
        down.disabled = row === shown.length - 1;
        return el('li', { className: item.allowed ? 'quality-item allowed' : 'quality-item' }, [
          allowed,
          label,
          el('span', { className: 'actions' }, [
            up,
            down,
            item.quality
              ? null
              : button('Ungroup', 'Split this group into its qualities, each where the group was', ungroup),
            below
              ? button('Group with below', 'Join this one and the one below in a group: equal for upgrades', group)
              : null,
          ]),
        ]);
      }),
    );
  };
  upgrade.addEventListener('change', draw);
  draw();
  const score = (value, tip) => textField(value || 0, tip, { type: 'number', size: 8 });
  const minScore = score(p.minFormatScore, 'A release needs at least this custom formats’ score');
  const cutoffScore = score(p.cutoffFormatScore, 'With upgrades: stop once a file has this score (and the cutoff)');
  const minUpgrade = score(p.minUpgradeFormatScore, 'An upgrade must raise the score by at least this much');
  const formatScores = (p.formatItems || []).map((f) => [
    f,
    score(f.score, `${f.name}: added to a release’s score when it has this format`),
  ]);
  // Catasonarr's own cap on each episode (orch.md decision 152), kept apart from Sonarr's profile
  const capMb = textField(
    0,
    'The most an episode may take, in MB; 0 for no cap. A season pack passes when each episode fits',
    {
      type: 'number',
      min: 0,
      step: 1,
      size: 8,
    },
  );
  const capMinutes = textField(0, 'The cap applies to episodes this long or shorter; 0 for every length', {
    type: 'number',
    min: 0,
    step: 1,
    size: 5,
  });
  const capHint = el('span', { className: 'muted small' });
  const hint = () => {
    const mb = Number(capMb.value);
    const minutes = Number(capMinutes.value);
    capHint.textContent =
      mb > 0
        ? `${(mb / 1024).toLocaleString(undefined, { maximumFractionDigits: 2 })} GB per episode, ${
            minutes > 0 ? `episodes up to ${minutes} min` : 'every length'
          }; also specials and episodes of unknown length`
        : 'No cap: only the quality sizes (MB per minute) limit an episode';
  };
  capMb.addEventListener('input', hint);
  capMinutes.addEventListener('input', hint);
  hint();
  let keptCap = { maxEpisodeSizeMb: null, upToMinutes: null };
  if (p.id) {
    api('GET', `/api/v1/qualityprofile/${p.id}/limits`)
      .then((l) => {
        keptCap = l;
        capMb.value = l.maxEpisodeSizeMb || 0;
        capMinutes.value = l.upToMinutes || 0;
        hint();
      })
      .catch((e) => toast(e.message, true));
  }
  const save = async () => {
    const body = {
      ...p,
      name: name.value.trim(),
      upgradeAllowed: upgrade.checked,
      items: p.items.map((i) =>
        i.quality ? i : { ...i, items: (i.items || []).map((q) => ({ ...q, allowed: i.allowed })) },
      ),
      minFormatScore: Number(minScore.value),
      cutoffFormatScore: Number(cutoffScore.value),
      minUpgradeFormatScore: Number(minUpgrade.value),
      formatItems: formatScores.map(([f, c]) => ({ ...f, score: Number(c.value) })),
    };
    const cap = { maxEpisodeSizeMb: Number(capMb.value) || 0, upToMinutes: Number(capMinutes.value) || 0 };
    try {
      const saved = await api(
        p.id ? 'PUT' : 'POST',
        p.id ? `/api/v3/qualityprofile/${p.id}` : '/api/v3/qualityprofile',
        body,
      );
      if (cap.maxEpisodeSizeMb !== (keptCap.maxEpisodeSizeMb || 0) || cap.upToMinutes !== (keptCap.upToMinutes || 0)) {
        await api('PUT', `/api/v1/qualityprofile/${saved.id}/limits`, cap);
      }
      dialog.close();
      toast(`${body.name} saved`);
      await done();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const dialog = modal(
    p.id ? `Edit ${p.name}` : 'Add a quality profile',
    [
      el('div', { className: 'form' }, [
        ...formRow('Name', name),
        ...formRow('Upgrades allowed', upgrade),
        el('label', { textContent: 'Upgrade until' }),
        cutoffHolder,
      ]),
      el('h3', { textContent: 'Qualities, best first' }),
      el('p', {
        className: 'muted small',
        textContent: 'Ticked ones are wanted; a group’s qualities are equal, and the group is the cutoff when chosen.',
      }),
      list,
      el('h3', { textContent: 'Size' }),
      el('div', { className: 'form' }, [
        ...formRow('Cap on each episode (MB)', capMb),
        ...formRow('For episodes up to (min)', capMinutes),
        el('span'),
        capHint,
      ]),
      el('p', {
        className: 'muted small',
        textContent:
          'Catasonarr’s own: Sonarr has no cap per episode. The sizes per minute of each quality are in Media management → Qualities.',
      }),
      el('h3', { textContent: 'Custom formats' }),
      el('div', { className: 'form' }, [
        ...formRow('Minimum score', minScore),
        ...formRow('Upgrade until score', cutoffScore),
        ...formRow('Minimum score increment', minUpgrade),
        ...formatScores.flatMap(([f, c]) => formRow(f.name, c)),
      ]),
      formatScores.length
        ? null
        : el('p', { className: 'muted small', textContent: 'No custom formats: they come with Sonarr’s import.' }),
      el('div', { className: 'browser-actions' }, [
        button('Cancel', 'Close without saving', () => dialog.close()),
        button('Save', 'Save the profile', save, 'primary'),
      ]),
    ],
    'quality-profile',
  );
}

/**
 * Plex: told to scan a series' folder after each import; the token is in a Secret, never here.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function plexSettings(tabs) {
  const s = await api('GET', '/api/v3/catasonarr/settings');
  const form = await settingsForm(
    'Plex',
    'After each import Plex scans the series’ folder.',
    '/api/v3/catasonarr/settings',
    [
      { key: 'plexEnabled', label: 'Tell Plex', type: 'bool', tip: 'Ask Plex to scan the series after each import' },
      { key: 'plexUrl', label: 'Plex’s address', type: 'text', tip: 'e.g. http://plex.example:32400' },
      {
        key: 'plexMapFrom',
        label: 'Path in Catasonarr',
        type: 'text',
        tip: 'When Plex sees the library under another path: Catasonarr’s, e.g. /data',
      },
      { key: 'plexMapTo', label: 'Same path in Plex', type: 'text', tip: 'And Plex’s, e.g. /media' },
    ],
  );
  const url = form.querySelector('input:not([type=checkbox])');
  const test = async () => {
    try {
      const answer = await api('POST', '/api/v3/catasonarr/plex/test', { plexUrl: url.value });
      toast(`Plex answered; TV libraries: ${answer.libraries.join(', ') || 'none'}`);
    } catch (e) {
      toast(e.message, true);
    }
  };
  const signIn = () => {
    // Opened during the click itself, so no pop-up blocker stops it; plex.tv's page goes in it once Catasonarr has
    // the PIN (orch.md decision 126)
    const win = window.open('', 'plex-auth', 'width=800,height=760');
    api('POST', '/api/v1/plex/auth').then(
      (pin) => {
        if (win) {
          win.location.href = pin.url;
        } else {
          window.open(pin.url, '_blank');
        }
        waitForPlex(pin.id, win);
      },
      (e) => {
        if (win) {
          win.close();
        }
        toast(e.message, true);
      },
    );
  };
  form
    .querySelector('.toolbar')
    .append(
      button('Test', 'Check that Plex answers with the token', test),
      button(
        'Authenticate with Plex.tv',
        'Sign in to Plex in a new window; Catasonarr gets the token and keeps it, never shown',
        signIn,
      ),
    );
  form.insertBefore(
    el('p', {
      className: s.plexTokenSet ? 'muted' : 'empty',
      textContent: s.plexTokenSet
        ? 'Signed in to Plex: Catasonarr keeps the token, never shown. Authenticate again to change the account.'
        : 'Not signed in to Plex yet: Authenticate with Plex.tv.',
    }),
    form.querySelector('.form'),
  );
  page.replaceChildren(tabs, form);
  onChange = null;
}

/**
 * Asks Catasonarr every 2 s whether the Plex sign-in ended, for up to 5 minutes, and shows Settings → Plex again
 * when it did (orch.md decision 126).
 *
 * @param {number} id the PIN's id at plex.tv
 * @param {Window|null} win the sign-in window, closed at the end
 */
function waitForPlex(id, win) {
  let tries = 0;
  let closedFor = 0;
  const timer = setInterval(async () => {
    tries += 1;
    closedFor = win && win.closed ? closedFor + 1 : 0;
    try {
      const answer = await api('GET', `/api/v1/plex/auth/${id}`);
      if (answer.done) {
        clearInterval(timer);
        if (win && !win.closed) {
          win.close();
        }
        toast('Signed in to Plex');
        route();
        return;
      }
    } catch (e) {
      clearInterval(timer);
      toast(e.message, true);
      return;
    }
    if (tries >= 150 || closedFor >= 3) {
      clearInterval(timer);
      toast('The Plex sign-in did not end: Authenticate with Plex.tv again', true);
    }
  }, 2000);
}

// ── Tooltips (orch.md decision 121) ──────────────────────────────────────────

/** The one tooltip of the page, in the top layer (a popover), so it also shows over the folder browser. */
const tooltip = document.getElementById('tooltip');

/** What the tooltip describes now, and the timer that shows it. */
let tipped = null;
let tipTimer = null;

/**
 * The control a tooltip describes, for aria-describedby: the element itself, or the field inside its label.
 *
 * @param {HTMLElement} node the element with data-tip
 * @returns {HTMLElement} the control
 */
function tipControl(node) {
  return node.matches('label') ? node.querySelector('input, select') || node : node;
}

/** Hides the tooltip, and forgets a pending one. */
function hideTip() {
  clearTimeout(tipTimer);
  if (tipped) {
    tipControl(tipped).removeAttribute('aria-describedby');
    tipped = null;
  }
  if (tooltip.matches(':popover-open')) {
    tooltip.hidePopover();
  }
}

/**
 * Shows the tooltip of an element after half a second: above it, or below when there is no room above.
 *
 * @param {HTMLElement} node the element with data-tip
 */
function showTip(node) {
  if (node === tipped) {
    return;
  }
  hideTip();
  tipped = node;
  tipTimer = setTimeout(() => {
    if (!node.isConnected || !node.dataset.tip) {
      return;
    }
    tooltip.textContent = node.dataset.tip;
    tooltip.showPopover();
    const box = node.getBoundingClientRect();
    const tip = tooltip.getBoundingClientRect();
    const gap = 8;
    const below = box.top - tip.height - gap < 4;
    const left = Math.min(Math.max(4, box.left + box.width / 2 - tip.width / 2), window.innerWidth - tip.width - 4);
    tooltip.style.left = `${left}px`;
    tooltip.style.top = `${below ? box.bottom + gap : box.top - tip.height - gap}px`;
    tooltip.style.setProperty('--arrow-x', `${box.left + box.width / 2 - left}px`);
    tooltip.dataset.side = below ? 'below' : 'above';
    tipControl(node).setAttribute('aria-describedby', 'tooltip');
  }, 500);
}

document.addEventListener('pointerover', (e) => {
  const node = e.target.closest('[data-tip]');
  if (node) {
    showTip(node);
  } else if (tipped && !tipped.contains(e.target)) {
    hideTip();
  }
});
document.addEventListener('pointerout', (e) => {
  if (tipped && !tipped.contains(e.relatedTarget)) {
    hideTip();
  }
});
document.addEventListener('focusin', (e) => {
  const node = e.target.closest('[data-tip]');
  if (node && e.target.matches(':focus-visible')) {
    showTip(node);
  }
});
document.addEventListener('focusout', hideTip);
document.addEventListener('pointerdown', hideTip);
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    hideTip();
  }
});
window.addEventListener('scroll', hideTip, true);
window.addEventListener(
  'scroll',
  (e) => {
    hidePeek();
    if (calendarDayCard && !calendarDayCard.contains(e.target)) {
      closeDayCard();
    }
  },
  true,
);

// ── Calendar (orch.md decision 130) ─────────────────────────────────────────

/** Where the browser keeps the calendar's view and whether it shows unmonitored episodes. */
const CALENDAR_KEPT = 'catasonarr.calendar.v1';

/** The day the calendar is on (local midnight), kept while the page changes. */
let calendarDay = null;

/** The calendar's hover card, one for the page. */
let calendarPeek = null;

/** The day card opened by a click on a day, over the month (orch.md decision 133), or null. */
let calendarDayCard = null;

/** Closes the day card. */
function closeDayCard() {
  if (calendarDayCard) {
    calendarDayCard.remove();
    calendarDayCard = null;
  }
}

/**
 * Opens a card beside a day with all its episodes, without leaving the month: poster, time, network and state;
 * a click on one opens its series. Closes with a click elsewhere, Esc or a scroll.
 *
 * @param {HTMLElement} cell the day
 * @param {Date} day the day's date
 * @param {Array<object>} episodes its episodes
 * @param {Date} now the time now
 */
function openDayCard(cell, day, episodes, now) {
  closeDayCard();
  hidePeek();
  const title = day.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' });
  const card = el('div', { className: 'cal-day-card', role: 'dialog', 'aria-label': title }, [
    el('header', {}, [
      el('h3', { className: 'cal-day-card-title', textContent: title }),
      button('×', 'Close', closeDayCard, 'icon'),
    ]),
    el(
      'div',
      { className: 'cal-day-card-list' },
      episodes.map((e, i) => {
        const row = episodeCard(e, now, 'cal-row');
        row.style.setProperty('--i', String(i));
        return row;
      }),
    ),
  ]);
  page.append(card);
  calendarDayCard = card;
  const box = cell.getBoundingClientRect();
  const width = Math.min(400, window.innerWidth - 16);
  const right = box.right + 12 + width <= window.innerWidth;
  const left = right ? box.right + 12 : box.left - 12 - width;
  card.style.width = `${width}px`;
  card.style.left = `${Math.max(8, left)}px`;
  card.style.top = `${Math.max(8, Math.min(box.top - 8, window.innerHeight - card.offsetHeight - 8))}px`;
  card.querySelector('button').focus();
}

document.addEventListener('pointerdown', (e) => {
  if (calendarDayCard && !calendarDayCard.contains(e.target) && !e.target.closest('.cal-day.busy')) {
    closeDayCard();
  }
});
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    closeDayCard();
  }
});

/**
 * The calendar's view and unmonitored choice; a phone starts on the agenda, a computer on the month.
 *
 * @returns {{view: string, unmonitored: boolean}} the choices
 */
function calendarChoices() {
  const start = { view: window.matchMedia('(width <= 768px)').matches ? 'agenda' : 'month', unmonitored: false };
  try {
    return { ...start, ...JSON.parse(localStorage.getItem(CALENDAR_KEPT)) };
  } catch {
    return start;
  }
}

/**
 * Keeps the calendar's choices; nothing happens when the browser refuses.
 *
 * @param {{view: string, unmonitored: boolean}} choices the choices
 */
function keepCalendarChoices(choices) {
  try {
    localStorage.setItem(CALENDAR_KEPT, JSON.stringify(choices));
  } catch {
    // private browsing: the choices last until the page is closed
  }
}

/**
 * A day some days after another, at local midnight.
 *
 * @param {Date} d the day
 * @param {number} n how many days later (negative: before)
 * @returns {Date} the day
 */
function addDays(d, n) {
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() + n);
}

/**
 * The Monday of a day's week.
 *
 * @param {Date} d the day
 * @returns {Date} its Monday
 */
function mondayOf(d) {
  return addDays(d, -((d.getDay() + 6) % 7));
}

/**
 * A day's key, in local time.
 *
 * @param {Date} d the day
 * @returns {string} e.g. 2026-12-01
 */
function dayKey(d) {
  const two = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${two(d.getMonth() + 1)}-${two(d.getDate())}`;
}

/**
 * The days a view shows: the month's six weeks from a Monday, the week from Monday, or four weeks from the day.
 *
 * @param {string} view month, week or agenda
 * @param {Date} day the calendar's day
 * @returns {{start: Date, end: Date}} from (included) and to (excluded)
 */
function calendarSpan(view, day) {
  if (view === 'month') {
    const start = mondayOf(new Date(day.getFullYear(), day.getMonth(), 1));
    return { start, end: addDays(start, 42) };
  }
  if (view === 'week') {
    const start = mondayOf(day);
    return { start, end: addDays(start, 7) };
  }
  return { start: day, end: addDays(day, 28) };
}

/**
 * The day the arrows go to.
 *
 * @param {string} view month, week or agenda
 * @param {Date} day the calendar's day
 * @param {number} step 1 forward, -1 back
 * @returns {Date} the new day
 */
function calendarStep(view, day, step) {
  if (view === 'month') {
    return new Date(day.getFullYear(), day.getMonth() + step, 1);
  }
  return addDays(day, step * (view === 'week' ? 7 : 28));
}

/**
 * The calendar's title.
 *
 * @param {string} view month, week or agenda
 * @param {Date} day the calendar's day
 * @param {{start: Date, end: Date}} span the days shown
 * @returns {string} e.g. December 2026, or 30 Nov – 6 Dec 2026
 */
function calendarTitle(view, day, span) {
  if (view === 'month') {
    return day.toLocaleDateString(undefined, { month: 'long', year: 'numeric' });
  }
  const last = addDays(span.end, -1);
  const from = span.start.toLocaleDateString(undefined, { day: 'numeric', month: 'short' });
  const to = last.toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' });
  return `${from} – ${to}`;
}

/**
 * Where an episode stands: on the NAS, missing, on air, still to air, or not wanted.
 *
 * @param {object} e the episode, with its series
 * @param {Date} now the time now
 * @returns {string} downloaded, downloading (in the queue, orch.md decision 137), missing, airing, upcoming or
 *   unmonitored
 */
function episodeState(e, now) {
  if (e.hasFile) {
    return 'downloaded';
  }
  if (episodeQueue.has(e.id)) {
    return 'downloading';
  }
  if (!e.monitored || (e.series && !e.series.monitored)) {
    return 'unmonitored';
  }
  const air = e.airDateUtc ? new Date(e.airDateUtc) : null;
  const end = e.endTime ? new Date(e.endTime) : air;
  if (air && air > now) {
    return 'upcoming';
  }
  return end && end > now ? 'airing' : 'missing';
}

/**
 * What an episode's state says: for one in the download queue, where its download stands (e.g. Downloading 45%).
 *
 * @param {object} e the episode
 * @param {string} state its state
 * @returns {string} the text
 */
function stateText(e, state) {
  return state === 'downloading' && episodeQueue.has(e.id)
    ? queueState(episodeQueue.get(e.id)).label
    : EPISODE_STATES[state];
}

/** What each state says, for the legend and the hover card. */
const EPISODE_STATES = {
  downloaded: 'Downloaded',
  downloading: 'Downloading',
  missing: 'Missing',
  airing: 'On air',
  upcoming: 'Upcoming',
  unmonitored: 'Unmonitored',
};

/**
 * An episode's air time in local time.
 *
 * @param {object} e the episode
 * @returns {string} e.g. 21:00
 */
function airTime(e) {
  return e.airDateUtc ? new Date(e.airDateUtc).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : '';
}

/**
 * The calendar's episodes by day.
 *
 * @param {Array<object>} episodes the episodes, by air time
 * @returns {Map<string, Array<object>>} the episodes of each day, by dayKey
 */
function byDay(episodes) {
  const days = new Map();
  episodes
    .filter((e) => e.airDateUtc)
    .forEach((e) => {
      const key = dayKey(new Date(e.airDateUtc));
      days.set(key, [...(days.get(key) || []), e]);
    });
  return days;
}

/**
 * The series of a day's episodes, each once.
 *
 * @param {Array<object>} episodes the day's episodes
 * @returns {Array<object>} the series
 */
function seriesOf(episodes) {
  const seen = new Map();
  episodes.filter((e) => e.series).forEach((e) => seen.set(e.seriesId, e.series));
  return [...seen.values()];
}

/**
 * The posters of a day's series, side by side behind the day; on hover they light up and pass by slowly.
 *
 * @param {Array<object>} episodes the day's episodes
 * @returns {HTMLElement|null} the layer, or null when nothing airs
 */
function dayPosters(episodes) {
  const series = seriesOf(episodes).slice(0, 4);
  if (!series.length) {
    return null;
  }
  return el(
    'div',
    { className: 'cal-posters', 'aria-hidden': 'true' },
    series.map((s, i) => el('div', { className: 'cal-poster', style: `--i: ${i}` }, [seriesPoster(s)])),
  );
}

/**
 * An episode in a day of the month: its series, then its number and time, coloured by its state.
 *
 * @param {object} e the episode
 * @param {Date} now the time now
 * @returns {HTMLElement} the link to its series
 */
function monthEvent(e, now) {
  const title = e.series ? e.series.title : `Series ${e.seriesId}`;
  return el('a', { href: `#/series/${e.seriesId}`, className: `cal-event state-${episodeState(e, now)}` }, [
    el('span', { className: 'cal-event-title', textContent: title }),
    el('span', { className: 'cal-event-code', textContent: `${episodeCode(e)} · ${airTime(e)}` }),
  ]);
}

/**
 * The card that shows a day's episodes in full over the calendar while the pointer is on the day: the series'
 * posters fan out and each episode follows, one after the other.
 *
 * @param {HTMLElement} cell the day
 * @param {Date} day the day's date
 * @param {Array<object>} episodes its episodes
 * @param {Date} now the time now
 */
function showPeek(cell, day, episodes, now) {
  if (!calendarPeek || !episodes.length || calendarDayCard || window.matchMedia('(hover: none)').matches) {
    return;
  }
  const series = seriesOf(episodes).slice(0, 5);
  calendarPeek.replaceChildren(
    el(
      'div',
      { className: 'cal-peek-posters' },
      series.map((s, i) =>
        el('div', { className: 'cal-peek-poster', style: `--i: ${i}; --n: ${series.length}` }, [seriesPoster(s)]),
      ),
    ),
    el('h3', {
      className: 'cal-peek-title',
      textContent: day.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' }),
    }),
    el(
      'ul',
      { className: 'cal-peek-list' },
      episodes.map((e, i) => {
        const state = episodeState(e, now);
        return el('li', { className: `state-${state}`, style: `--i: ${i}` }, [
          el('strong', { textContent: e.series ? e.series.title : `Series ${e.seriesId}` }),
          el('span', { textContent: [episodeCode(e), e.title].filter(Boolean).join(' · ') }),
          el('span', {
            className: 'muted small',
            textContent: [airTime(e), e.series && e.series.network, stateText(e, state)].filter(Boolean).join(' · '),
          }),
        ]);
      }),
    ),
  );
  const box = cell.getBoundingClientRect();
  const width = 320;
  const right = box.right + 12 + width <= window.innerWidth;
  calendarPeek.style.left = `${right ? box.right + 12 : Math.max(8, box.left - 12 - width)}px`;
  calendarPeek.style.top = `${Math.max(8, Math.min(box.top - 8, window.innerHeight - 420))}px`;
  calendarPeek.classList.remove('shown');
  // Read the layout, so the animation starts again for this day
  calendarPeek.getBoundingClientRect();
  calendarPeek.classList.add('shown');
}

/** Hides the hover card. */
function hidePeek() {
  if (calendarPeek) {
    calendarPeek.classList.remove('shown');
  }
}

/**
 * Lets a day show its hover card, after a moment on it so passing over the calendar does not flash it.
 *
 * @param {HTMLElement} cell the day
 * @param {Date} day the day's date
 * @param {Array<object>} episodes its episodes
 * @param {Date} now the time now
 */
function peekOn(cell, day, episodes, now) {
  if (!episodes.length) {
    return;
  }
  let timer = null;
  cell.addEventListener('pointerenter', () => {
    timer = setTimeout(() => showPeek(cell, day, episodes, now), 140);
  });
  cell.addEventListener('pointerleave', () => {
    clearTimeout(timer);
    hidePeek();
  });
}

/**
 * The month: six weeks from a Monday, each day with its episodes over its series' posters.
 *
 * @param {Date} day a day of the month
 * @param {{start: Date}} span the days shown
 * @param {Map<string, Array<object>>} days the episodes by day
 * @param {Date} now the time now
 * @returns {HTMLElement} the month
 */
function monthView(day, span, days, now) {
  const today = dayKey(now);
  const names = Array.from({ length: 7 }, (_, i) =>
    el('div', { textContent: addDays(span.start, i).toLocaleDateString(undefined, { weekday: 'short' }) }),
  );
  const cells = Array.from({ length: 42 }, (_, i) => {
    const d = addDays(span.start, i);
    const key = dayKey(d);
    const episodes = days.get(key) || [];
    const shown = episodes.length > 3 ? episodes.slice(0, 2) : episodes;
    const classes = ['cal-day'];
    if (d.getMonth() !== day.getMonth()) {
      classes.push('other-month');
    }
    if (key === today) {
      classes.push('today');
    } else if (key < today) {
      classes.push('past');
    }
    if (episodes.length) {
      classes.push('busy');
    }
    const cell = el('div', { className: classes.join(' ') }, [
      dayPosters(episodes),
      el('div', { className: 'cal-date', textContent: String(d.getDate()) }),
      el('div', { className: 'cal-events' }, [
        ...shown.map((e) => monthEvent(e, now)),
        episodes.length > shown.length
          ? el('button', {
              type: 'button',
              className: 'cal-more',
              textContent: `+${episodes.length - shown.length} more`,
              tip: 'Show every episode of this day',
            })
          : null,
      ]),
    ]);
    peekOn(cell, d, episodes, now);
    if (episodes.length) {
      // A click on the day, away from an episode, shows all of them over the month
      cell.addEventListener('click', (e) => {
        if (!e.target.closest('a')) {
          openDayCard(cell, d, episodes, now);
        }
      });
    }
    return cell;
  });
  return el('div', { className: 'cal-month' }, [
    el('div', { className: 'cal-weekdays' }, names),
    el('div', { className: 'cal-grid' }, cells),
  ]);
}

/**
 * An episode as a card with its poster, for the week and the agenda.
 *
 * @param {object} e the episode
 * @param {Date} now the time now
 * @param {string} className cal-card or cal-row
 * @returns {HTMLElement} the link to its series
 */
function episodeCard(e, now, className) {
  const state = episodeState(e, now);
  return el('a', { href: `#/series/${e.seriesId}`, className: `${className} state-${state}` }, [
    el('div', { className: 'cal-thumb' }, [
      e.series ? seriesPoster(e.series) : el('div', { className: 'poster-missing' }),
    ]),
    el('div', { className: 'cal-card-text' }, [
      el('span', { className: 'cal-line cal-card-time', textContent: airTime(e) }),
      el('strong', { className: 'cal-line', textContent: e.series ? e.series.title : `Series ${e.seriesId}` }),
      el('span', { className: 'cal-line', textContent: [episodeCode(e), e.title].filter(Boolean).join(' · ') }),
      className === 'cal-row' && e.series && e.series.network
        ? el('span', { className: 'cal-line muted small', textContent: e.series.network })
        : null,
    ]),
    el('span', { className: `cal-state state-${state}`, textContent: stateText(e, state) }),
  ]);
}

/**
 * The week: a column a day from Monday, each episode with its poster.
 *
 * @param {{start: Date}} span the days shown
 * @param {Map<string, Array<object>>} days the episodes by day
 * @param {Date} now the time now
 * @returns {HTMLElement} the week
 */
function weekView(span, days, now) {
  const today = dayKey(now);
  return el(
    'div',
    { className: 'cal-week' },
    Array.from({ length: 7 }, (_, i) => {
      const d = addDays(span.start, i);
      const key = dayKey(d);
      const episodes = days.get(key) || [];
      const when = key === today ? ' today' : key < today ? ' past' : '';
      return el('section', { className: `cal-week-day${when}${episodes.length ? ' busy' : ''}` }, [
        el('header', {}, [
          el('span', { className: 'muted small', textContent: d.toLocaleDateString(undefined, { weekday: 'short' }) }),
          el('strong', { textContent: String(d.getDate()) }),
        ]),
        dayPosters(episodes),
        el(
          'div',
          { className: 'cal-week-list' },
          episodes.length
            ? episodes.map((e) => episodeCard(e, now, 'cal-card'))
            : [el('p', { className: 'muted small cal-empty', textContent: 'Nothing airs' })],
        ),
      ]);
    }),
  );
}

/**
 * The agenda: the days with episodes, one after the other.
 *
 * @param {Map<string, Array<object>>} days the episodes by day
 * @param {Date} now the time now
 * @returns {HTMLElement} the agenda
 */
function agendaView(days, now) {
  const today = dayKey(now);
  if (!days.size) {
    return el('p', { className: 'muted cal-empty', textContent: 'Nothing airs in these four weeks.' });
  }
  return el(
    'div',
    { className: 'cal-agenda' },
    [...days].map(([key, episodes]) => {
      const [y, m, d] = key.split('-').map(Number);
      const date = new Date(y, m - 1, d);
      return el('section', { className: `cal-agenda-day${key === today ? ' today' : key < today ? ' past' : ''}` }, [
        el('h3', {}, [
          date.toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' }),
          key === today ? el('span', { className: 'cal-today', textContent: 'Today' }) : null,
        ]),
        ...episodes.map((e, i) => {
          const row = episodeCard(e, now, 'cal-row');
          row.style.setProperty('--i', String(i));
          return row;
        }),
      ]);
    }),
  );
}

/**
 * The colours' legend.
 *
 * @returns {HTMLElement} the legend
 */
function calendarLegend() {
  return el(
    'div',
    { className: 'cal-legend' },
    Object.entries(EPISODE_STATES).map(([state, text]) =>
      el('span', { className: `state-${state}` }, [el('i', { 'aria-hidden': 'true' }), text]),
    ),
  );
}

/**
 * The address of the calendar's feed and what to do with it: copy it, open it in the calendar app (webcal), or
 * renew it, which turns the old address off.
 */
async function feedDialog() {
  let data = await api('GET', '/api/v1/calendar/feed');
  const full = (path) => `${window.location.origin}${path}`;
  const field = el('input', {
    type: 'text',
    readOnly: true,
    value: full(data.path),
    className: 'feed-address',
    'aria-label': 'The feed’s address',
    onfocus: (e) => e.target.select(),
  });
  const open = el('a', {
    className: 'button-link',
    textContent: 'Open in calendar app',
    tip: 'Subscribe in the computer’s or phone’s calendar app (webcal)',
  });
  const show = () => {
    field.value = full(data.path);
    open.href = field.value.replace(/^https?:/, 'webcal:');
  };
  show();
  const dialog = modal(
    'Calendar feed',
    [
      el('p', {
        textContent:
          'Subscribe to this address in a calendar app (Apple Calendar, Thunderbird, Outlook): the episodes from 7 days ago to 28 days ahead, updated by the app.',
      }),
      el('p', {
        className: 'muted small',
        textContent:
          'It only works on the home network, so Google Calendar, which reads it from Google’s servers, cannot use it. The address opens the calendar without a login: keep it to yourself; Renew makes a new one and turns this one off.',
      }),
      field,
      el('div', { className: 'browser-actions' }, [
        button(
          'Renew',
          'A new address: calendars subscribed to this one stop updating',
          async () => {
            if (!window.confirm('Make a new address? Calendars subscribed to this one stop updating.')) {
              return;
            }
            try {
              data = await api('POST', '/api/v1/calendar/feed/renew');
              show();
              toast('New feed address made');
            } catch (e) {
              toast(e.message, true);
            }
          },
          'danger',
        ),
        button('Copy', 'Copy the address to the clipboard', () =>
          navigator.clipboard.writeText(field.value).then(
            () => toast('Address copied'),
            (e) => toast(e.message, true),
          ),
        ),
        open,
        button('Close', 'Close', () => dialog.close(), 'primary'),
      ]),
    ],
    'feed-dialog',
  );
}

/** The calendar: the month, the week or the agenda, with the episodes coloured by state. */
async function calendarPage() {
  const choices = calendarChoices();
  const now = new Date();
  calendarDay = calendarDay || addDays(now, 0);
  const span = calendarSpan(choices.view, calendarDay);
  const query = new URLSearchParams({
    start: span.start.toISOString(),
    end: span.end.toISOString(),
    unmonitored: String(choices.unmonitored),
    includeSeries: 'true',
  });
  const [episodes, queue] = await Promise.all([api('GET', `/api/v3/calendar?${query}`), queueByEpisode()]);
  // An episode in the download queue has its own colour (orch.md decision 137)
  episodeQueue = queue;
  const days = byDay(episodes);
  const go = (day) => {
    calendarDay = day;
    route();
  };
  const choose = (change) => {
    keepCalendarChoices({ ...choices, ...change });
    route();
  };
  const views = el(
    'div',
    { className: 'segmented', role: 'group', 'aria-label': 'View' },
    [
      ['month', 'Month', 'The month, a week a row'],
      ['week', 'Week', 'The week, a column a day'],
      ['agenda', 'Agenda', 'The next four weeks, a day after the other'],
    ].map(([view, text, tip]) =>
      el('button', {
        type: 'button',
        textContent: text,
        tip,
        className: view === choices.view ? 'segment active' : 'segment',
        'aria-pressed': String(view === choices.view),
        onclick: () => choose({ view }),
      }),
    ),
  );
  const unmonitored = el('input', { type: 'checkbox', checked: choices.unmonitored, id: 'cal-unmonitored' });
  unmonitored.addEventListener('change', () => choose({ unmonitored: unmonitored.checked }));
  const body =
    choices.view === 'month'
      ? monthView(calendarDay, span, days, now)
      : choices.view === 'week'
        ? weekView(span, days, now)
        : agendaView(days, now);
  calendarPeek = el('div', { className: 'cal-peek', 'aria-hidden': 'true' });
  onChange = (change) => {
    if (['series', 'episode', 'episodefile', 'import', 'release', 'download'].includes(change.entity)) {
      redraw(calendarPage);
    }
  };
  followQueue('', calendarPage);
  page.replaceChildren(
    el('div', { className: 'toolbar sticky cal-toolbar' }, [
      el('div', { className: 'cal-nav' }, [
        button('‹', 'Back', () => go(calendarStep(choices.view, calendarDay, -1)), 'icon'),
        button('Today', 'Go to today', () => go(addDays(new Date(), 0))),
        button('›', 'Forward', () => go(calendarStep(choices.view, calendarDay, 1)), 'icon'),
      ]),
      el('h2', { className: 'cal-title', textContent: calendarTitle(choices.view, calendarDay, span) }),
      views,
      el(
        'label',
        { className: 'cal-check', htmlFor: 'cal-unmonitored', tip: 'Also the episodes and series not monitored' },
        [unmonitored, 'Unmonitored'],
      ),
      button('iCal feed', 'The address to subscribe to in a calendar app', () =>
        feedDialog().catch((e) => toast(e.message, true)),
      ),
    ]),
    calendarLegend(),
    el('div', { className: `cal-body cal-${choices.view}-view` }, [body]),
    calendarPeek,
  );
}

// ── Navigation ───────────────────────────────────────────────────────────────

/** Draws the page the address asks for. */
async function route() {
  generation += 1;
  const mine = generation;
  onChange = null;
  hideTip();
  closeDayCard();
  const hash = window.location.hash || '#/';
  const detail = hash.match(/^#\/series\/(\d+)$/);
  const sub = hash.match(/^#\/(activity|settings|wanted|system)(?:\/([a-z]+))?$/);
  const name = detail
    ? 'series'
    : sub
      ? sub[1]
      : { '#/add': 'add', '#/import': 'import', '#/calendar': 'calendar' }[hash] || 'series';
  document
    .querySelectorAll('.sidebar-nav a')
    .forEach((a) => a.classList.toggle('active', a.dataset.page === name && !detail));
  page.replaceChildren(loadingView(detail ? 'detail' : name));
  try {
    if (detail) {
      await detailPage(Number(detail[1]));
    } else if (name === 'add') {
      await addPage();
    } else if (name === 'import') {
      await importPage();
    } else if (name === 'settings') {
      await settingsPage(sub[2] || 'general');
    } else if (name === 'activity') {
      await activityPage(sub[2] || 'queue');
    } else if (name === 'system') {
      await systemPage(sub[2] || 'now');
    } else if (name === 'wanted') {
      await wantedPage(['cutoff', 'upgrading'].includes(sub[2]) ? sub[2] : 'missing');
    } else if (name === 'calendar') {
      await calendarPage();
    } else {
      await seriesPage();
    }
  } catch (e) {
    page.replaceChildren(problemCard(e, mine));
  }
}

/**
 * What a page shows while it loads (orch.md decision 129): the grid's shape with a shine passing over it where posters
 * come, the symbol beating softly elsewhere.
 *
 * @param {string} name the page: series, add, import, detail, calendar, activity or settings
 * @returns {HTMLElement} the view
 */
function loadingView(name) {
  if (name === 'series') {
    return el('div', { className: 'loading', 'aria-label': 'Loading' }, [
      el('div', { className: 'skeleton skeleton-bar' }),
      el(
        'div',
        { className: 'grid' },
        Array.from({ length: 18 }, () => el('div', { className: 'skeleton skeleton-card' })),
      ),
    ]);
  }
  if (name === 'calendar') {
    return el('div', { className: 'loading', 'aria-label': 'Loading' }, [
      el('div', { className: 'skeleton skeleton-bar' }),
      el(
        'div',
        { className: 'cal-grid' },
        Array.from({ length: 35 }, () => el('div', { className: 'skeleton skeleton-day' })),
      ),
    ]);
  }
  return el('div', { className: 'loading loading-symbol', 'aria-label': 'Loading' }, [
    el('img', { src: 'catasonarr-icon.svg', alt: '', width: 72, height: 72 }),
    el('p', { className: 'muted', textContent: 'Loading…' }),
  ]);
}

/**
 * When a call failed, for the logs (orch.md decision 129): the time (here and in UTC), the call, its answer's code
 * and its trace id, with Copy details and, when there is a trace id, the request in Grafana (Tempo).
 *
 * @param {object} request method, path, time, status and traceId of the call
 * @returns {{list: HTMLElement, actions: HTMLElement}} the details and their buttons
 */
function problemDetails(request) {
  const rows = [
    ['When', `${request.time.toLocaleString()} (${request.time.toISOString()})`],
    ['Request', `${request.method} ${request.path}`],
    ['Answer', request.status ? String(request.status) : 'none'],
    ['Trace id', request.traceId || '—'],
  ];
  const text = rows.map(([k, v]) => `${k}: ${v}`).join('\n');
  const copy = button('Copy details', 'Copy the time, the request, the answer and the trace id', () =>
    navigator.clipboard.writeText(text).then(
      () => toast('Details copied'),
      (e) => toast(e.message, true),
    ),
  );
  const grafana =
    request.traceId && versionInfo && versionInfo.grafanaUrl
      ? el('a', {
          className: 'button-link',
          href: traceUrl(versionInfo.grafanaUrl, request.traceId),
          target: '_blank',
          rel: 'noopener',
          textContent: 'Open in Grafana',
          tip: 'This request in Grafana (Tempo), step by step; from there, its logs in Loki',
        })
      : null;
  return {
    list: el(
      'dl',
      { className: 'problem-details' },
      rows.flatMap(([k, v]) => [el('dt', { textContent: k }), el('dd', { textContent: v })]),
    ),
    actions: el('span', { className: 'problem-actions' }, [copy, grafana]),
  };
}

/**
 * Grafana's Explore on a trace in Tempo.
 *
 * @param {string} grafana Grafana's address
 * @param {string} traceId the trace id
 * @returns {string} the address
 */
function traceUrl(grafana, traceId) {
  const pane = {
    datasource: 'tempo',
    queries: [{ refId: 'A', datasource: { type: 'tempo', uid: 'tempo' }, queryType: 'traceql', query: traceId }],
    range: { from: 'now-6h', to: 'now' },
  };
  return `${grafana}/explore?schemaVersion=1&orgId=1&panes=${encodeURIComponent(JSON.stringify({ a: pane }))}`;
}

/**
 * What a page that did not load shows: when Catasonarr is not answering (restarting after a deploy, or out of
 * reach), a card that tries again every 5 s; otherwise the error, with Try again.
 *
 * @param {Error} e what went wrong
 * @param {number} mine the page change it belongs to, so a later page stops its retries
 * @returns {HTMLElement} the card
 */
function problemCard(e, mine) {
  const down = e.unavailable || e instanceof TypeError;
  const status = el('p', { className: 'muted small' });
  const details = e.request ? problemDetails(e.request) : null;
  const card = el('div', { className: 'problem' }, [
    el('div', { className: 'problem-icon', textContent: '!', 'aria-hidden': 'true' }),
    el('h2', { textContent: down ? 'Catasonarr is not answering' : 'This page did not load' }),
    el('p', {
      textContent: down
        ? 'It may be restarting after a deploy, or meloes is out of reach. The page comes back by itself.'
        : e.message,
    }),
    status,
    el('div', { className: 'problem-actions' }, [
      button('Try again', 'Load this page again now', () => route(), 'primary'),
      details ? details.actions : null,
    ]),
    details ? details.list : null,
  ]);
  if (down) {
    let left = 5;
    status.textContent = `Trying again in ${left} s…`;
    const timer = setInterval(() => {
      if (generation !== mine) {
        clearInterval(timer);
        return;
      }
      left -= 1;
      status.textContent = left > 0 ? `Trying again in ${left} s…` : 'Trying again…';
      if (left <= 0) {
        clearInterval(timer);
        route();
      }
    }, 1000);
  }
  return card;
}

// ── Live updates (orch.md decision 118) ─────────────────────────────────────────

/** Changes waiting to be told in one notice; told every 2 s. */
const pendingNotices = [];

/** When the page is drawn again after a change: once the burst is over, at most every 2 s. */
let redrawTimer = null;

/**
 * Draws the page shown again after a change, keeping where it was scrolled; a burst of changes (the 12-hourly
 * refresh) draws it once.
 *
 * @param {() => Promise<void>} draw the page's own drawing
 */
function redraw(draw) {
  clearTimeout(redrawTimer);
  const mine = generation;
  redrawTimer = setTimeout(async () => {
    if (mine !== generation) {
      return; // another page by now
    }
    const y = window.scrollY;
    try {
      await draw();
      window.scrollTo(0, y);
    } catch (e) {
      toast(`Not updated: ${e.message}`, true);
    }
  }, 500);
}

/**
 * Who made a change, as a person reads it.
 *
 * @param {string} [actor] a user, api-key@<address>, an address, or catasonarr
 * @returns {string} e.g. "API key (10.0.0.5)"
 */
function actorName(actor) {
  if (!actor) {
    return 'someone';
  }
  if (actor === 'catasonarr') {
    return 'Catasonarr';
  }
  const key = actor.match(/^api-key@(.+)$/);
  return key ? `API key (${key[1]})` : actor;
}

/** Tells the changes of the last 2 s in one notice: one by one when few, counted when many. */
function tellChanges() {
  if (!pendingNotices.length) {
    return;
  }
  const changes = pendingNotices
    .splice(0)
    // The background runs have their badge: no notice for each (orch.md decision 153)
    .filter(
      (c) => c.entity !== 'task' && !(c.actor === 'catasonarr' && ['rss', 'recyclebin', 'command'].includes(c.entity)),
    );
  if (!changes.length) {
    return;
  }
  if (changes.length <= 3) {
    toast(changes.map((c) => `${c.subject || c.entity} ${c.action} by ${actorName(c.actor)}`).join(' · '));
    return;
  }
  const counts = new Map();
  changes.forEach((c) => {
    const key = `${c.entity} ${c.action}`;
    counts.set(key, (counts.get(key) || 0) + 1);
  });
  toast(`${changes.length} changes: ${[...counts].map(([k, n]) => `${n} ${k}`).join(', ')}`);
}

/**
 * Listens to Catasonarr's changes through the WebSocket /api/v1/updates, and connects again when it closes,
 * waiting a little longer each time; after a reconnection the page is drawn again, for what it missed.
 *
 * @param {number} [wait] seconds before the next attempt
 * @param {boolean} [missed] whether changes may have been missed
 */
function listen(wait = 1, missed = false) {
  const scheme = window.location.protocol === 'https:' ? 'wss' : 'ws';
  const socket = new WebSocket(`${scheme}://${window.location.host}/api/v1/updates`);
  socket.addEventListener('open', () => {
    if (missed) {
      route();
    }
  });
  socket.addEventListener('message', (message) => {
    let change;
    try {
      change = JSON.parse(message.data);
    } catch {
      return;
    }
    pendingNotices.push(change);
    if (['task', 'command'].includes(change.entity)) {
      tasksBadgeSoon(); // the badge of what runs (orch.md decision 153)
    }
    if (onChange) {
      onChange(change);
    }
  });
  socket.addEventListener('close', () => {
    setTimeout(() => listen(Math.min(wait * 2, 30), true), wait * 1000);
  });
}

/** Posts the logout form, which ends Catasonarr's session and Dex's. */
function signOut() {
  const form = document.createElement('form');
  form.method = 'post';
  form.action = '/logout';
  const token = document.createElement('input');
  token.type = 'hidden';
  token.name = '_csrf';
  token.value = csrfToken();
  form.append(token);
  document.body.append(form);
  form.submit();
}

/** Catasonarr's version and build time, from /api/v1/version; null until read. */
let versionInfo = null;

/**
 * Catasonarr's version as the page shows it.
 *
 * @returns {string} e.g. v0.1.0 · built 30/11/2026, 23:10
 */
function versionText() {
  if (!versionInfo) {
    return 'Version unknown';
  }
  const built = versionInfo.buildTime ? ` · built ${dateTime(versionInfo.buildTime)}` : '';
  return `v${versionInfo.version}${built}`;
}

/** Shows Catasonarr's version at the bottom of the side bar (orch.md decision 127). */
async function showVersion() {
  try {
    versionInfo = await api('GET', '/api/v1/version');
  } catch {
    return; // the side bar simply shows no version
  }
  const box = document.querySelector('[data-testid="version"]');
  box.textContent = `v${versionInfo.version}`;
  box.dataset.tip = versionInfo.buildTime ? `Catasonarr, built ${dateTime(versionInfo.buildTime)}` : 'Catasonarr';
  box.hidden = false;
}

/** Shows the signed-in user and Sign out, when Catasonarr runs with login. */
async function showUser() {
  const response = await fetch('/api/v1/session');
  if (response.status === 401) {
    window.location.reload(); // the session expired: the reload goes through Dex
    return;
  }
  const session = await response.json();
  if (!session.login) {
    return;
  }
  const user = document.querySelector('[data-testid="user"]');
  user.querySelector('[data-testid="user-name"]').textContent = session.user;
  user.querySelector('[data-testid="user-initial"]').textContent = (session.user || '?').charAt(0);
  user.querySelector('[data-testid="sign-out"]').addEventListener('click', signOut);
  user.hidden = false;
}

window.addEventListener('hashchange', route);
showUser();
showVersion();
route();
listen();
setInterval(tellChanges, 2000);
refreshTasksBadge();
setInterval(refreshTasksBadge, 30000);
