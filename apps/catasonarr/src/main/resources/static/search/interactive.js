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
