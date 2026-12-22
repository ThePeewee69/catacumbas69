// Interactive search (orch.md decision 122): every indexer's releases for an episode or a season, and grabbing one.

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
 * whose test failed, are left out. Above the results, the search can be changed and run again: free text, sent as
 * written, or one of the series' titles; a title can be saved for the series' searches (orch.md decision 181).
 *
 * @param {string} query episodeId=… or seriesId=…&seasonNumber=…
 * @param {string} label what is searched, for the title
 */
async function interactiveSearch(query, label) {
  let current = null;
  let closed = false;
  const results = el('div', { className: 'search-results' });
  const bar = el('div', { className: 'search-bar' });
  const dialog = modal(
    `Interactive search: ${label}`,
    [
      bar,
      results,
      el('div', { className: 'browser-actions' }, [button('Close', 'Close the search', () => dialog.close())]),
    ],
    'wide',
  );
  const stopCurrent = () => {
    if (current && current.id) {
      api('POST', `/api/v1/release/search/${current.id}/stop`).catch(() => {});
    }
  };
  dialog.addEventListener('close', () => {
    closed = true;
    stopCurrent();
  });
  const run = (term) => {
    stopCurrent();
    const search = { id: null, term };
    current = search;
    releaseSearch(query, search, results, () => closed || current !== search);
  };
  searchBar(query, bar, run);
  run(null);
}

/**
 * The bar above the results (orch.md decision 181): what is searched for, the series' titles to pick from, saving a
 * title for the series, and Search. Left as it came, the usual search runs (ids, then every title); changed, the
 * text is searched as written, with no ids and nothing added.
 *
 * @param {string} query episodeId=… or seriesId=…&seasonNumber=…
 * @param {HTMLElement} bar where it goes
 * @param {function(string|null): void} run runs a search: the text, or null for the usual one
 */
async function searchBar(query, bar, run) {
  let terms;
  try {
    terms = await api('GET', `/api/v1/release/terms?${query}`);
  } catch (e) {
    bar.replaceChildren(el('p', { className: 'muted small', textContent: `Titles not loaded: ${e.message}` }));
    return;
  }
  const input = textField(terms.term, 'What the indexers are asked for: free text, sent as written', {
    className: 'search-term',
    spellcheck: false,
  });
  const saveTip = 'Also search this series by this title from now on, first (its season or episode is left out)';
  const save = tickBox(false, saveTip);
  save.id = 'search-term-save';
  const titles = el('details', { className: 'search-titles' });
  const go = async () => {
    const text = input.value.trim();
    if (!text) {
      toast('Write what to search for', true);
      return;
    }
    if (save.checked) {
      try {
        const answer = await api('POST', `/api/v1/series/${terms.seriesId}/search-terms`, { term: text });
        toast(`“${answer.saved}” saved: the series is searched by it too, first`);
        save.checked = false;
        terms.titles = await reloadTitles(query, terms);
        drawTitles();
      } catch (e) {
        toast(e.message, true);
        return;
      }
    }
    run(text === terms.term ? null : text);
  };
  const pick = (title) => {
    input.value = terms.suffix ? `${title} ${terms.suffix}` : title;
    titles.open = false;
    input.focus();
  };
  const forget = async (title) => {
    try {
      await api('DELETE', `/api/v1/series/${terms.seriesId}/search-terms?term=${encodeURIComponent(title)}`);
      toast(`“${title}” forgotten`);
      terms.titles = await reloadTitles(query, terms);
      drawTitles();
    } catch (e) {
      toast(e.message, true);
    }
  };
  const drawTitles = () => {
    titles.replaceChildren(
      el('summary', { textContent: 'Titles', tip: "Search by one of the series' titles" }),
      el(
        'ul',
        { className: 'search-title-list' },
        terms.titles.map((t) =>
          el('li', { className: t.kind === 'saved' ? 'saved' : '' }, [
            el('button', {
              type: 'button',
              className: 'search-title-pick',
              textContent: t.title,
              tip: `Search for ${t.title}${terms.suffix ? ` ${terms.suffix}` : ''}`,
              onclick: () => pick(t.title),
            }),
            el('span', { className: 'muted small', textContent: TITLE_KINDS[t.kind] || t.kind }),
            t.kind === 'saved'
              ? el('button', {
                  type: 'button',
                  className: 'search-title-x',
                  textContent: '×',
                  tip: `Stop searching the series by ${t.title}`,
                  'aria-label': `Forget ${t.title}`,
                  onclick: () => forget(t.title),
                })
              : null,
          ]),
        ),
      ),
    );
  };
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      go();
    }
  });
  drawTitles();
  bar.replaceChildren(
    input,
    titles,
    el('label', { htmlFor: 'search-term-save', tip: saveTip }, [save, 'Save for the series']),
    button('Search', 'Search the indexers for this text (left as it came: the usual search)', go, 'primary'),
  );
}

/**
 * Grabs a release whose episodes its name did not say (orch.md decision 183, Sonarr's Override and grab): the
 * episodes of the series searched, its quality, languages and download client are chosen; the rules are asked with
 * what was chosen, and if they reject it the grab is confirmed first.
 *
 * @param {string} query episodeId=… or seriesId=…&seasonNumber=… of the search
 * @param {object} r the release
 * @param {function(): void} grabbed called once it is grabbed
 */
async function chooseAndGrab(query, r, grabbed) {
  let terms;
  let episodes;
  let definitions;
  let languages;
  let clients;
  try {
    terms = await api('GET', `/api/v1/release/terms?${query}`);
    [episodes, definitions, languages, clients] = await Promise.all([
      api('GET', `/api/v3/episode?seriesId=${terms.seriesId}`),
      api('GET', '/api/v3/qualitydefinition'),
      api('GET', '/api/v3/language'),
      api('GET', '/api/v3/downloadclient'),
    ]);
  } catch (e) {
    toast(e.message, true);
    return;
  }
  const asked = new URLSearchParams(query);
  const askedEpisode = episodes.find((e) => String(e.id) === asked.get('episodeId'));
  const seasons = [...new Set(episodes.map((e) => e.seasonNumber))].sort((a, b) => a - b);
  const readSeason = seasons.includes(r.seasonNumber) && r.seasonNumber > 0 ? r.seasonNumber : null;
  const firstSeason = readSeason ?? (askedEpisode ? askedEpisode.seasonNumber : Number(asked.get('seasonNumber')));
  const season = select(
    seasons.map((n) => [n, n === 0 ? 'Specials' : `Season ${n}`]),
    firstSeason,
    { tip: 'The season of the release' },
  );
  const ticks = new Map();
  const list = el('div', { className: 'choose-episodes' });
  const all = tickBox(false, 'Every episode of the season: a season pack');
  const drawEpisodes = (first) => {
    const n = Number(season.value);
    const ofSeason = episodes.filter((e) => e.seasonNumber === n).sort((a, b) => a.episodeNumber - b.episodeNumber);
    const read = first && readSeason === n ? r.episodeNumbers || [] : [];
    const wanted = (e) => {
      if (!first) {
        return false;
      }
      if (read.length) {
        return read.includes(e.episodeNumber);
      }
      return askedEpisode ? askedEpisode.id === e.id : r.fullSeason || !askedEpisode;
    };
    ticks.clear();
    list.replaceChildren(
      ...ofSeason.map((e) => {
        const tick = tickBox(wanted(e), `${e.title || 'Episode'}`);
        tick.id = `choose-ep-${e.id}`;
        tick.addEventListener('change', () => {
          all.checked = [...ticks.values()].every((t) => t.checked);
        });
        ticks.set(e.id, tick);
        return el('label', { htmlFor: tick.id }, [
          tick,
          `${String(e.episodeNumber).padStart(2, '0')} ${e.title || ''}`.trim(),
        ]);
      }),
    );
    all.checked = ticks.size > 0 && [...ticks.values()].every((t) => t.checked);
  };
  all.addEventListener('change', () => ticks.forEach((t) => (t.checked = all.checked)));
  season.addEventListener('change', () => drawEpisodes(false));
  drawEpisodes(true);
  const quality = select(
    [...definitions].sort((a, b) => a.weight - b.weight).map((d) => [d.quality.id, d.title || d.quality.name]),
    r.quality?.quality?.id ?? 0,
    { tip: 'The quality of the release, if its name does not say it right' },
  );
  const chosenLanguages = new Map((r.languages || []).map((l) => [l.id, l]));
  const languageChips = el('span', { className: 'choose-languages' });
  const addLanguage = select([['', 'Add…'], ...languages.map((l) => [l.id, l.name])], '', {
    tip: 'Add a language of the release',
  });
  const drawLanguages = () =>
    languageChips.replaceChildren(
      ...[...chosenLanguages.values()].map((l) =>
        el('span', { className: 'filter-chip' }, [
          l.name,
          el('button', {
            type: 'button',
            className: 'filter-chip-x',
            textContent: '×',
            'aria-label': `Remove ${l.name}`,
            onclick: () => {
              chosenLanguages.delete(l.id);
              drawLanguages();
            },
          }),
        ]),
      ),
      addLanguage,
    );
  addLanguage.addEventListener('change', () => {
    const l = languages.find((x) => String(x.id) === addLanguage.value);
    if (l) {
      // A language known replaces Unknown
      chosenLanguages.delete(0);
      chosenLanguages.set(l.id, l);
    }
    addLanguage.value = '';
    drawLanguages();
  });
  drawLanguages();
  const client = select(
    [['', 'As usual (tags and indexer)'], ...clients.filter((c) => c.enable).map((c) => [c.id, c.name])],
    '',
    { tip: 'The download client for this grab only' },
  );
  const go = async () => {
    const episodeIds = [...ticks].filter(([, t]) => t.checked).map(([id]) => id);
    if (!episodeIds.length) {
      toast('Choose one or more episodes', true);
      return;
    }
    const body = {
      guid: r.guid,
      indexerId: r.indexerId,
      shouldOverride: true,
      seriesId: terms.seriesId,
      episodeIds,
      quality: { quality: { id: Number(quality.value) }, revision: r.quality?.revision },
      languages: [...chosenLanguages.values()],
      downloadClientId: client.value ? Number(client.value) : null,
    };
    try {
      const check = await api('POST', '/api/v1/release/check', body);
      if (!check.approved && !window.confirm(`Grab it anyway?\n\n${check.rejections.join('\n')}`)) {
        return;
      }
      await api('POST', '/api/v3/release', body);
      dialog.close();
      grabbed();
      toast(`Grabbed ${r.title}`);
    } catch (e) {
      toast(e.message, true);
    }
  };
  const dialog = modal(`Choose what ${r.title} is`, [
    el('p', {
      className: 'muted small',
      textContent: 'Its name does not say which episodes it has: choose them, and its quality and languages.',
    }),
    el('div', { className: 'form' }, [
      el('label', { textContent: 'Series' }),
      el('span', { textContent: terms.seriesTitle }),
      ...formRow('Season', season),
      ...formRow('Every episode', all),
      el('label', { textContent: 'Episodes' }),
      list,
      ...formRow('Quality', quality),
      el('label', { textContent: 'Languages' }),
      languageChips,
      ...formRow('Download client', client),
    ]),
    el('div', { className: 'browser-actions' }, [
      button('Cancel', 'Grab nothing', () => dialog.close()),
      button('Grab', 'Check it with what was chosen, then grab it', go, 'primary'),
    ]),
  ]);
}

/** What each kind of title is called in the list (orch.md decision 181). */
const TITLE_KINDS = {
  saved: 'saved',
  goesBy: 'goes by',
  original: 'original',
  portuguese: 'pt-PT',
  english: 'English',
  tvmaze: 'TVmaze',
  alternate: 'alternate',
};

/**
 * The series' titles again, after one was saved or forgotten.
 *
 * @param {string} query episodeId=… or seriesId=…&seasonNumber=…
 * @param {object} terms what was loaded before
 * @returns {Promise<Array<object>>} the titles
 */
async function reloadTitles(query, terms) {
  try {
    return (await api('GET', `/api/v1/release/terms?${query}`)).titles;
  } catch {
    return terms.titles;
  }
}

/**
 * Runs one search and shows its releases in the results.
 *
 * @param {string} query episodeId=… or seriesId=…&seasonNumber=…
 * @param {{id: string|null, term: string|null}} search this search: its id is set once started
 * @param {HTMLElement} body where the results go
 * @param {function(): boolean} gone whether the search is no longer shown (closed or another one started)
 */
async function releaseSearch(query, search, body, gone) {
  const status = el('p', {
    className: 'muted',
    textContent: search.term ? `Searching the indexers for “${search.term}”…` : 'Searching the indexers…',
  });
  const list = el('ul', { className: 'indexer-progress' });
  const stop = button('Stop waiting', 'Decide on the releases found so far, without waiting for the others', () =>
    search.id ? api('POST', `/api/v1/release/search/${search.id}/stop`).catch(() => {}) : null,
  );
  body.replaceChildren(el('div', { className: 'search-status' }, [status, stop]), list);
  let found;
  try {
    const term = search.term ? `&term=${encodeURIComponent(search.term)}` : '';
    search.id = (await api('POST', `/api/v1/release/search?${query}${term}`)).id;
    for (;;) {
      found = await api('GET', `/api/v1/release/search/${search.id}`);
      if (found.done || gone()) {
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
    if (!gone()) {
      body.replaceChildren(el('p', { className: 'empty', textContent: `Search failed: ${e.message}` }));
    }
    return;
  }
  if (gone()) {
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
    if (!r.downloadAllowed) {
      // Its series or episodes not recognised: chosen by hand, as Sonarr's Override and grab (decision 183)
      chooseAndGrab(query, r, () => row.classList.add('grabbed'));
      return;
    }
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
  const filter = el('input', {
    type: 'search',
    className: 'release-text-filter',
    placeholder: 'Filter',
    autocomplete: 'off',
    spellcheck: false,
    tip: 'Only the releases with every word written, in any column (name, indexer, quality, languages, why rejected…)',
  });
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
    const words = filter.value.toLowerCase().split(/\s+/).filter(Boolean);
    const list = releases.filter(
      (r) => (!choices.approvedOnly || r.approved) && words.every((w) => releaseText(r).includes(w)),
    );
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
                textContent: words.length
                  ? `Nothing has “${filter.value.trim()}”${choices.approvedOnly ? ' among the approved' : ''}.`
                  : 'None is approved: untick “Only approved” to see them all, with why they were rejected.',
              }),
            ]),
          ]),
    );
  };
  filter.addEventListener('input', draw);
  approvedOnly.addEventListener('change', () => {
    choices.approvedOnly = approvedOnly.checked;
    keepReleaseChoices(choices);
    draw();
  });
  draw();
  // Orch.md decision 207: the indexers' line, the filter and the headings stay at the top while the releases scroll
  const head = el('div', { className: 'release-head' }, [
    answers,
    el('div', { className: 'release-filter' }, [
      filter,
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
  ]);
  new ResizeObserver(() => body.style.setProperty('--release-head', `${head.offsetHeight}px`)).observe(head);
  body.replaceChildren(
    head,
    el('table', { className: 'activity releases' }, [el('thead', {}, [el('tr', {}, headings)]), tbody]),
  );
}

/**
 * Everything a release shows, in small letters, for the filter (orch.md decision 181).
 *
 * @param {object} r the release
 * @returns {string} its text
 */
function releaseText(r) {
  if (r.text == null) {
    r.text = [
      r.title,
      r.indexer,
      bytes(r.size),
      qualityName(r.quality),
      ...(r.languages || []).map((l) => l.name),
      ...(r.customFormats || []).map((c) => c.name),
      ...(r.rejections || []),
    ]
      .filter(Boolean)
      .join(' ')
      .toLowerCase();
  }
  return r.text;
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
