// A series' names (orch.md decision 146): the one it goes by, chosen among its names.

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
