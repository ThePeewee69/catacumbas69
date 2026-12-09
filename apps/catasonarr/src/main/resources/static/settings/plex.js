// Settings → Plex: signing in and the library to tell.

/**
 * Plex: told to scan a series' folder after each import; the token is in a Secret, never here.
 *
 * @param {HTMLElement} tabs the tabs
 */
async function plexSettings(tabs) {
  const s = await api('GET', '/api/v3/catasonarr/settings');
  const form = await settingsForm(
    'Plex',
    'After each import Plex scans the series’ folder.',
    '/api/v3/catasonarr/settings',
    [
      { key: 'plexEnabled', label: 'Tell Plex', type: 'bool', tip: 'Ask Plex to scan the series after each import' },
      { key: 'plexUrl', label: 'Plex’s address', type: 'text', tip: 'e.g. http://plex.example:32400' },
      {
        key: 'plexMapFrom',
        label: 'Path in Catasonarr',
        type: 'text',
        tip: 'When Plex sees the library under another path: Catasonarr’s, e.g. /data',
      },
      { key: 'plexMapTo', label: 'Same path in Plex', type: 'text', tip: 'And Plex’s, e.g. /media' },
    ],
  );
  const url = form.querySelector('input:not([type=checkbox])');
  const test = async () => {
    try {
      const answer = await api('POST', '/api/v3/catasonarr/plex/test', { plexUrl: url.value });
      toast(`Plex answered; TV libraries: ${answer.libraries.join(', ') || 'none'}`);
    } catch (e) {
      toast(e.message, true);
    }
  };
  const signIn = () => {
    // Opened during the click itself, so no pop-up blocker stops it; plex.tv's page goes in it once Catasonarr has
    // the PIN (orch.md decision 126)
    const win = window.open('', 'plex-auth', 'width=800,height=760');
    api('POST', '/api/v1/plex/auth').then(
      (pin) => {
        if (win) {
          win.location.href = pin.url;
        } else {
          window.open(pin.url, '_blank');
        }
        waitForPlex(pin.id, win);
      },
      (e) => {
        if (win) {
          win.close();
        }
        toast(e.message, true);
      },
    );
  };
  form
    .querySelector('.toolbar')
    .append(
      button('Test', 'Check that Plex answers with the token', test),
      button(
        'Authenticate with Plex.tv',
        'Sign in to Plex in a new window; Catasonarr gets the token and keeps it, never shown',
        signIn,
      ),
    );
  form.insertBefore(
    el('p', {
      className: s.plexTokenSet ? 'muted' : 'empty',
      textContent: s.plexTokenSet
        ? 'Signed in to Plex: Catasonarr keeps the token, never shown. Authenticate again to change the account.'
        : 'Not signed in to Plex yet: Authenticate with Plex.tv.',
    }),
    form.querySelector('.form'),
  );
  page.replaceChildren(tabs, form);
  onChange = null;
}

/**
 * Asks Catasonarr every 2 s whether the Plex sign-in ended, for up to 5 minutes, and shows Settings → Plex again
 * when it did (orch.md decision 126).
 *
 * @param {number} id the PIN's id at plex.tv
 * @param {Window|null} win the sign-in window, closed at the end
 */
function waitForPlex(id, win) {
  let tries = 0;
  let closedFor = 0;
  const timer = setInterval(async () => {
    tries += 1;
    closedFor = win && win.closed ? closedFor + 1 : 0;
    try {
      const answer = await api('GET', `/api/v1/plex/auth/${id}`);
      if (answer.done) {
        clearInterval(timer);
        if (win && !win.closed) {
          win.close();
        }
        toast('Signed in to Plex');
        route();
        return;
      }
    } catch (e) {
      clearInterval(timer);
      toast(e.message, true);
      return;
    }
    if (tries >= 150 || closedFor >= 3) {
      clearInterval(timer);
      toast('The Plex sign-in did not end: Authenticate with Plex.tv again', true);
    }
  }, 2000);
}
