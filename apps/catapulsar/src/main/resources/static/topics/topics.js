// A topic: its stats, its subscriptions (with their bridges and consumers), creating and deleting topics and
// subscriptions.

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
     */
    async selectTopic(t) {
      this.closePanels(); // leaving the Bridges or Audit panel
      this.sel = { ...this.sel, topic: t };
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
     * Creates the topic typed under the selected namespace.
     */
    async createTopic() {
      if (!this.newTopic.trim()) return;
      try {
        await this.api(`/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${this.newTopic}`, { method: 'POST' });
        this.notify(`Topic "${this.newTopic}" created`);
        this.newTopic = '';
        await this.selectNamespace(this.sel.namespace);
      } catch (e) {
        this.notify('Error: ' + e.message, 'error');
      }
    },

    /**
     * Deletes a topic of the selected namespace, after a confirmation.
     * @param {string} t topic name
     */
    async deleteTopic(t) {
      if (!confirm(`Delete topic "${t}"?\nAll messages and subscriptions will be removed.`)) return;
      try {
        await this.api(`/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${t}`, { method: 'DELETE' });
        this.notify(`Topic "${t}" deleted`);
        if (this.sel.topic === t) this.sel.topic = null;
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
        this.stats = await this.api(`/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${this.sel.topic}/stats`);
      } catch (e) {
        this.notify('Error loading stats: ' + e.message, 'error');
      } finally {
        this.loading.stats = false;
      }
    },

    /** Reloads the statistics in place (no spinner); dropped if the user picked another topic meanwhile. */
    async refreshStats() {
      const { tenant, namespace, topic } = this.sel;
      try {
        const stats = await this.api(`/api/v1/topics/${tenant}/${namespace}/${topic}/stats`);
        const sameTopic = this.sel.tenant === tenant && this.sel.namespace === namespace && this.sel.topic === topic;
        if (sameTopic && (this.tab === 'stats' || this.tab === 'backlog')) this.stats = stats;
      } catch {
        /* keep the last values; the next tick retries */
      }
    },

    /** Reloads the subscription list in place; dropped if another topic was selected meanwhile. */
    async refreshSubs() {
      const { tenant, namespace, topic } = this.sel;
      try {
        const subs = await this.api(`/api/v1/topics/${tenant}/${namespace}/${topic}/subscriptions`);
        if (this.sel.topic === topic && this.sel.namespace === namespace && ['subs', 'backlog'].includes(this.tab)) {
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
        this.subscriptions = await this.api(
          `/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${this.sel.topic}/subscriptions`,
        );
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
        await this.api(
          `/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${this.sel.topic}/subscriptions/${this.newSub}`,
          { method: 'POST' },
        );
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
        await this.api(
          `/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${this.sel.topic}/subscriptions/${sub}`,
          { method: 'DELETE' },
        );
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
      const t = this.sel.topic || '';
      return t.includes('://') ? t : `persistent://${this.sel.tenant}/${this.sel.namespace}/${t}`;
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
