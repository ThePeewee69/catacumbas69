// Settings → Quality profiles (orch.md decisions 150 and 151): the list, the default and the editor.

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
