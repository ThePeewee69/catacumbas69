// Settings → General → Notices (orch.md decision 198): which changes are told at the bottom right.

/**
 * Who makes changes, as the notices' rules name them: key, column heading and tip.
 *
 * @returns {Array<[string, string, string]>} user, apiKey and app
 */
function noticeWhos() {
  return [
    ['user', 'People', 'Changes made by someone signed in, on this page or another'],
    ['apiKey', 'API keys', 'Changes sent with the API key: Prowlarr, Bazarr, Seerr, Homarr, Recyclarr'],
    ['app', APP.name, `Changes ${APP.name} makes on its own: its background runs, imports, refreshes`],
  ];
}

/**
 * Which kinds of change are told in a notice: each kind seen, by who made it; ticked is told. Save keeps it for every
 * browser (audited); a notice's Notify switch changes one too.
 *
 * @returns {Promise<HTMLElement>} the section
 */
async function noticesSection() {
  const rules = await api('GET', '/api/v1/notices');
  const hidden = new Set(rules.hidden);
  const boxes = [];
  const rows = rules.kinds.map((kind) => {
    const [entity, action] = kind.split('.');
    return el('tr', {}, [
      el('td', { textContent: `${entity} ${action}` }),
      ...noticeWhos().map(([who, heading]) => {
        const key = `${kind}@${who}`;
        // The application's own background runs have their badge and are never told (orch.md decision 153)
        const never = who === 'app' && ['rss', 'recyclebin', 'command'].includes(entity);
        const box = never
          ? tickBox(false, 'Never told: the background runs have their badge at the top')
          : tickBox(!hidden.has(key), `Tell “${entity} ${action}” by ${heading.toLowerCase()}`);
        box.disabled = never;
        box.dataset.key = key;
        if (!never) {
          boxes.push(box);
        }
        return el('td', { className: 'notice-tick' }, [box]);
      }),
    ]);
  });
  const save = async () => {
    try {
      const now = await api('PUT', '/api/v1/notices', {
        hidden: boxes.filter((b) => !b.checked).map((b) => b.dataset.key),
      });
      hiddenNotices = new Set(now.hidden);
      toast('Notices saved');
    } catch (e) {
      toast(e.message, true);
    }
  };
  return el('section', {}, [
    el('h2', { textContent: 'Notices' }),
    el('p', {
      className: 'muted',
      textContent:
        'Which changes are told at the bottom right, by who made them. Ticked is told; the kinds appear as they happen. For every browser.',
    }),
    rows.length
      ? el('table', { className: 'notices-table' }, [
          el('thead', {}, [
            el('tr', {}, [
              el('th', { textContent: 'Change' }),
              ...noticeWhos().map(([, heading, tip]) => el('th', { textContent: heading, tip })),
            ]),
          ]),
          el('tbody', {}, rows),
        ])
      : el('p', { className: 'muted', textContent: 'No changes seen yet.' }),
    el('div', { className: 'toolbar' }, [button('Save', 'Save which changes are told', save, 'primary')]),
  ]);
}
