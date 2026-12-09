// The signed-in user and Sign out (SEC-2).

/**
 * The part of the page's Alpine component for the session: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function sessionPart() {
  return {
    /** Loads who is signed in, for the top bar; nothing shows if it cannot be read. */
    async loadSession() {
      try {
        this.session = await this.api('/api/v1/session');
      } catch {
        /* keep the top bar without the user */
      }
    },

    /**
     * Signs out of Catapulsar and of Dex: a form POST to /logout with the CSRF token, so the browser follows
     * the redirects to Dex and back to the page, which asks for the password again.
     */
    signOut() {
      const form = document.createElement('form');
      form.method = 'post';
      form.action = '/logout';
      const token = document.createElement('input');
      token.type = 'hidden';
      token.name = '_csrf';
      token.value = csrfToken();
      form.append(token);
      document.body.append(form);
      form.submit();
    },
  };
}
