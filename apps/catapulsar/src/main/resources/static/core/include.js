// The page's pieces (orch.md decision 167): index.html holds places marked data-include="<file>"; each is
// replaced by its file, the pieces' own places too, and then Alpine is started, once the whole page is there.

/** The version the page was loaded with (?v=…), so its pieces come from the same version, not from a cache. */
const PAGE_VERSION = new URL(document.currentScript.src).search;

/**
 * Puts every piece of the page in its place, then starts Alpine. A piece that does not load leaves a line saying
 * so; Alpine starts all the same, so the rest of the page works. A piece that comes from the login page (the session
 * ended) reloads the page, which goes through Dex.
 */
async function includePieces() {
  let places = [...document.querySelectorAll('[data-include]')];
  while (places.length > 0) {
    await Promise.all(places.map(includePiece));
    places = [...document.querySelectorAll('[data-include]')];
  }
  const alpine = document.createElement('script');
  alpine.src = document.querySelector('link[data-alpine]').href;
  document.head.append(alpine);
}

/**
 * Replaces one place by its piece.
 *
 * @param {HTMLElement} place the element with data-include
 */
async function includePiece(place) {
  const file = place.dataset.include;
  try {
    const response = await fetch(`/${file}${PAGE_VERSION}`, { credentials: 'same-origin' });
    if (response.redirected || !response.ok) {
      throw new Error(response.redirected ? 'the session ended' : `HTTP ${response.status}`);
    }
    const range = document.createRange();
    range.selectNode(place);
    place.replaceWith(range.createContextualFragment(await response.text()));
  } catch (e) {
    if (e.message === 'the session ended' && !reloadingForLogin) {
      reloadingForLogin = true;
      window.location.reload();
    }
    const problem = document.createElement('p');
    problem.className = 'include-problem';
    problem.textContent = `This part of the page did not load (${file}): ${e.message}`;
    place.replaceWith(problem);
  }
}
