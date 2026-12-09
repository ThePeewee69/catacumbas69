// Wanted → Upgrading, and Keep upgrading these series (orch.md decision 161).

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
