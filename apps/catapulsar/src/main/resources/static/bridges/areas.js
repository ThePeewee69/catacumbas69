// Bridge areas (ADR 0014): the tabs, and the areas' forms.

/** Bridge areas API (ADR 0014), forwarded to Cataponte like the bridges. */
const AREAS_API = '/api/v1/areas';

/**
 * Compiles one area pattern (ADR 0014), with the same rules as Cataponte: written without persistent://,
 * `*` within one segment, `**` across segments, `non-persistent://` for non-persistent topics.
 * @param {string} pattern the glob
 * @returns {(topic: string) => boolean} whether a full topic name matches
 */
function areaPatternMatcher(pattern) {
  const nonPersistent = 'non-persistent://';
  const persistent = !pattern.startsWith(nonPersistent);
  const body = persistent ? pattern : pattern.slice(nonPersistent.length);
  let regex = '';
  for (let i = 0; i < body.length; i++) {
    if (body[i] === '*' && body[i + 1] === '*') {
      regex += '.*';
      i++;
    } else if (body[i] === '*') regex += '[^/]*';
    else regex += body[i].replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  }
  const compiled = new RegExp(`^${regex}$`);
  const scheme = persistent ? 'persistent://' : nonPersistent;
  return (topic) => typeof topic === 'string' && topic.startsWith(scheme) && compiled.test(topic.slice(scheme.length));
}

/**
 * Whether a topic is allowed by an area's patterns; an area without patterns allows every topic.
 * @param {string[]} patterns the area's globs
 * @param {string} topic full topic name
 * @returns {boolean} true when it matches one pattern, or there are none
 */
function areaAllows(patterns, topic) {
  if (!patterns || patterns.length === 0) return true;
  return patterns.some((p) => areaPatternMatcher(p)(topic));
}

/**
 * The part of the page's Alpine component for bridge areas: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function areasPart() {
  return {
    /**
     * Loads the areas; the first time, reopens the last tab used (System when it is gone).
     * @param {boolean} [restoreTab] pick the remembered tab after loading
     */
    async loadAreas(restoreTab = false) {
      try {
        const areas = await this.bridgesApi(AREAS_API);
        if (JSON.stringify(areas) !== JSON.stringify(this.bridges.areas)) this.bridges.areas = areas;
      } catch {
        /* keep the current areas; Cataponte errors show with the bridges */
      }
      if (restoreTab) {
        let stored = null;
        try {
          stored = localStorage.getItem(BRIDGES_TAB_KEY);
        } catch {
          /* not remembered */
        }
        this.bridges.tab = this.bridgeTabExists(stored) ? stored : 'system';
      } else if (!this.bridgeTabExists(this.bridges.tab)) {
        this.bridges.tab = 'system';
      }
    },

    /**
     * Tells whether a Bridges tab exists.
     * @param {?string} key tab key: 'system', 'general' or an area id
     * @returns {boolean} whether the tab exists
     */
    bridgeTabExists(key) {
      return key === 'system' || key === 'general' || this.bridges.areas.some((a) => a.id === key);
    },

    /**
     * Lists the Bridges tabs: System, Bridges, then one per area.
     * @returns {Array<{key: string, label: string, count: number}>} the tabs, with how many bridges each has
     */
    bridgeTabs() {
      const list = this.bridges.list;
      return [
        { key: 'system', label: 'System', count: list.filter((b) => b.system).length },
        { key: 'general', label: 'Bridges', count: list.filter((b) => this.inGeneralGroup(b)).length },
        ...this.bridges.areas.map((a) => ({
          key: a.id,
          label: a.name,
          count: list.filter((b) => b.areaId === a.id).length,
        })),
      ];
    },

    /**
     * Bridges without an area, or whose area no longer exists, are in the general group.
     * @param {object} bridge the bridge
     * @returns {boolean} true when it belongs to the Bridges tab
     */
    inGeneralGroup(bridge) {
      return !bridge.system && (!bridge.areaId || !this.bridges.areas.some((a) => a.id === bridge.areaId));
    },

    /**
     * Lists the bridges of the open tab.
     * @returns {object[]} bridges
     */
    tabBridges() {
      const tab = this.bridges.tab;
      if (tab === 'system') return this.bridges.list.filter((b) => b.system);
      if (tab === 'general') return this.bridges.list.filter((b) => this.inGeneralGroup(b));
      return this.bridges.list.filter((b) => b.areaId === tab);
    },

    /**
     * Opens a tab and remembers it in this browser.
     * @param {string} key 'system', 'general' or an area id
     */
    selectBridgeTab(key) {
      this.bridges.tab = key;
      try {
        localStorage.setItem(BRIDGES_TAB_KEY, key);
      } catch {
        /* not remembered */
      }
    },

    /**
     * Gives the area of the open Bridges tab.
     * @returns {?object} the area, or null on System and Bridges
     */
    currentArea() {
      return this.bridges.areas.find((a) => a.id === this.bridges.tab) ?? null;
    },

    /**
     * Finds an area.
     * @param {?string} id area id
     * @returns {?object} the area, or null
     */
    areaById(id) {
      return id ? (this.bridges.areas.find((a) => a.id === id) ?? null) : null;
    },

    /**
     * Opens the form for a new area, loading the topics for its preview.
     */
    openNewArea() {
      this.bridges.areaForm = { id: null, name: '', description: '', patternsText: '', version: null };
      if (this.bridges.topics.length === 0) this.loadAllTopics();
    },

    /**
     * Opens the form to edit an area.
     * @param {object} area the area
     */
    openEditArea(area) {
      this.bridges.areaForm = {
        id: area.id,
        name: area.name,
        description: area.description || '',
        patternsText: (area.patterns || []).join('\n'),
        version: area.version,
      };
      if (this.bridges.topics.length === 0) this.loadAllTopics();
    },

    /**
     * Reads the patterns typed in the area form.
     * @returns {string[]} one per non-empty line
     */
    areaFormPatterns() {
      return (this.bridges.areaForm?.patternsText || '')
        .split('\n')
        .map((p) => p.trim())
        .filter(Boolean);
    },

    /**
     * Lists the existing topics the area form's patterns match, for the preview.
     * @returns {string[]} matching topics; none while a pattern is invalid
     */
    areaFormMatches() {
      const patterns = this.areaFormPatterns();
      try {
        return this.bridges.topics.filter((t) => areaAllows(patterns, t));
      } catch {
        return [];
      }
    },

    /**
     * Creates or updates the area in the form, then reloads the areas.
     */
    async saveArea() {
      const f = this.bridges.areaForm;
      const isNew = !f.id;
      this.bridges.areaSaving = true;
      try {
        const payload = {
          name: f.name.trim(),
          description: f.description,
          patterns: this.areaFormPatterns(),
          version: f.version ?? null,
        };
        const saved = isNew
          ? await this.bridgesApi(AREAS_API, { method: 'POST', body: JSON.stringify(payload) })
          : await this.bridgesApi(`${AREAS_API}/${f.id}`, { method: 'PUT', body: JSON.stringify(payload) });
        this.bridges.areaForm = null;
        await this.loadAreas();
        await this.loadBridges();
        if (saved?.id) this.selectBridgeTab(saved.id);
        this.notify(isNew ? `Area "${payload.name}" created` : `Area "${payload.name}" updated`);
      } catch (e) {
        this.notify('Cataponte: ' + e.message, 'error');
      } finally {
        this.bridges.areaSaving = false;
      }
    },

    /**
     * Starts deleting an area: an empty one only needs a confirmation, otherwise a dialog asks what happens to its bridges.
     * @param {object} area the area
     */
    askDeleteArea(area) {
      const count = this.bridges.list.filter((b) => b.areaId === area.id).length;
      if (count === 0) {
        if (confirm(`Delete area "${area.name}"? It has no bridges.`)) this.deleteArea(area, null, null);
        return;
      }
      this.bridges.areaDelete = { area, count, choice: 'move', to: '' };
    },

    /** Applies the choice of the delete dialog. */
    confirmDeleteArea() {
      const d = this.bridges.areaDelete;
      if (
        d.choice === 'delete' &&
        !confirm(
          `Delete area "${d.area.name}" and its ${d.count} bridge(s)? Their relays stop immediately,` +
            ' and their subscriptions are deleted about 30 s later with whatever is in their backlog.',
        )
      ) {
        return;
      }
      this.deleteArea(d.area, d.choice, d.choice === 'move' ? d.to : null);
    },

    /**
     * Deletes an area through Cataponte, which audits it and every bridge it deletes or moves.
     * @param {object} area the area
     * @param {?string} choice 'delete' or 'move' for an area with bridges
     * @param {?string} to area to move them to; empty for Bridges
     */
    async deleteArea(area, choice, to) {
      const query = new URLSearchParams();
      if (choice) query.set('bridges', choice);
      if (to) query.set('to', to);
      const suffix = query.toString() ? `?${query}` : '';
      this.bridges.areaSaving = true;
      try {
        await this.bridgesApi(`${AREAS_API}/${area.id}${suffix}`, { method: 'DELETE' });
        this.bridges.areaDelete = null;
        this.selectBridgeTab(choice === 'move' && to ? to : choice === 'move' ? 'general' : 'system');
        await this.loadAreas();
        await this.loadBridges();
        await this.loadBridgeStatus();
        this.notify(`Area "${area.name}" deleted`);
      } catch (e) {
        this.notify('Cataponte: ' + e.message, 'error');
      } finally {
        this.bridges.areaSaving = false;
      }
    },
  };
}
