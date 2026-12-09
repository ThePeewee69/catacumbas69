// Settings → Profiles: release profiles, delay profiles and remote path mappings.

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
