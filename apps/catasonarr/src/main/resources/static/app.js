// Which application this page is (orch.md decision 180): catarr's shared scripts (catarr/…) read it, so they say
// Catasonarr where Cataradarr's would say Cataradarr.

/**
 * The application: its id (the actor of what it does by itself, the browser's keys), its name, its icon and where its
 * list of changes is, given the ones wanted (a notice's See…, orch.md decision 213).
 */
const APP = Object.freeze({
  id: 'catasonarr',
  name: 'Catasonarr',
  icon: 'catasonarr-icon.svg',
  changes: (filters) => changesHref(filters),
});
