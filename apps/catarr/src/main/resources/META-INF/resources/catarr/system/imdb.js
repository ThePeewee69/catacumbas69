// Settings → General → IMDb (orch.md decision 200): IMDb's daily files and OMDb's key.

/**
 * A file's size, as a person reads it.
 *
 * @param {number} [n] bytes
 * @returns {string} e.g. 212 MB
 */
function imdbFileSize(n) {
  return n ? `${Math.round(n / 1e6)} MB` : '';
}

/**
 * IMDb as the second source: where its daily files stand (Check now reads them on their own thread), and OMDb's key
 * (never shown; Save tests it first) with today's requests.
 *
 * @returns {Promise<HTMLElement>} the section
 */
async function imdbSection() {
  const status = await api('GET', '/api/v1/imdb');
  const result = el('p', { className: 'test-result', role: 'status' });
  const say = (text, state) => {
    result.className = `test-result ${state || ''}`;
    result.textContent = text;
  };
  const apiKey = el('input', {
    type: 'password',
    value: status.omdb.apiKey,
    autocomplete: 'off',
    'aria-label': 'OMDb’s key',
    tip: 'Kept and never shown; ******** keeps the one kept, empty removes it',
  });
  const run = (doing, work) => async (event) => {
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
  const files = (status.files || []).map((f) =>
    el('tr', {}, [
      el('td', { textContent: f.name }),
      el('td', { textContent: imdbFileSize(f.size) }),
      el('td', { textContent: f.lastModified || '' }),
      el('td', { textContent: f.downloadedAt ? dateTime(f.downloadedAt) : '' }),
    ]),
  );
  return el('section', {}, [
    el('h2', { textContent: 'IMDb' }),
    el('p', {
      className: 'muted',
      textContent:
        'IMDb is the second source after TVmaze: its rating, year, runtime, genres, end, and each episode’s title, runtime and day of airing win where IMDb says something; the numbering stays TVmaze’s. Its daily files (non-commercial, for personal use) are checked every 6 hours and read when IMDb changed them.',
    }),
    el('p', {
      textContent: status.loading
        ? 'Reading IMDb’s files now (System → Tasks)…'
        : status.loadedAt
          ? `Read ${dateTime(status.loadedAt)}: ${status.lastResult || ''} · ${status.series || 0} series, ${status.episodes || 0} episodes of the ${status.wanted || 0} in the library`
          : status.lastResult || 'Never read',
    }),
    files.length
      ? el('table', {}, [
          el('thead', {}, [
            el(
              'tr',
              {},
              ['File', 'Size', 'Changed by IMDb', 'Downloaded'].map((t) => el('th', { textContent: t })),
            ),
          ]),
          el('tbody', {}, files),
        ])
      : null,
    el('h3', { textContent: 'OMDb' }),
    el('p', {
      className: 'muted',
      textContent: `For the day each episode aired, which IMDb’s files lack. A free key (omdbapi.com, by email) allows 1,000 requests a day; Catasonarr makes ${status.omdb.dailyBudget} at most, ${status.omdb.usedToday} today, and keeps the answers.`,
    }),
    el('div', { className: 'form' }, [...formRow('Key', apiKey)]),
    result,
    el('div', { className: 'toolbar' }, [
      button(
        'Check now',
        'Download IMDb’s files IMDb changed and read them, on their own thread',
        run('Checking…', async () => {
          const r = await api('POST', '/api/v1/imdb/check');
          say(r.message, 'passed');
        }),
      ),
      button(
        'Test',
        'Ask OMDb once with this key (it counts in today’s requests)',
        run('Testing…', async () => {
          await api('POST', '/api/v1/omdb/test', { apiKey: apiKey.value });
          say('OMDb accepts the key', 'passed');
        }),
      ),
      button(
        'Save',
        'Test the key and keep it',
        run('Saving…', async () => {
          const o = await api('PUT', '/api/v1/omdb', { apiKey: apiKey.value });
          apiKey.value = o.apiKey;
          say(o.apiKey ? 'Key kept' : 'Key removed: OMDb is not asked', 'passed');
        }),
        'primary',
      ),
    ]),
  ]);
}
