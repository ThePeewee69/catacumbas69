// What every page shares: the page change counter, what the page shown does on a change, the CSRF cookie and the
// element pages are drawn into.

/** Grows on every page change, so work a page left behind (the import's searches) stops. */
// eslint-disable-next-line prefer-const -- main.js's route() makes it grow
let generation = 0;

/**
 * What the page shown does when the application says something changed (orch.md decision 118): set by each page as it is
 * drawn, cleared on every page change.
 *
 * @type {((change: object) => void) | null}
 */
// eslint-disable-next-line prefer-const -- each page sets it
let onChange = null;

/** The cookie Spring Security writes the CSRF token into (SEC-2). */
const CSRF_COOKIE = 'XSRF-TOKEN';

/** The element each page is drawn into. */
const page = document.getElementById('page');
