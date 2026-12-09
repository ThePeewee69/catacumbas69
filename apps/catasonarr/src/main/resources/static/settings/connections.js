// Settings → General → Connections (orch.md decision 119), the API key and About.

/**
 * One connection with its health check (orch.md decision 119): what it is, and UP or DOWN as the server answers.
 *
 * @param {string} title e.g. MongoDB
 * @param {Array<[string, string|undefined]>} rows label and value; empty values are left out
 * @param {string} health the health check's address
 * @returns {HTMLElement} the card, checked once drawn
 */
function connectionCard(title, rows, health) {
  const status = el('span', { className: 'status', textContent: 'Checking…' });
  const check = async () => {
    status.className = 'status';
    status.textContent = 'Checking…';
    try {
      const h = await api('GET', health);
      const up = h.status === 'UP';
      status.className = `status ${up ? 'up' : 'down'}`;
      status.textContent = up
        ? `UP · ${h.latencyMs} ms${h.version ? ` · v${h.version}` : ''}`
        : `DOWN · ${h.error || 'no answer'}`;
    } catch (e) {
      status.className = 'status down';
      status.textContent = `DOWN · ${e.message}`;
    }
  };
  const card = el('div', { className: 'connection' }, [
    el('div', { className: 'connection-head' }, [
      el('h3', { textContent: title }),
      status,
      el('button', {
        type: 'button',
        textContent: 'Check',
        tip: `Check the connection to ${title} again`,
        onclick: check,
      }),
    ]),
    el(
      'dl',
      {},
      rows
        .filter(([, v]) => v !== undefined && v !== null && v !== '')
        .flatMap(([k, v]) => [el('dt', { textContent: k }), el('dd', { textContent: String(v) })]),
    ),
  ]);
  check();
  return card;
}

/** What the API key shows while hidden: as many dots as a Sonarr key has characters. */
const HIDDEN_KEY = '•'.repeat(32);

/**
 * The API key of the API v3 (orch.md decision 123), hidden until Show; Copy puts it on the clipboard without
 * showing it. It is read from Catasonarr only when asked, behind the Dex session.
 *
 * @returns {HTMLElement} the section
 */
function apiKeySection() {
  const value = el('code', { className: 'api-key', textContent: HIDDEN_KEY });
  let shown = false;
  const read = async () => {
    const answer = await api('GET', '/api/v1/apikey');
    if (!answer.apiKey) {
      throw new Error('There is no API key (profile no-auth)');
    }
    return answer.apiKey;
  };
  const show = el('button', {
    type: 'button',
    textContent: 'Show',
    tip: 'Show the API key on the screen; Hide covers it again',
    onclick: async () => {
      if (shown) {
        value.textContent = HIDDEN_KEY;
        show.textContent = 'Show';
        shown = false;
        return;
      }
      try {
        value.textContent = await read();
        show.textContent = 'Hide';
        shown = true;
      } catch (e) {
        toast(e.message, true);
      }
    },
  });
  const copy = button('Copy', 'Copy the API key to the clipboard, without showing it', () => {
    // Safari lets a page write to the clipboard only during the click itself, not after an await: the item is
    // written at once, and its text follows when Catasonarr answers (orch.md decision 123)
    const written =
      typeof ClipboardItem === 'function' && navigator.clipboard.write
        ? navigator.clipboard.write([
            new ClipboardItem({ 'text/plain': read().then((key) => new Blob([key], { type: 'text/plain' })) }),
          ])
        : read().then((key) => navigator.clipboard.writeText(key));
    written.then(
      () => toast('API key copied'),
      (e) => toast(e.message, true),
    );
  });
  return el('section', {}, [
    el('h2', { textContent: 'API key' }),
    el('p', {
      className: 'muted',
      textContent:
        'The key of the API v3, the same as the Sonarr Catasonarr replaces: Prowlarr, Bazarr, Seerr and Homarr send it. It is in the Secret catasonarr-api-key (catasonarr-secret.sh api-key).',
    }),
    el('div', { className: 'toolbar' }, [value, show, copy]),
  ]);
}

/**
 * Catasonarr's version and build: General → About (orch.md decision 150); the side bar shows them too, except on
 * a phone, where it is a bar of icons (decision 127).
 *
 * @returns {HTMLElement} the section
 */
function aboutSection() {
  return el('section', {}, [
    el('h2', { textContent: 'About' }),
    el('p', { className: 'muted', textContent: versionText() }),
  ]);
}

/**
 * Pulsar's addresses and MongoDB's connection (without its password), each with a health check.
 *
 * @param {object} c the connections, from /api/v1/connections
 * @returns {HTMLElement} the section
 */
function connectionsSection(c) {
  const m = c.mongodb || {};
  const yes = (b) => (b ? 'yes' : 'no');
  return el('section', {}, [
    el('h2', { textContent: 'Connections' }),
    el('p', {
      className: 'muted',
      textContent:
        'Where Catasonarr connects, inside the cluster, and the same from outside it (IntelliJ, Compass) through ' +
        "meloes' NodePorts. They change in its ConfigMap and in the Secret catacumbas69-apps-mongodb.",
    }),
    el('div', { className: 'connections' }, [
      connectionCard(
        'Pulsar',
        [
          ['Admin API', c.pulsar.serviceUrl],
          ['Broker', c.pulsar.brokerUrl],
          ['Listener', c.pulsar.listenerName],
          ['Admin API, from outside', c.pulsar.outsideServiceUrl],
          ['Broker, from outside', c.pulsar.outsideBrokerUrl && `${c.pulsar.outsideBrokerUrl} (listener external)`],
        ],
        '/api/v1/connections/pulsar/health',
      ),
      connectionCard(
        'MongoDB',
        [
          ['Connection', m.uri],
          ['Hosts', (m.hosts || []).join(', ')],
          ['Database', m.database],
          ['User', m.username],
          ['Auth database', m.authSource],
          ['Replica set', m.replicaSet],
          ['TLS', yes(m.tls)],
          ['Direct connection', m.directConnection === undefined ? undefined : yes(m.directConnection)],
          ['From outside', m.outsideUri],
        ],
        '/api/v1/connections/mongodb/health',
      ),
    ]),
  ]);
}
