// Calls to Catasonarr: Sonarr's API v3 and Catasonarr's own, with the Dex session and the CSRF token (SEC-2), and
// its commands.

/**
 * Reads the CSRF token from its cookie.
 *
 * @returns {string} the token, or an empty string when there is none
 */
function csrfToken() {
  const cookie = document.cookie.split('; ').find((c) => c.startsWith(`${CSRF_COOKIE}=`));
  return cookie ? decodeURIComponent(cookie.slice(CSRF_COOKIE.length + 1)) : '';
}

/**
 * Calls Catasonarr's API.
 *
 * @param {string} method GET, POST, PUT or DELETE
 * @param {string} path e.g. /api/v3/series
 * @param {object} [body] sent as JSON
 * @param {{text: boolean}} [options] text: the body is YAML text, and a YAML answer comes back as text (decision 152)
 * @returns {Promise<any>} the answer's JSON, or null when empty
 */
async function api(method, path, body, options = {}) {
  const headers = { Accept: options.text ? 'application/yaml, application/json' : 'application/json' };
  if (body !== undefined) {
    headers['Content-Type'] = options.text ? 'application/yaml' : 'application/json';
  }
  if (method !== 'GET') {
    headers['X-XSRF-TOKEN'] = csrfToken();
  }
  const request = { method, path, time: new Date() };
  let response;
  try {
    response = await fetch(path, {
      method,
      headers,
      body: body === undefined ? undefined : options.text ? body : JSON.stringify(body),
    });
  } catch {
    throw notAnswering(request); // no answer at all: meloes out of reach
  }
  if (response.status === 401) {
    window.location.reload(); // the session expired: the reload goes through Dex
    throw new Error('Signed out');
  }
  request.status = response.status;
  request.traceId = response.headers.get('X-Trace-Id') || '';
  const text = await response.text();
  if (response.status >= 502 && response.status <= 504) {
    throw notAnswering(request);
  }
  if (response.ok && method !== 'GET' && YAML_CHANGES.test(path)) {
    checkYamlSoon();
  }
  if (options.text && response.ok && (response.headers.get('Content-Type') || '').includes('yaml')) {
    return text;
  }
  let json;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    throw notAnswering(request); // a page instead of data: the router's, while Catasonarr restarts
  }
  if (!response.ok) {
    const message = Array.isArray(json) ? json.map((f) => f.errorMessage).join('; ') : json && json.message;
    throw Object.assign(new Error(message || `${response.status} ${response.statusText}`), { request });
  }
  return json;
}

/**
 * The error of a call Catasonarr did not answer: it is restarting (the router answers with its own page) or out of
 * reach.
 *
 * @param {object} request the call: method, path, time, and status when there was one
 * @returns {Error} the error, with unavailable and request set
 */
function notAnswering(request) {
  return Object.assign(new Error('Catasonarr did not answer: it may be restarting'), { unavailable: true, request });
}

/**
 * Runs a command and tells the user.
 *
 * @param {object} body the command, e.g. {name: 'EpisodeSearch', episodeIds: [1]}
 * @param {string} what what it does, for the message
 */
async function command(body, what) {
  try {
    await api('POST', '/api/v3/command', body);
    toast(`${what} started; it runs in the background`);
  } catch (e) {
    toast(e.message, true);
  }
}
