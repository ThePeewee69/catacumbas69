// The signed-in user, Sign out, and Catasonarr's version in the side bar (orch.md decision 127).

/** Posts the logout form, which ends Catasonarr's session and Dex's. */
function signOut() {
  const form = document.createElement('form');
  form.method = 'post';
  form.action = '/logout';
  const token = document.createElement('input');
  token.type = 'hidden';
  token.name = '_csrf';
  token.value = csrfToken();
  form.append(token);
  document.body.append(form);
  form.submit();
}

/** Catasonarr's version and build time, from /api/v1/version; null until read. */
let versionInfo = null;

/**
 * Catasonarr's version as the page shows it.
 *
 * @returns {string} e.g. v0.1.0 · built 30/11/2026, 23:10
 */
function versionText() {
  if (!versionInfo) {
    return 'Version unknown';
  }
  const built = versionInfo.buildTime ? ` · built ${dateTime(versionInfo.buildTime)}` : '';
  return `v${versionInfo.version}${built}`;
}

/** Shows Catasonarr's version at the bottom of the side bar (orch.md decision 127). */
async function showVersion() {
  try {
    versionInfo = await api('GET', '/api/v1/version');
  } catch {
    return; // the side bar simply shows no version
  }
  const box = document.querySelector('[data-testid="version"]');
  box.textContent = `v${versionInfo.version}`;
  box.dataset.tip = versionInfo.buildTime ? `Catasonarr, built ${dateTime(versionInfo.buildTime)}` : 'Catasonarr';
  box.hidden = false;
}

/** Shows the signed-in user and Sign out, when Catasonarr runs with login. */
async function showUser() {
  const response = await fetch('/api/v1/session');
  if (response.status === 401) {
    window.location.reload(); // the session expired: the reload goes through Dex
    return;
  }
  const session = await response.json();
  if (!session.login) {
    return;
  }
  const user = document.querySelector('[data-testid="user"]');
  user.querySelector('[data-testid="user-name"]').textContent = session.user;
  user.querySelector('[data-testid="user-initial"]').textContent = (session.user || '?').charAt(0);
  user.querySelector('[data-testid="sign-out"]').addEventListener('click', signOut);
  user.hidden = false;
}
