// Numbers, sizes, dates and JSON as the page shows them.

/**
 * The part of the page's Alpine component for formatters: its state and methods, joined to the others
 * by app() (main.js).
 *
 * @returns {object} the part
 */
function formatPart() {
  return {
    /**
     * Formats a rate with two decimals.
     * @param {?number} n value
     * @returns {string} e.g. "1.50", or "—" when missing
     */
    fmt(n) {
      return n == null ? '—' : parseFloat(n).toFixed(2);
    },

    /**
     * Formats a whole number with thousands separators.
     * @param {?number} n value
     * @returns {string} e.g. "1,234", or "—" when missing
     */
    fmtNum(n) {
      return n == null ? '—' : parseInt(n).toLocaleString('en');
    },

    /**
     * Formats a byte count; a negative or missing value (Pulsar's "not computed") is shown as "—".
     * @param {?number} b bytes
     * @returns {string} e.g. "1.5 KB"
     */
    fmtBytes(b) {
      if (b == null || b < 0) return '—';
      if (!b) return '0 B';
      const k = 1024,
        sizes = ['B', 'KB', 'MB', 'GB', 'TB'];
      const i = Math.floor(Math.log(b) / Math.log(k));
      return (b / Math.pow(k, i)).toFixed(1) + ' ' + sizes[i];
    },

    /**
     * Formats a timestamp as a short date and time.
     * @param {?(number|string)} ts epoch milliseconds or ISO-8601
     * @returns {string} e.g. "13/11/2026, 21:00:00", or "—" when missing
     */
    fmtDate(ts) {
      if (!ts) return '—';
      return new Date(ts).toLocaleString('en-GB', { dateStyle: 'short', timeStyle: 'medium' });
    },

    /**
     * Shortens a text with an ellipsis.
     * @param {?string} s text
     * @param {number} n maximum length
     * @returns {string} the text, cut to n characters
     */
    truncate(s, n) {
      if (!s) return '';
      return s.length > n ? s.slice(0, n) + '…' : s;
    },

    /**
     * Indents a JSON text; anything else is returned as it is.
     * @param {?string} s text
     * @returns {string} the indented JSON, or the text
     */
    prettyJson(s) {
      if (!s) return '';
      try {
        return JSON.stringify(JSON.parse(s), null, 2);
      } catch {
        return s;
      }
    },
  };
}
