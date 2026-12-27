// Catasonarr's pages (orch.md decisions 109, 112, 114, 115 and 122): the series, adding a series, importing the series
// already on the NAS, a series with its episodes, files and searches, the activity (queue, history, blocklist) and
// the settings. They use Sonarr's API v3 with the Dex session and the CSRF token, as Sonarr's own page uses it.
// This file is loaded last: the others only declare; it starts the page (orch.md decision 165).

/** Draws the page the address asks for. */
async function route() {
  generation += 1;
  const mine = generation;
  onChange = null;
  hideTip();
  closeDayCard();
  // What follows ? is the page's own: the whole history's filters (orch.md decision 213)
  const [hash, query] = (window.location.hash || '#/').split('?');
  const detail = hash.match(/^#\/series\/(\d+)$/);
  const sub = hash.match(/^#\/(activity|settings|wanted|system|statistics)(?:\/([a-z]+))?$/);
  const name = detail
    ? 'series'
    : sub
      ? sub[1]
      : { '#/add': 'add', '#/import': 'import', '#/calendar': 'calendar' }[hash] || 'series';
  // Orch.md decision 202: the Library check is the Series' (System → Health before)
  if (hash === '#/system/health') {
    window.location.replace('#/library-check');
    return;
  }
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
      await activityPage(sub[2] || 'queue', new URLSearchParams(query));
    } else if (name === 'statistics') {
      const tab = ['watched', 'unwatched', 'downloads'].includes(sub[2]) ? sub[2] : 'space';
      await statisticsPage(tab, new URLSearchParams(query));
    } else if (name === 'system') {
      await systemPage(sub[2] || 'now');
    } else if (name === 'wanted') {
      await wantedPage(['cutoff', 'upgrading'].includes(sub[2]) ? sub[2] : 'missing');
    } else if (name === 'calendar') {
      await calendarPage();
    } else if (hash === '#/library-check') {
      await libraryCheckPage();
    } else {
      await seriesPage();
    }
  } catch (e) {
    page.replaceChildren(problemCard(e, mine));
  }
}

window.addEventListener('hashchange', route);

// The calendar's peek and day card go with a scroll, as the tooltips do (catarr's tooltip.js, orch.md decision 180)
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

showUser();

showVersion();

route();

listen();

setInterval(tellChanges, 2000);

refreshTasksBadge();

setInterval(refreshTasksBadge, 30000);

refreshAttentionBadge();

setInterval(refreshAttentionBadge, 30000);

statisticsMenu();

// A download removed, failed, completed or imported changes it at once, from here, another browser or Catasonarr
// (orch.md decision 208); the 30 s catch what tells no event, such as a torrent that stalls
liveWatchers.push((change) => {
  if (['queue', 'download'].includes(change.entity)) {
    attentionBadgeSoon();
  }
  // Tautulli's key kept or removed, here or in another browser: Statistics comes or goes (orch.md decision 217)
  if (change.entity === 'tautulli') {
    statisticsMenu();
  }
});
