// A topic's messages: produce, peek the backlog, view and edit a message, skip and clear.

/**
 * The part of the page's Alpine component for a topic's messages: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function messagesPart() {
  return {
    /**
     * Opens a peeked message read-only.
     * @param {object} msg the message
     */
    openView(msg) {
      this.modal = { type: 'view', message: msg, editPayload: msg.payload, editKey: msg.key || '', saving: false };
    },

    /**
     * Opens a peeked message to produce it again, with its key and payload editable.
     * @param {object} msg the message
     */
    openEdit(msg) {
      this.modal = { type: 'edit', message: msg, editPayload: msg.payload, editKey: msg.key || '', saving: false };
    },

    /**
     * Closes the message dialog.
     */
    closeModal() {
      this.modal.type = null;
    },

    /**
     * Produces the edited message on the selected topic, then closes the dialog.
     */
    async saveEdit() {
      this.modal.saving = true;
      try {
        const res = await this.api(
          `/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${this.sel.topic}/produce`,
          {
            method: 'POST',
            body: JSON.stringify({ payload: this.modal.editPayload, key: this.modal.editKey || null }),
          },
        );
        this.notify('Re-produced → ' + res.messageId);
        this.closeModal();
        await this.loadStats();
      } catch (e) {
        this.notify('Error: ' + e.message, 'error');
      } finally {
        this.modal.saving = false;
      }
    },

    // Skips the first `n` messages from the subscription cursor via Spring backend.
    // "Skip" on message #i (0-based) passes n=i+1 so all messages up to and including #i are skipped.
    /**
     * Skips messages of the selected subscription, after a confirmation (irreversible, audited).
     * @param {number} n how many messages
     */
    async skipMessages(n) {
      if (!confirm(`Skip ${n} message(s) from subscription "${this.backlog.sub}"?\nThis is irreversible.`)) return;
      try {
        await this.api(
          `/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${this.sel.topic}/subscriptions/${encodeURIComponent(this.backlog.sub)}/skip/${n}`,
          { method: 'POST' },
        );
        this.notify(`Skipped ${n} message(s) from "${this.backlog.sub}"`);
        await Promise.all([this.peekMessages(), this.refreshStats()]);
      } catch (e) {
        this.notify('Skip failed: ' + e.message, 'error');
      }
    },

    /**
     * Skips every peeked message of the selected subscription.
     */
    async skipAll() {
      const n = this.backlog.messages.length;
      await this.skipMessages(n);
    },

    /**
     * Skips every message in a subscription's backlog (Overview → Subscription Details).
     * @param {string} sub subscription name
     * @param {number} backlog current backlog size, shown in the confirmation
     */
    async clearBacklog(sub, backlog) {
      if (
        !confirm(
          `Clear the whole backlog of subscription "${sub}" (${this.fmtNum(backlog)} message(s))?\n` +
            'The messages will never be delivered to this subscription. This is irreversible.',
        )
      )
        return;
      try {
        await this.api(
          `/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${this.sel.topic}/subscriptions/${encodeURIComponent(sub)}/clear-backlog`,
          { method: 'POST' },
        );
        this.notify(`Backlog of "${sub}" cleared`);
        await this.refreshStats();
      } catch (e) {
        this.notify('Clear backlog failed: ' + e.message, 'error');
      }
    },

    /**
     * Produces the message typed in the Produce tab on the selected topic.
     */
    async sendMessage() {
      if (!this.produce.payload.trim()) return;
      this.loading.produce = true;
      this.produce.lastId = null;
      try {
        const res = await this.api(
          `/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${this.sel.topic}/produce`,
          {
            method: 'POST',
            body: JSON.stringify({ payload: this.produce.payload, key: this.produce.key }),
          },
        );
        this.produce.lastId = res.messageId;
        this.notify('Message sent');
        await this.loadStats();
      } catch (e) {
        this.notify('Error sending: ' + e.message, 'error');
      } finally {
        this.loading.produce = false;
      }
    },

    /** Opens the Backlog tab: subscription names and their statistics are loaded in the background. */
    openBacklogTab() {
      this.tab = 'backlog';
      this.loadSubs();
      this.refreshStats();
    },

    /**
     * Subscriptions for the Backlog list, with their statistics from the topic stats when available.
     * @returns {{name: string, stats: object|undefined}[]} sorted by name
     */
    backlogSubs() {
      const stats = this.stats?.subscriptions ?? {};
      const names = new Set([...this.subscriptions, ...Object.keys(stats)]);
      return [...names].sort().map((name) => ({ name, stats: stats[name] }));
    },

    /**
     * Selects a subscription and peeks its backlog straight away (audited as PEEK_MESSAGES).
     * @param {string} name subscription name
     */
    async selectBacklogSub(name) {
      this.backlog.sub = name;
      await this.peekMessages();
    },

    /**
     * Peeks the first messages of the selected subscription's backlog without consuming them (audited).
     */
    async peekMessages() {
      if (!this.backlog.sub) return;
      const sub = this.backlog.sub;
      const count = Math.min(100, Math.max(1, Number(this.backlog.count) || 10));
      this.backlog.count = count;
      this.loading.backlog = true;
      this.backlog.messages = [];
      this.backlog.queried = false;
      try {
        const messages = await this.api(
          `/api/v1/topics/${this.sel.tenant}/${this.sel.namespace}/${this.sel.topic}/peek/${encodeURIComponent(sub)}?count=${count}`,
        );
        if (this.backlog.sub !== sub) return; // another subscription was clicked meanwhile
        this.backlog.messages = messages;
        this.backlog.queried = true;
      } catch (e) {
        this.notify('Peek error: ' + e.message, 'error');
      } finally {
        if (this.backlog.sub === sub) this.loading.backlog = false;
      }
    },
  };
}
