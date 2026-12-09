// The state the page's views share: the tree's choices, the topic open, its tab, what loads, the toast and the
// message dialog.

/**
 * The part of the page's Alpine component for the state the views share: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function statePart() {
  return {
    tenants: [],

    /** Phones (< 768 px): whether the sidebar drawer is open. */
    drawerOpen: false,

    /** Who is signed in through Dex (SEC-2); login is false without login (profile no-auth). */
    session: { user: null, login: false },

    namespaces: [],

    topics: [],

    sel: { tenant: null, namespace: null, topic: null },

    tab: 'stats',

    stats: null,

    subscriptions: [],

    newTopic: '',

    newSub: '',

    produce: { payload: '', key: '', lastId: null },

    backlog: { sub: '', count: 10, messages: [], queried: false },

    toast: { msg: '', type: 'success' },

    loading: {
      tenants: false,
      namespaces: false,
      topics: false,
      stats: false,
      subs: false,
      produce: false,
      backlog: false,
      newSub: false,
    },

    modal: { type: null, message: null, editPayload: '', editKey: '', saving: false },
  };
}
