// Settings → Indexers: their health, groups (OK, quarantine, untested), Jackett and RSS.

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
