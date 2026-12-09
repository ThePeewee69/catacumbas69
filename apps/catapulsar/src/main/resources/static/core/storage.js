// What this browser keeps: per-browser choices read back with a fallback.

/**
 * Reads a per-browser preference.
 * @param {string} key localStorage key
 * @param {string} fallback value when missing or storage is unavailable
 * @param {string[]} allowed accepted values
 * @returns {string} the stored value or the fallback
 */
function storedChoice(key, fallback, allowed) {
  try {
    const v = localStorage.getItem(key);
    return allowed.includes(v) ? v : fallback;
  } catch {
    return fallback;
  }
}
