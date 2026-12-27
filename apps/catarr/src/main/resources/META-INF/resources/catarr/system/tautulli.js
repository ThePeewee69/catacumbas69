// Settings → Tautulli (orch.md decision 217): where Tautulli is and its key, which is never shown.

/**
 * Tautulli's address and key: Save keeps them only once Tautulli accepts them, and the menu shows Statistics from then
 * on; Remove forgets them.
 *
 * @param {() => void} changed called once they are kept or removed
 * @returns {Promise<HTMLElement>} the section
 */
async function tautulliSection(changed) {
  const t = await api('GET', '/api/v1/tautulli');
  const result = el('p', { className: 'test-result', role: 'status' });
  const say = (text, state = '') => {
    result.className = `test-result ${state}`;
    result.textContent = text;
  };
  const url = textField(t.url, 'Tautulli’s address as Catasonarr reaches it, with its path if it has one', {
    placeholder: 'http://tautulli:8181',
    'aria-label': 'Tautulli’s address',
  });
  const apiKey = el('input', {
    type: 'password',
    value: t.apiKey,
    autocomplete: 'off',
    'aria-label': 'Tautulli’s key',
    tip: 'Kept and never shown; ******** is the one kept',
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
  const values = () => ({ url: url.value.trim(), apiKey: apiKey.value.trim() });
  const state = !t.configured
    ? 'Not set: Statistics is not in the menu.'
    : t.failedSince
      ? `${t.refused ? 'Tautulli refuses the key' : 'Tautulli does not answer'} since ${dateTime(t.failedSince)}: ${t.error || ''}`
      : t.lastSuccess
        ? `Read ${dateTime(t.lastSuccess)}; read again every hour (System → Tasks).`
        : 'Accepted; its history is being read.';
  return el('section', {}, [
    el('h2', { textContent: 'Tautulli' }),
    el('p', {
      className: 'muted',
      textContent: `Tautulli knows who watched what in Plex. With its key, ${APP.name} shows Statistics in the menu, and keeps each episode watched to its end, with the person’s name; never their address nor device. The key is in Tautulli → Settings → Web Interface.`,
    }),
    el('p', { textContent: state }),
    el('div', { className: 'form' }, [...formRow('Address', url), ...formRow('Key', apiKey)]),
    result,
    el('div', { className: 'toolbar' }, [
      button(
        'Test',
        'Ask Tautulli whether it accepts this key',
        run('Testing…', async () => {
          await api('POST', '/api/v1/tautulli/test', values());
          say('Tautulli accepts the key', 'passed');
        }),
      ),
      button(
        'Save',
        'Test the key and keep it; refused unless Tautulli accepts it',
        run('Saving…', async () => {
          await api('PUT', '/api/v1/tautulli', values());
          toast('Tautulli accepted the key: Statistics is in the menu');
          changed();
        }),
        'primary',
      ),
      t.configured
        ? button(
            'Remove',
            'Forget the address and the key; Statistics leaves the menu. Asks first',
            run('Removing…', async () => {
              if (
                window.confirm('Forget Tautulli’s address and key? Statistics leaves the menu; what was read stays.')
              ) {
                await api('DELETE', '/api/v1/tautulli');
                changed();
              }
            }),
            'danger',
          )
        : null,
    ]),
  ]);
}
