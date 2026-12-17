// Consumers and dead letters (orch.md decision 154): the apps' consumers, and the DLQ topics.

/**
 * The part of the page's Alpine component for consumers and dead letters: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function consumersPart() {
  return {
    consumersView: false,

    cons: {
      tab: 'consumers', // 'consumers' | 'connections' | 'deadletters' | 'housekeeping'
      list: [],
      connections: [], // every replica's connections (orch.md decision 191)
      connLoading: false,
      connError: '',
      checking: false,
      loading: false,
      error: '',
      dlqs: [], // { topic, from, backlog, missing }
      dlqLoading: false,
      open: null, // DLQ topic whose messages are shown
      messages: [],
      peeking: false,
      busy: false,
    },

    dlqSetting: { value: 10, defaultValue: 10, min: 2, max: 100, custom: false, draft: 10 },

    /**
     * Opens the Consumers panel (closing the other panels) and loads it.
     * @param {'consumers'|'deadletters'} [tab] tab to show; the last one when omitted
     */
    openConsumers(tab) {
      if (this.bridgesView) this.closeBridges();
      if (this.auditView) this.closeAudit();
      this.backupsView = false;
      this.consumersView = true;
      if (tab) this.cons.tab = tab;
      this.loadConsumers();
      this.loadDeadLetters();
      if (this.cons.tab === 'connections') this.loadConnections();
    },

    /**
     * Loads the apps' consumers per replica (from their status topics, through Catapulsar).
     * @param {boolean} [quiet] no spinner, errors kept silent (auto-refresh)
     */
    async loadConsumers(quiet = false) {
      if (!quiet) this.cons.loading = true;
      try {
        const list = await this.api('/api/v1/consumers');
        if (JSON.stringify(list) !== JSON.stringify(this.cons.list)) this.cons.list = list;
        this.cons.error = '';
      } catch (e) {
        if (!quiet) this.cons.error = e.message;
      } finally {
        this.cons.loading = false;
      }
    },

    /**
     * Groups the apps' consumers by app and consumer.
     * @returns {object[]} one group per consumer, each with its replicas
     */
    consumerGroups() {
      const groups = new Map();
      this.cons.list.forEach((c) => {
        const key = `${c.app}/${c.consumer}`;
        if (!groups.has(key))
          groups.set(key, {
            key,
            app: c.app,
            consumer: c.consumer,
            topic: c.topic,
            subscription: c.subscription,
            deadLetterTopic: c.deadLetterTopic,
            maxDeliveries: c.maxDeliveries,
            replicas: [],
          });
        groups.get(key).replicas.push(c);
      });
      return [...groups.values()];
    },

    /**
     * Gives the short label of a consumer state.
     * @param {string} state consumer state, e.g. PAUSED_AUTO
     * @returns {string} e.g. "paused (auto)"
     */
    consumerStateLabel(state) {
      return (
        { RUNNING: 'running', PAUSED_AUTO: 'paused (auto)', PAUSED_MANUAL: 'paused by hand', STARTING: 'starting' }[
          state
        ] ?? (state || '?').toLowerCase()
      );
    },

    /**
     * Asks an app to pause, resume or check consumers; it applies it within seconds and the list shows it.
     * @param {string} app app name
     * @param {string} instance replica, or '*'
     * @param {string} consumer consumer, or '*'
     * @param {'pause'|'resume'|'check'} action what to do
     */
    async consumerCommand(app, instance, consumer, action) {
      const where = instance === '*' ? 'every replica' : instance;
      if (action === 'pause' && !confirm(`Pause ${app}/${consumer} on ${where}?\nIt stays paused until you resume it.`))
        return;
      this.cons.busy = true;
      try {
        await this.api('/api/v1/consumers/commands', {
          method: 'POST',
          body: JSON.stringify({ app, instance, consumer, action }),
        });
        this.notify(`${action} sent to ${app} (${where}); it applies within seconds`);
        setTimeout(() => this.loadConsumers(true), 1500);
        setTimeout(() => this.loadConsumers(true), 4000);
      } catch (e) {
        this.notify('Not sent: ' + e.message, 'error');
      } finally {
        this.cons.busy = false;
      }
    },

    /**
     * Loads every connection of every replica of every app (orch.md decision 191).
     * @param {boolean} [quiet] no spinner, errors kept silent (auto-refresh)
     */
    async loadConnections(quiet = false) {
      if (!quiet) this.cons.connLoading = true;
      try {
        const list = await this.api('/api/v1/connections');
        if (JSON.stringify(list) !== JSON.stringify(this.cons.connections)) this.cons.connections = list;
        this.cons.connError = '';
      } catch (e) {
        if (!quiet) this.cons.connError = e.message;
      } finally {
        this.cons.connLoading = false;
      }
    },

    /**
     * Groups the connections by app, the ones down first, then by replica and name.
     * @returns {{app: string, down: number, rows: object[]}[]} one group per app
     */
    connectionGroups() {
      const byApp = new Map();
      for (const c of this.cons.connections) {
        if (!byApp.has(c.app)) byApp.set(c.app, []);
        byApp.get(c.app).push(c);
      }
      return [...byApp.entries()]
        .sort(([a], [b]) => a.localeCompare(b))
        .map(([app, rows]) => ({
          app,
          down: rows.filter((r) => !r.up).length,
          rows: rows.sort(
            (a, b) =>
              Number(a.up) - Number(b.up) ||
              a.instance.localeCompare(b.instance) ||
              Number(a.external) - Number(b.external) ||
              a.connection.localeCompare(b.connection),
          ),
        }));
    },

    /**
     * Asks every replica of every app to check its connections now (audited), then reads the results.
     */
    async checkAllConnections() {
      this.cons.checking = true;
      try {
        const r = await this.api('/api/v1/connections/check', { method: 'POST' });
        this.notify(`Check asked of ${(r?.apps || []).join(', ') || 'no app'}; results in a few seconds`);
        await new Promise((resolve) => setTimeout(resolve, 3000));
        await this.loadConnections(true);
      } catch (e) {
        this.notify('Check not asked: ' + e.message, 'error');
      } finally {
        this.cons.checking = false;
      }
    },

    /**
     * Describes who checked a connection last.
     * @param {object} c the connection
     * @returns {string} e.g. "check by 10.0.0.1", "start or hourly check", "seen while working"
     */
    connectionCheckedBy(c) {
      if (c.checkedBy === 'operation') return 'seen while working';
      if (c.checkedBy === c.app) return 'start, hourly or automatic check';
      return 'check by ' + c.checkedBy;
    },

    /**
     * Describes one probe of a replica's last connection check.
     * @param {object} check the replica's last connection check
     * @param {'mongodb'|'pulsar-admin'} name which probe
     * @returns {string} e.g. "✓ 3 ms" or "✕ timeout"
     */
    probeLabel(check, name) {
      const r = check?.results?.[name];
      if (!r) return '—';
      return r.up ? `✓ ${r.millis} ms` : `✕ ${r.error || 'down'}`;
    },

    /**
     * Lists the known DLQs (of the apps' consumers and of the bridges) with how many messages wait in each.
     * @param {boolean} [quiet] no spinner
     */
    async loadDeadLetters(quiet = false) {
      if (!quiet) this.cons.dlqLoading = true;
      try {
        const found = new Map();
        this.cons.list.forEach((c) => {
          if (c.deadLetterTopic) found.set(c.deadLetterTopic, `${c.app} · ${c.consumer}`);
        });
        try {
          const status = await this.bridgesApi(`${BRIDGES_API}/status`);
          (status.workers || []).forEach((w) => {
            if (w.deadLetterTopic) found.set(w.deadLetterTopic, `bridge · ${w.name}`);
          });
        } catch {
          /* Cataponte down: only the apps' DLQs */
        }
        const dlqs = await Promise.all(
          [...found.entries()].map(async ([topic, from]) => {
            const m = topic.match(/^persistent:\/\/([^/]+)\/([^/]+)\/(.+)$/);
            if (!m) return { topic, from, backlog: null, missing: true };
            try {
              const stats = await this.api(`/api/v1/topics/${m[1]}/${m[2]}/${encodeURIComponent(m[3])}/stats`);
              const sub = stats?.subscriptions?.dlq;
              return { topic, from, backlog: sub ? (sub.msgBacklog ?? 0) : 0, missing: false };
            } catch {
              return { topic, from, backlog: 0, missing: true }; // created with the first dead letter
            }
          }),
        );
        dlqs.sort((a, b) => (b.backlog ?? 0) - (a.backlog ?? 0) || a.topic.localeCompare(b.topic));
        if (JSON.stringify(dlqs) !== JSON.stringify(this.cons.dlqs)) this.cons.dlqs = dlqs;
      } finally {
        this.cons.dlqLoading = false;
      }
    },

    /**
     * Shows the first messages of a DLQ (a peek, recorded in the audit log).
     * @param {string} topic the DLQ
     */
    async peekDeadLetters(topic) {
      const m = topic.match(/^persistent:\/\/([^/]+)\/([^/]+)\/(.+)$/);
      if (!m) return;
      this.cons.open = topic;
      this.cons.peeking = true;
      try {
        this.cons.messages = await this.api(
          `/api/v1/topics/${m[1]}/${m[2]}/${encodeURIComponent(m[3])}/peek/dlq?count=50`,
        );
      } catch (e) {
        this.cons.messages = [];
        this.notify('Peek: ' + e.message, 'error');
      } finally {
        this.cons.peeking = false;
      }
    },

    /**
     * Sends back or discards one dead letter, or all of them, after confirmation; each is audited.
     * @param {'send-back'|'discard'|'send-back-all'|'discard-all'} action what to do
     * @param {?object} message the message, for the single actions
     */
    async deadLetterAction(action, message = null) {
      const topic = this.cons.open;
      const dlq = this.cons.dlqs.find((d) => d.topic === topic);
      const target = message?.properties?.REAL_TOPIC;
      const texts = {
        'send-back': `Send message ${message?.messageId} back to ${target}?\nIt is removed from the DLQ once sent.`,
        discard: `Discard message ${message?.messageId}? It is removed from the DLQ and lost.`,
        'send-back-all': `Send every message of ${topic} (${dlq?.backlog ?? '?'}) back to the topic it came from?`,
        'discard-all': `Discard every message of ${topic} (${dlq?.backlog ?? '?'})? They are lost.`,
      };
      if (!confirm(texts[action])) return;
      this.cons.busy = true;
      try {
        const body = { topic };
        if (message) body.messageId = message.messageId;
        const r = await this.api(`/api/v1/dead-letters/${action}`, { method: 'POST', body: JSON.stringify(body) });
        this.notify(
          {
            'send-back': `Sent back to ${r?.to}`,
            discard: 'Discarded',
            'send-back-all': `${r?.sent ?? 0} sent back${r?.left ? `, ${r.left} left (no origin)` : ''}`,
            'discard-all': 'DLQ emptied',
          }[action],
        );
        await this.loadDeadLetters(true);
        // A new peek is audited, so only when something is left to look at.
        if (action === 'discard-all' || (action === 'send-back-all' && !r?.left)) this.cons.messages = [];
        else await this.peekDeadLetters(topic);
      } catch (e) {
        this.notify('Dead letters: ' + e.message, 'error');
      } finally {
        this.cons.busy = false;
      }
    },

    /** Loads the deliveries before a DLQ (shared setting). */
    async loadDlqSetting() {
      try {
        const r = await this.api('/api/v1/settings/dead-letters');
        Object.assign(this.dlqSetting, r, { draft: r.value });
      } catch (e) {
        this.notify('Settings: ' + e.message, 'error');
      }
    },

    /**
     * Changes or resets the deliveries before a DLQ; the apps subscribe again with it.
     * @param {'PUT'|'DELETE'} method PUT saves the draft, DELETE goes back to the default
     * @returns {Promise<boolean>} whether it was saved
     */
    async saveDlqSetting(method) {
      try {
        const options = { method };
        if (method === 'PUT') options.body = JSON.stringify({ value: Number(this.dlqSetting.draft) });
        const r = await this.api('/api/v1/settings/dead-letters', options);
        Object.assign(this.dlqSetting, r, { draft: r.value });
        this.notify(`A message goes to its DLQ after ${r.value} deliveries`);
        return true;
      } catch (e) {
        this.notify('Deliveries not saved: ' + e.message, 'error');
        return false;
      }
    },
  };
}
