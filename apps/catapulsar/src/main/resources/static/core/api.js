// Calls to Catapulsar's API with the session and the CSRF token (SEC-2), their problems, and the toasts.

/**
 * Extracts a readable message from an error body: RFC 9457 Problem Details (`detail`/`title`),
 * an `{ error }` / `{ message }` object (e.g. Spring's default error body), or plain text.
 * @param {object|string} body parsed response body
 * @param {string} fallback text to use when the body has no message
 * @returns {string} the message to show
 */
function problemMessage(body, fallback) {
  if (typeof body === 'string') return body || fallback;
  return body?.detail ?? body?.title ?? body?.error ?? body?.message ?? fallback;
}

/** Name of the cookie with Spring Security's CSRF token (SEC-2, orch.md decision 100). */
const CSRF_COOKIE = 'XSRF-TOKEN';

/** Header that carries the token back on every change. */
const CSRF_HEADER = 'X-XSRF-TOKEN';

/**
 * Reads the CSRF token from its cookie; empty without login (profile no-auth), where none is needed.
 * @returns {string} the token, or ''
 */
function csrfToken() {
  const cookie = document.cookie.split('; ').find((c) => c.startsWith(CSRF_COOKIE + '='));
  return cookie ? decodeURIComponent(cookie.slice(CSRF_COOKIE.length + 1)) : '';
}

/** Whether the page is already reloading because the session ended, so that it reloads once. */
let reloadingForLogin = false;

/**
 * The part of the page's Alpine component for calls to the API and the toasts: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function apiPart() {
  return {
    /**
     * Calls Catapulsar's API; the one helper for every request (UI-3). A Problem Details answer becomes an error with its message.
     * Changes carry the CSRF token, and a 401 (session ended) reloads the page to sign in again (SEC-2).
     * @param {string} url path, e.g. /api/v1/tenants
     * @param {RequestInit} [options] fetch options
     * @returns {Promise<any>} the parsed JSON body, or the text of a non-JSON answer
     */
    async api(url, options = {}) {
      const headers = { 'Content-Type': 'application/json', ...options.headers };
      const method = (options.method ?? 'GET').toUpperCase();
      // Every change carries the CSRF token (SEC-2); reads do not need it
      if (method !== 'GET' && method !== 'HEAD' && csrfToken()) headers[CSRF_HEADER] = csrfToken();
      const res = await fetch(url, { ...options, headers });
      // The session ended (a day without use, or Catapulsar restarted): reload, which goes through Dex and,
      // while Dex's own session lasts, straight back to the page
      if (res.status === 401) {
        if (!reloadingForLogin) {
          reloadingForLogin = true;
          window.location.reload();
        }
        throw new Error('Session ended: signing in again');
      }
      const ct = res.headers.get('content-type') ?? '';
      const body = ct.includes('json') ? await res.json() : await res.text();
      if (!res.ok) throw new Error(problemMessage(body, res.statusText));
      return body;
    },

    /**
     * Shows a toast for 3.5 s.
     * @param {string} msg the message
     * @param {'success'|'error'} [type] its colour
     */
    notify(msg, type = 'success') {
      this.toast = { msg, type };
      setTimeout(() => (this.toast = { msg: '', type: 'success' }), 3500);
    },
  };
}
