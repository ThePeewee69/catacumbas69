// Bridges (ADR 0001): the list, their state and traffic, and Cataponte's address.

/** Bridge API, served by Catapulsar and forwarded to Cataponte (ADR 0001). */
const BRIDGES_API = '/api/v1/bridges';

/** localStorage key of the last Bridges tab used: 'system', 'general' or an area id. */
const BRIDGES_TAB_KEY = 'bridgesTab';

/**
 * The part of the page's Alpine component for bridges: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function bridgesPart() {
  return {
    bridgesView: false,

    bridges: {
      list: [],
      status: {},
      traffic: {}, // bridgeId → { 'SOURCE topic' | 'DESTINATION topic' → all-time totals }
      settings: { url: '', defaultUrl: '', custom: false, draft: '', saving: false, healthState: null, healthMsg: '' },
      loading: false,
      formSaving: false,
      form: null, // null=closed; object=creating/editing
      topics: [], // all existing topics, full names (persistent://tenant/ns/topic)
      topicsLoading: false,
      srcFilter: '',
      dstFilter: '',
      areas: [], // bridge areas (ADR 0014), with bridgeCount
      tab: 'system', // open tab: 'system', 'general' or an area id
      areaForm: null, // null=closed; { id, name, description, patternsText, version }
      areaSaving: false,
      areaDelete: null, // null=closed; { area, choice: 'delete'|'move', to: '' }
      highlight: null, // id of the bridge card just opened from a topic view
    },

    /**
     * Opens the Bridges panel (closing the other panels) and loads the bridges, their status and the areas.
     */
    openBridges() {
      if (this.auditView) this.closeAudit();
      this.consumersView = false;
      this.backupsView = false;
      this.bridgesView = true;
      this.loadCataponteSettings();
      this.loadBridges();
      this.loadBridgeStatus();
      this.loadAreas(true);
    },

    /**
     * Counts the bridges of the open tab whose worker is relaying messages right now.
     * @returns {number} running bridges
     */
    runningBridges() {
      return this.tabBridges().filter((b) => this.bridges.status[b.id]?.running).length;
    },

    /**
     * Reads Cataponte's URL setting.
     */
    async loadCataponteSettings() {
      try {
        Object.assign(this.bridges.settings, await this.api('/api/v1/settings/cataponte'));
      } catch (e) {
        this.notify('Settings: ' + e.message, 'error');
      }
    },

    /**
     * Goes back to the default Cataponte URL, after a confirmation.
     */
    async resetCataponteUrl() {
      if (!confirm(`Go back to the default Cataponte URL ${this.bridges.settings.defaultUrl}?`)) return;
      if (await this.changeCataponteUrl('DELETE')) this.bridges.settings.draft = this.bridges.settings.url;
    },

    /**
     * Saves or resets the Cataponte URL, then reloads the bridges from the new address.
     * @param {'PUT'|'DELETE'} method PUT saves `body.url`, DELETE goes back to the default
     * @param {{url: string}} [body] new URL
     * @returns {Promise<boolean>} whether the change was saved
     */
    async changeCataponteUrl(method, body) {
      const s = this.bridges.settings;
      s.saving = true;
      try {
        const options = { method };
        if (body) options.body = JSON.stringify(body);
        Object.assign(s, await this.api('/api/v1/settings/cataponte', options));
        s.healthState = null;
        this.notify(`Cataponte URL set to ${s.url}`);
        this.bridges.status = {};
        this.bridges.traffic = {};
        if (this.bridgesView) await Promise.all([this.loadBridges(), this.loadBridgeStatus()]);
        return true;
      } catch (e) {
        this.notify('Cataponte URL not saved: ' + e.message, 'error');
        return false;
      } finally {
        s.saving = false;
      }
    },

    /**
     * Closes the Bridges panel and its form.
     */
    closeBridges() {
      this.bridgesView = false;
      this.bridges.form = null;
    },

    /**
     * Loads the bridge list, with a spinner; Cataponte errors show as a toast.
     */
    async loadBridges() {
      this.bridges.loading = true;
      try {
        this.bridges.list = await this.bridgesApi(BRIDGES_API);
      } catch (e) {
        this.notify('Cataponte: ' + e.message, 'error');
      } finally {
        this.bridges.loading = false;
      }
    },

    /** Loads runtime status and all-time traffic counts; failures are ignored (Cataponte may be down). */
    async loadBridgeStatus() {
      await Promise.all([this.loadWorkerStatus(), this.loadBridgeTraffic()]);
    },

    /** Reloads the bridge list in place (no spinner); bridges added or removed elsewhere appear. */
    async refreshBridgeList() {
      try {
        const list = await this.bridgesApi(BRIDGES_API);
        if (JSON.stringify(list) !== JSON.stringify(this.bridges.list)) this.bridges.list = list;
      } catch {
        /* keep the current list */
      }
      await this.loadAreas();
    },

    /**
     * Loads the bridges' runtime status, by bridge id; ignored when Cataponte is down.
     */
    async loadWorkerStatus() {
      try {
        const s = await this.bridgesApi(`${BRIDGES_API}/status`);
        const map = {};
        (s.workers || []).forEach((w) => {
          map[w.bridgeId] = w;
        });
        this.bridges.status = map;
      } catch {
        /* ignore — Cataponte may not be running */
      }
    },

    /**
     * Loads the bridges' all-time traffic counts, by bridge and topic; ignored when Cataponte is down.
     */
    async loadBridgeTraffic() {
      try {
        const totals = await this.bridgesApi(`${BRIDGES_API}/traffic`);
        const map = {};
        (totals || []).forEach((t) => {
          (map[t.bridgeId] ??= {})[`${t.role} ${t.topic}`] = t;
        });
        this.bridges.traffic = map;
      } catch {
        /* ignore — counts are optional */
      }
    },

    /**
     * All-time message count stored by Cataponte for one topic of a bridge.
     * @param {string} bridgeId bridge id
     * @param {'SOURCE'|'DESTINATION'} role topic role in the bridge
     * @param {string} topic fully-qualified topic
     * @returns {string} e.g. "1,234 msgs", or '' when nothing was counted yet
     */
    trafficLabel(bridgeId, role, topic) {
      const t = this.bridges.traffic[bridgeId]?.[`${role} ${topic}`];
      return t ? `${this.fmtNum(t.messages)} msgs` : '';
    },

    /**
     * Tooltip with the totals of one topic of a bridge.
     * @param {string} bridgeId bridge id
     * @param {'SOURCE'|'DESTINATION'} role topic role in the bridge
     * @param {string} topic fully-qualified topic
     * @returns {string} tooltip text
     */
    trafficTitle(bridgeId, role, topic) {
      const t = this.bridges.traffic[bridgeId]?.[`${role} ${topic}`];
      if (!t) return topic;
      return (
        `${topic}\n${this.fmtNum(t.messages)} messages, ${this.fmtBytes(t.bytes)}` +
        `\nfirst ${this.fmtDate(t.firstAt)} · last ${this.fmtDate(t.lastAt)}`
      );
    },

    /**
     * Enables or disables a bridge, then reloads the list and status.
     * @param {object} bridge the bridge
     */
    async toggleBridge(bridge) {
      const action = bridge.enabled ? 'disable' : 'enable';
      try {
        await this.bridgesApi(`${BRIDGES_API}/${bridge.id}/${action}`, { method: 'POST' });
        await this.loadBridges();
        await this.loadBridgeStatus();
        this.notify(`Bridge "${bridge.name}" ${bridge.enabled ? 'disabled' : 'enabled'}`);
      } catch (e) {
        this.notify('Cataponte: ' + e.message, 'error');
      }
    },

    /**
     * Skips the message an ordered Failover bridge is stuck on, after confirmation (Cataponte audits it).
     * @param {object} bridge the bridge
     */
    async skipStuckMessage(bridge) {
      const status = this.bridges.status[bridge.id];
      const id = status?.stuckMessageId;
      if (!id) return;
      if (
        !confirm(
          `Skip message ${id} of bridge "${bridge.name}"?\n\nThe destination refuses it: ${status.lastError || 'unknown error'}.` +
            `\nIt will not be relayed to ${this.bridgeDestTopics(bridge).join(', ')}; it stays in ${bridge.source?.topic} until` +
            ' its retention ends. A message sent in a batch is skipped with its whole batch.',
        )
      )
        return;
      try {
        await this.bridgesApi(`${BRIDGES_API}/${bridge.id}/skip`, {
          method: 'POST',
          body: JSON.stringify({ messageId: id }),
        });
        this.notify(`Message ${id} skipped`);
        await this.loadBridgeStatus();
      } catch (e) {
        this.notify('Cataponte: ' + e.message, 'error');
      }
    },

    /**
     * Deletes a bridge after a confirmation that names it and warns about its subscription.
     * @param {string} id bridge id
     */
    async deleteBridge(id) {
      const bridge = this.bridges.list.find((b) => b.id === id);
      const warning = bridge ? await this.subscriptionWarning(bridge) : '';
      if (!confirm(`Delete bridge "${bridge?.name ?? id}"?\nThis will stop the relay immediately.${warning}`)) return;
      try {
        await this.bridgesApi(`${BRIDGES_API}/${id}`, { method: 'DELETE' });
        this.notify('Bridge deleted');
        await this.loadBridges();
        await this.loadBridgeStatus();
      } catch (e) {
        this.notify('Cataponte: ' + e.message, 'error');
      }
    },

    /**
     * Calls the bridge API (same origin; Catapulsar forwards it to Cataponte).
     * @param {string} path API path, e.g. BRIDGES_API + '/status'
     * @param {RequestInit} [options] fetch options
     * @returns {Promise<any>} parsed JSON body, or text for non-JSON responses
     */
    bridgesApi(path, options = {}) {
      return this.api(path, options);
    },
  };
}
