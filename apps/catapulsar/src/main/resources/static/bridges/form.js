// A bridge's form: source, destinations and options.

/**
 * The part of the page's Alpine component for the bridge form: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function bridgeFormPart() {
  return {
    /**
     * Lists the topics of the bridge form that its area's patterns do not allow.
     * @returns {string[]} topics outside the area
     */
    formOutsideTopics() {
      const f = this.bridges.form;
      const area = this.areaById(f?.areaId);
      if (!f || !area) return [];
      const topics = [f.source.topic, ...f.destinations.map((d) => d.topic)].filter(Boolean);
      return topics.filter((t) => !areaAllows(area.patterns, t));
    },

    /**
     * Opens the form for a new bridge, in the area of the open tab, and loads the topics for its pickers.
     */
    openNewBridge() {
      this.bridges.form = {
        id: null,
        name: '',
        description: '',
        enabled: true,
        source: { topic: '', subscription: '', subscriptionType: 'Failover' },
        subAuto: true, // the subscription follows the name (cataponte-<name>) until it is edited
        ordered: true,
        destinations: [],
        preserveKey: true,
        preserveProperties: true,
        areaId: this.currentArea()?.id ?? null,
      };
      this.bridges.srcFilter = '';
      this.bridges.dstFilter = '';
      this.loadAllTopics();
    },

    /**
     * Opens the form to edit a bridge, remembering its source to warn if it changes.
     * @param {object} bridge the bridge
     */
    openEditBridge(bridge) {
      const f = JSON.parse(JSON.stringify(bridge));
      f.subAuto = false;
      f.originalSource = { topic: bridge.source?.topic, subscription: bridge.source?.subscription };
      f.destinations = this.bridgeDestTopics(f).map((topic) => ({ topic }));
      delete f.destination;
      this.bridges.form = f;
      this.bridges.srcFilter = '';
      this.bridges.dstFilter = '';
      this.loadAllTopics();
    },

    // Destination topics of a bridge.
    /**
     * Lists the destination topics of a bridge.
     * @param {?object} b bridge
     * @returns {string[]} its destination topics
     */
    bridgeDestTopics(b) {
      return (b?.destinations || []).map((d) => d.topic).filter(Boolean);
    },

    /**
     * Tells whether a topic is a destination in the bridge form.
     * @param {string} t fully-qualified topic
     * @returns {boolean} whether it is selected
     */
    isDestSelected(t) {
      return this.bridges.form?.destinations.some((d) => d.topic === t);
    },

    /**
     * Adds a topic to the bridge form's destinations, or removes it.
     * @param {string} t fully-qualified topic
     */
    toggleDestination(t) {
      const ds = this.bridges.form.destinations;
      const i = ds.findIndex((d) => d.topic === t);
      if (i >= 0) ds.splice(i, 1);
      else ds.push({ topic: t });
    },

    /**
     * Tells whether the bridge form can be saved.
     * @returns {boolean} name, source, subscription and a destination are set, and nothing conflicts
     */
    bridgeFormValid() {
      const f = this.bridges.form;
      return Boolean(
        f &&
        f.name &&
        f.source.topic &&
        f.source.subscription &&
        f.destinations.length > 0 &&
        !this.orderedOnShared() &&
        this.formOutsideTopics().length === 0,
      );
    },

    /**
     * Ordered bridges cannot use a Shared subscription (Cataponte rejects it).
     * @returns {boolean} true when the form combines ordered mode with a Shared subscription
     */
    orderedOnShared() {
      const f = this.bridges.form;
      return Boolean(f?.ordered && f.source.subscriptionType === 'Shared');
    },

    /**
     * Keeps the subscription type consistent when the ordering mode is toggled.
     */
    onOrderedChange() {
      const f = this.bridges.form;
      if (f.ordered && f.source.subscriptionType === 'Shared') f.source.subscriptionType = 'Failover';
      if (!f.ordered && f.source.subscriptionType === 'Failover') f.source.subscriptionType = 'Shared';
    },

    // Walks tenants → namespaces → topics through Catapulsar's own API and
    // builds a flat list of full topic names for the bridge pickers.
    /**
     * Lists every topic, walking tenants and namespaces through Catapulsar's API, for the bridge pickers (system topics hidden).
     */
    async loadAllTopics() {
      this.bridges.topicsLoading = true;
      try {
        const tenants = await this.api('/api/v1/tenants');
        const perNs = await Promise.all(
          tenants.map(async (t) => {
            const nss = await this.api(`/api/v1/namespaces/${t}`).catch(() => []);
            return Promise.all(
              nss.map(async (nsRaw) => {
                const ns = nsRaw.includes('/') ? nsRaw.split('/').pop() : nsRaw;
                const topics = await this.api(`/api/v1/topics/${t}/${ns}`).catch(() => []);
                // what each topic is (orch.md decision 189): its full name, persistent or not
                return topics.map(
                  (tp) => `${tp.persistent === false ? 'non-persistent' : 'persistent'}://${t}/${ns}/${tp.name}`,
                );
              }),
            );
          }),
        );
        this.bridges.topics = perNs
          .flat(2)
          .filter((n) => !n.split('/').pop().startsWith('__')) // hide system topics
          .sort();
      } catch (e) {
        this.notify('Error loading topics: ' + e.message, 'error');
      } finally {
        this.bridges.topicsLoading = false;
      }
    },

    /**
     * Lists the topics a bridge picker offers.
     * @param {string} filter text typed in the picker
     * @param {string|string[]} [exclude] topics already used elsewhere in the form
     * @returns {string[]} topics matching the filter and allowed by the form's area
     */
    filteredTopics(filter, exclude = []) {
      const f = (filter || '').toLowerCase();
      const ex = Array.isArray(exclude) ? exclude : [exclude];
      const area = this.areaById(this.bridges.form?.areaId);
      return this.bridges.topics.filter(
        (t) => !ex.includes(t) && (!f || t.toLowerCase().includes(f)) && (!area || areaAllows(area.patterns, t)),
      );
    },

    /**
     * Closes the bridge form without saving.
     */
    closeBridgeForm() {
      this.bridges.form = null;
    },

    /** Keeps the subscription name at cataponte-<bridge name> until the user edits it. */
    onBridgeNameInput() {
      const f = this.bridges.form;
      if (f?.subAuto) f.source.subscription = f.name ? `cataponte-${f.name}` : '';
    },

    /**
     * Creates or updates the bridge in the form (asking first when an edit changes its source), then reloads the list.
     */
    async saveBridge() {
      const f = this.bridges.form;
      const isNew = !f.id;
      const o = f.originalSource;
      if (!isNew && o && (o.topic !== f.source.topic || o.subscription !== f.source.subscription)) {
        const old = this.bridges.list.find((b) => b.id === f.id);
        const warning = old ? await this.subscriptionWarning(old) : '';
        if (
          !confirm(
            `Save bridge "${f.name}" with another source or subscription?${warning.replace('Its subscription', 'Its old subscription')}`,
          )
        )
          return;
      }
      this.bridges.formSaving = true;
      try {
        const payload = {
          name: f.name,
          description: f.description,
          enabled: f.enabled,
          source: f.source,
          destinations: f.destinations,
          preserveKey: f.preserveKey,
          preserveProperties: f.preserveProperties,
          ordered: f.ordered,
          areaId: f.system ? null : f.areaId || null,
          version: f.version ?? null,
        };
        if (isNew) {
          await this.bridgesApi(BRIDGES_API, { method: 'POST', body: JSON.stringify(payload) });
        } else {
          await this.bridgesApi(`${BRIDGES_API}/${f.id}`, { method: 'PUT', body: JSON.stringify(payload) });
        }
        this.bridges.form = null;
        await this.loadBridges();
        await this.loadBridgeStatus();
        this.notify(isNew ? 'Bridge created' : 'Bridge updated');
      } catch (e) {
        this.notify('Cataponte: ' + e.message, 'error');
      } finally {
        this.bridges.formSaving = false;
      }
    },
  };
}
