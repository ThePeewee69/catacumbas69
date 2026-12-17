// A topic: its stats, its subscriptions (with their bridges and consumers), creating and deleting topics and
// subscriptions.

/** The most partitions a topic can be created with (PulsarController.MAX_PARTITIONS). */
const TOPIC_MAX_PARTITIONS = 32;

/**
 * Writes a time in minutes shortly.
 * @param {number} minutes minutes; negative for ever
 * @returns {string} e.g. 45m, 12h, 7d or ∞
 */
function fmtMinutes(minutes) {
  if (minutes < 0) return '∞';
  if (minutes % 1440 === 0) return `${minutes / 1440}d`;
  if (minutes % 60 === 0) return `${minutes / 60}h`;
  return `${minutes}m`;
}

/**
 * Writes a time in seconds shortly.
 * @param {number} seconds seconds
 * @returns {string} e.g. 30s, 5m, 1h or 2d
 */
function fmtSeconds(seconds) {
  if (seconds % 60 !== 0) return `${seconds}s`;
  return fmtMinutes(seconds / 60);
}

/**
 * The part of the page's Alpine component for a topic: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function topicsPart() {
  return {
    subConsumersOpen: {},

    /**
     * Selects a topic of the selected namespace and shows its view: statistics, subscriptions and the bridges reading it.
     * @param {string} t topic name
     * @param {boolean} [persistent] false for a non-persistent topic (orch.md decision 189)
     */
    async selectTopic(t, persistent = true) {
      this.closePanels(); // leaving the Bridges or Audit panel
      this.sel = { ...this.sel, topic: t, persistent: persistent !== false };
      this.tab = 'stats';
      this.stats = null;
      this.produce = { payload: '', key: '', lastId: null };
      this.backlog = { sub: '', count: 10, messages: [], queried: false };
      this.subConsumersOpen = {};
      await this.loadStats();
      await this.loadSubs();
      this.refreshBridgeList(); // which subscriptions belong to bridges; ignored when Cataponte is down
    },

    /**
     * Creates the topic typed under the selected namespace, of the kind chosen beside it (orch.md decision 189).
     */
    async createTopic() {
      if (!this.newTopic.trim()) return;
      const persistent = String(this.newTopicKind.persistent) !== 'false'; // a select gives "true" or "false"
      const partitions = Math.max(
        0,
        Math.min(TOPIC_MAX_PARTITIONS, Math.trunc(Number(this.newTopicKind.partitions) || 0)),
      );
      const url = this.topicUrl({ ...this.sel, topic: this.newTopic, persistent });
      try {
        await this.api(partitions > 0 ? `${url}?partitions=${partitions}` : url, { method: 'POST' });
        const kind = (persistent ? '' : 'non-persistent ') + (partitions > 0 ? `${partitions}-partition ` : '');
        const gone = persistent ? '' : ' (Pulsar removes it when nobody uses it)';
        this.notify(`Topic "${this.newTopic}" created, ${kind || 'persistent '}topic${gone}`);
        this.newTopic = '';
        this.newTopicKind = { persistent: true, partitions: 0 };
        await this.selectNamespace(this.sel.namespace);
      } catch (e) {
        this.notify('Error: ' + e.message, 'error');
      }
    },

    /**
     * Deletes a topic of the selected namespace (a partitioned topic with its partitions), after a confirmation.
     * @param {string} t topic name
     * @param {boolean} [persistent] false for a non-persistent topic
     */
    async deleteTopic(t, persistent = true) {
      if (!confirm(this.deleteTopicQuestion(t, persistent))) return;
      try {
        await this.api(this.topicUrl({ ...this.sel, topic: t, persistent }), { method: 'DELETE' });
        this.notify(`Topic "${t}" deleted`);
        if (this.sel.topic === t && this.sel.persistent === (persistent !== false)) this.sel.topic = null;
        await this.selectNamespace(this.sel.namespace);
      } catch (e) {
        this.notify('Error: ' + e.message, 'error');
      }
    },

    /**
     * Loads the statistics of the selected topic, with a spinner.
     */
    async loadStats() {
      this.loading.stats = true;
      this.stats = null;
      try {
        this.stats = await this.api(`${this.topicUrl()}/stats`);
      } catch (e) {
        this.notify('Error loading stats: ' + e.message, 'error');
      } finally {
        this.loading.stats = false;
      }
    },

    /** Reloads the statistics in place (no spinner); dropped if the user picked another topic meanwhile. */
    async refreshStats() {
      const asked = { ...this.sel };
      const { tenant, namespace, topic, persistent } = asked;
      try {
        const stats = await this.api(`${this.topicUrl(asked)}/stats`);
        const sameTopic =
          this.sel.tenant === tenant &&
          this.sel.namespace === namespace &&
          this.sel.topic === topic &&
          this.sel.persistent === persistent;
        if (sameTopic && (this.tab === 'stats' || this.tab === 'backlog')) this.stats = stats;
      } catch {
        /* keep the last values; the next tick retries */
      }
    },

    /** Reloads the subscription list in place; dropped if another topic was selected meanwhile. */
    async refreshSubs() {
      const asked = { ...this.sel };
      const { namespace, topic, persistent } = asked;
      try {
        const subs = await this.api(`${this.topicUrl(asked)}/subscriptions`);
        const sameTopic =
          this.sel.topic === topic && this.sel.namespace === namespace && this.sel.persistent === persistent;
        if (sameTopic && ['subs', 'backlog'].includes(this.tab)) {
          this.replaceIfChanged('subscriptions', subs);
        }
      } catch {
        /* keep the current list */
      }
    },

    /**
     * Loads the subscription list of the selected topic.
     */
    async loadSubs() {
      if (!this.sel.topic) return;
      this.loading.subs = true;
      try {
        this.subscriptions = await this.api(`${this.topicUrl()}/subscriptions`);
      } catch {
        this.subscriptions = [];
      } finally {
        this.loading.subs = false;
      }
    },

    /**
     * Creates the subscription typed on the selected topic.
     */
    async createSub() {
      if (!this.newSub.trim()) return;
      this.loading.newSub = true;
      try {
        await this.api(`${this.topicUrl()}/subscriptions/${this.newSub}`, { method: 'POST' });
        this.notify(`Subscription "${this.newSub}" created`);
        this.newSub = '';
        await this.loadSubs();
      } catch (e) {
        this.notify('Error: ' + e.message, 'error');
      } finally {
        this.loading.newSub = false;
      }
    },

    /**
     * Deletes a subscription of the selected topic, after a confirmation.
     * @param {string} sub subscription name
     */
    async deleteSub(sub) {
      if (!confirm(`Delete subscription "${sub}"?`)) return;
      try {
        await this.api(`${this.topicUrl()}/subscriptions/${sub}`, { method: 'DELETE' });
        this.notify(`Subscription "${sub}" deleted`);
        await this.loadSubs();
      } catch (e) {
        this.notify('Error: ' + e.message, 'error');
      }
    },

    /** Leaves the Bridges or Audit panel, e.g. when a tenant, namespace or topic is selected. */
    closePanels() {
      if (this.bridgesView) this.closeBridges();
      if (this.auditView) this.closeAudit();
      this.consumersView = false;
      this.backupsView = false;
    },

    /**
     * Tells whether a panel covers the main view.
     * @returns {boolean} whether Bridges, Audit or Consumers is open
     */
    panelOpen() {
      return this.bridgesView || this.auditView || this.consumersView || this.backupsView;
    },

    /**
     * Tells whether a subscription is Pulsar's own (e.g. __compaction): it can be peeked but not changed.
     * @param {?string} name subscription name
     * @returns {boolean} true for names starting with "__"
     */
    isSystemSub(name) {
      return typeof name === 'string' && name.startsWith('__');
    },

    /**
     * Gives the full name of the selected topic.
     * @returns {string} e.g. persistent://home/media/events
     */
    currentTopicName() {
      return this.fullTopicName();
    },

    /**
     * Gives a topic's full name, as Pulsar and the apps use it (orch.md decision 190).
     * @param {{tenant: string, namespace: string, topic: string, persistent: ?boolean}} [t] the topic; the selected
     *     one by default
     * @returns {string} e.g. persistent://catacumbas69/cataudit/audit
     */
    fullTopicName(t = this.sel) {
      const name = t.topic || '';
      const scheme = t.persistent === false ? 'non-persistent' : 'persistent';
      return name.includes('://') ? name : `${scheme}://${t.tenant}/${t.namespace}/${name}`;
    },

    /**
     * Copies a text to the clipboard and says so. The page is usually served over plain http, where the browser has
     * no clipboard API, so it falls back to a hidden text box and the copy command.
     * @param {string} text what to copy, e.g. a topic's full name
     */
    async copyText(text) {
      try {
        if (navigator.clipboard && window.isSecureContext) {
          await navigator.clipboard.writeText(text);
        } else {
          const box = document.createElement('textarea');
          box.value = text;
          box.setAttribute('readonly', '');
          box.className = 'copy-box';
          document.body.appendChild(box);
          box.select();
          const copied = document.execCommand('copy');
          box.remove();
          if (!copied) throw new Error('the browser refused');
        }
        this.notify(`Copied ${text}`);
      } catch (e) {
        this.notify(`Not copied (${e.message}): select it and copy it by hand`, 'error');
      }
    },

    /**
     * Gives the API address of a topic: a non-persistent one is under /topics/non-persistent/ (orch.md decision 189).
     * @param {{tenant: string, namespace: string, topic: string, persistent: ?boolean}} [t] the topic; the selected
     *     one by default
     * @returns {string} e.g. /api/v1/topics/non-persistent/home/media/events
     */
    topicUrl(t = this.sel) {
      const domain = t.persistent === false ? 'non-persistent/' : '';
      return `/api/v1/topics/${domain}${t.tenant}/${t.namespace}/${t.topic}`;
    },

    /**
     * Finds what a topic of the selected namespace is, from the topic list.
     * @param {string} [name] local name; the selected topic by default
     * @param {boolean} [persistent] false for a non-persistent topic
     * @returns {?object} its kind (TopicInfo), or null when it is not listed
     */
    topicInfo(name = this.sel.topic, persistent = this.sel.persistent) {
      return this.topics.find((t) => t.name === name && t.persistent === (persistent !== false)) ?? null;
    },

    /**
     * Tells what can be done on the selected topic (orch.md decision 189): a non-persistent topic keeps no messages,
     * so it has no backlog to peek, skip or clear and its subscriptions are not made or removed here; a partitioned
     * topic's backlog is looked at partition by partition.
     * @param {'backlog'|'subs'} what the backlog (peek, skip, clear) or changing subscriptions
     * @returns {boolean} whether it can be done
     */
    topicAllows(what) {
      if (this.sel.persistent === false) return false;
      if (what === 'backlog') return !(this.topicInfo()?.partitions > 0);
      return true;
    },

    /**
     * The confirmation asked before deleting a topic.
     * @param {string} t topic name
     * @param {boolean} [persistent] false for a non-persistent topic
     * @returns {string} the question
     */
    deleteTopicQuestion(t, persistent = true) {
      const n = this.topicInfo(t, persistent)?.partitions ?? 0;
      const parts = n > 0 ? ` and its ${n} partitions` : '';
      return `Delete topic "${t}"${parts}?\nAll messages and subscriptions will be removed.`;
    },

    /**
     * Short labels saying what a topic is (orch.md decision 189), each with its explanation.
     * @param {?object} info the topic's kind (TopicInfo)
     * @param {boolean} [tiny] the sidebar's letters (P, NP, ×3, C, R 7d, T 1h; the retention's size only in the
     *     explanation) instead of the list's words
     * @returns {{text: string, title: string, kind: string}[]} the labels; none when the kind is not known
     */
    topicTags(info, tiny = false) {
      if (!info) return [];
      const tags = [];
      tags.push(
        info.persistent
          ? { kind: 'p', text: tiny ? 'P' : 'persistent', title: 'Persistent: messages are stored until read' }
          : {
              kind: 'np',
              text: tiny ? 'NP' : 'non-persistent',
              title: 'Non-persistent: nothing is stored, a message nobody is reading is lost',
            },
      );
      if (info.partitions > 0) {
        tags.push({
          kind: 'part',
          text: tiny ? `×${info.partitions}` : `${info.partitions} part.`,
          title: `Partitioned topic: ${info.partitions} partitions`,
        });
      }
      if (info.compacted) {
        tags.push({
          kind: 'compact',
          text: tiny ? 'C' : 'compact',
          title: `Compacted when its backlog passes ${this.fmtBytes(info.compactionThreshold)}: only the last message of each key is kept`,
        });
      }
      if (info.retentionMinutes != null && info.retentionMinutes !== 0) {
        const time = fmtMinutes(info.retentionMinutes);
        const size = info.retentionSizeMb > 0 ? ` / ${info.retentionSizeMb} MB` : '';
        tags.push({
          kind: 'ret',
          text: tiny ? `R ${time}` : `ret ${time}${size}`,
          title: `Retention: read messages are kept ${info.retentionMinutes < 0 ? 'for ever' : 'for ' + time}${size ? ', up to' + size.slice(2) : ''}`,
        });
      }
      if (info.ttlSeconds > 0) {
        const ttl = fmtSeconds(info.ttlSeconds);
        tags.push({
          kind: 'ttl',
          text: (tiny ? 'T ' : 'TTL ') + ttl,
          title: `TTL: a message nobody reads is dropped after ${ttl}`,
        });
      }
      return tags;
    },

    /**
     * The bridge that reads the selected topic (or the partitioned topic it belongs to) with a subscription.
     * @param {string} name subscription name
     * @returns {?object} the bridge, or null
     */
    bridgeForSub(name) {
      const topic = this.currentTopicName();
      const base = topic.replace(/-partition-\d+$/, '');
      return (
        this.bridges.list.find(
          (b) => b.source?.subscription === name && (b.source?.topic === topic || b.source?.topic === base),
        ) ?? null
      );
    },

    /**
     * Tells which Bridges tab shows a bridge.
     * @param {object} bridge a bridge
     * @returns {string} 'system', 'general' or its area id
     */
    bridgeTabOf(bridge) {
      if (bridge.system) return 'system';
      return this.areaById(bridge.areaId) ? bridge.areaId : 'general';
    },

    /**
     * Opens the Bridges panel on the tab of a bridge and highlights its card.
     * @param {object} bridge the bridge
     */
    async openBridgeOf(bridge) {
      try {
        localStorage.setItem(BRIDGES_TAB_KEY, this.bridgeTabOf(bridge));
      } catch {
        /* not remembered */
      }
      this.bridges.highlight = bridge.id;
      this.openBridges();
      await this.loadAreas();
      this.selectBridgeTab(this.bridgeTabOf(bridge));
      setTimeout(() => document.getElementById(`bridge-card-${bridge.id}`)?.scrollIntoView({ block: 'center' }), 300);
      setTimeout(() => {
        if (this.bridges.highlight === bridge.id) this.bridges.highlight = null;
      }, 4000);
    },

    /**
     * Shows or hides a subscription's consumer list.
     * @param {string} name subscription name
     */
    toggleSubConsumers(name) {
      this.subConsumersOpen = { ...this.subConsumersOpen, [name]: !this.subConsumersOpen[name] };
    },

    /**
     * Short "who is connected" line for a subscription: the consumer names, or their addresses.
     * @param {object} stats subscription statistics
     * @returns {string} e.g. "cataponte@pod-1/fanout, 10.42.0.7:51234", or '' with no consumers
     */
    consumersLine(stats) {
      return (stats?.consumers ?? []).map((c) => c.consumerName || c.address || '?').join(', ');
    },

    /**
     * Warning about the subscription of a bridge that is deleted or moved to another one (orch.md decision 60):
     * kept when another bridge uses it, otherwise deleted by Cataponte about 30 s later with its backlog.
     * @param {object} bridge the bridge as it is now
     * @returns {Promise<string>} the text to add to the confirmation
     */
    async subscriptionWarning(bridge) {
      const topic = bridge.source?.topic,
        sub = bridge.source?.subscription;
      if (!topic || !sub) return '';
      const other = this.bridges.list.find(
        (b) => b.id !== bridge.id && b.source?.topic === topic && b.source?.subscription === sub,
      );
      if (other) return `\n\nIts subscription "${sub}" is kept: bridge "${other.name}" uses it too.`;
      let backlog = null;
      const m = topic.match(/^persistent:\/\/([^/]+)\/([^/]+)\/(.+)$/);
      if (m) {
        try {
          const stats = await this.api(`/api/v1/topics/${m[1]}/${m[2]}/${encodeURIComponent(m[3])}/stats`);
          backlog = stats?.subscriptions?.[sub]?.msgBacklog ?? 0;
        } catch {
          /* unknown */
        }
      }
      const what =
        backlog == null
          ? 'with whatever is in its backlog (could not be read)'
          : backlog === 0
            ? 'its backlog is empty'
            : `with the ${this.fmtNum(backlog)} message(s) still in its backlog; they will not reach the destinations`;
      return `\n\nIts subscription "${sub}" on ${topic} will also be deleted about 30 s later (${what}).`;
    },

    /**
     * Adds up the backlog of every subscription of a topic.
     * @param {?object} stats topic statistics
     * @returns {number} messages waiting
     */
    sumBacklog(stats) {
      if (!stats?.subscriptions) return 0;
      return Object.values(stats.subscriptions).reduce((s, sub) => s + (sub.msgBacklog ?? 0), 0);
    },
  };
}
