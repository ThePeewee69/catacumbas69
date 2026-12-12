// ESLint for Catasonarr's static UI (orch.md JS-6, JS-4; decisions 94 and 112), as Catapulsar's.
import { readdirSync, readFileSync } from 'node:fs';
import { join, relative } from 'node:path';
import js from '@eslint/js';
import jsdoc from 'eslint-plugin-jsdoc';
import globals from 'globals';

// The page's scripts are classic scripts, one per area (orch.md decision 165): what one declares at its top level
// the others use. Each file is told the others' names (a let can be assigned, the rest only read); a name declared
// in two files stops the lint, as the browser would stop at the second (or keep only the last function).
const STATIC = 'src/main/resources/static';
const scripts = readdirSync(STATIC, { recursive: true })
  .filter((f) => f.endsWith('.js'))
  .map((f) => join(STATIC, f).replaceAll('\\', '/'));
// catarr's shared scripts, served under /catarr/ from its jar (orch.md decision 180): what they declare the page's
// scripts use too, and the names catarr's scripts call back must be declared here.
const CATARR = '../catarr/src/main/resources/META-INF/resources/catarr';
const shared = readdirSync(CATARR, { recursive: true })
  .filter((f) => f.endsWith('.js'))
  .map((f) => join(CATARR, f).replaceAll('\\', '/'));
const FOR_CATARR = ['APP', 'route', 'onApiWrite', 'dateTime', 'openRows'];
const declared = new Map();
for (const file of [...shared, ...scripts]) {
  const names = {};
  for (const [, kind, name] of readFileSync(file, 'utf8').matchAll(
    /^(?:async )?(function|let|const) ([A-Za-z_$][\w$]*)/gm,
  )) {
    names[name] = kind === 'let' ? 'writable' : 'readonly';
  }
  declared.set(file, names);
}
const owner = new Map();
for (const [file, names] of declared) {
  for (const name of Object.keys(names)) {
    if (owner.has(name)) {
      throw new Error(`${name} is declared in ${owner.get(name)} and in ${file}`);
    }
    owner.set(name, file);
  }
}
for (const name of FOR_CATARR) {
  if (!owner.has(name) || owner.get(name).startsWith(CATARR)) {
    throw new Error(`catarr's scripts call ${name}, which the page's own scripts must declare`);
  }
}
const othersOf = (file) =>
  Object.assign({}, ...[...declared].filter(([other]) => other !== file).map(([, names]) => names));

export default [
  js.configs.recommended,
  {
    files: [`${STATIC}/**/*.js`],
    languageOptions: {
      ecmaVersion: 2022,
      sourceType: 'script',
      globals: { ...globals.browser },
    },
    plugins: { jsdoc },
    settings: { jsdoc: { mode: 'jsdoc' } },
    rules: {
      // JS-1
      'prefer-const': 'error',
      'no-var': 'error',
      // `x == null` (null or undefined) is the one loose comparison allowed (JS-1).
      eqeqeq: ['error', 'always', { null: 'ignore' }],
      // JS-4: every function has a JSDoc block with a summary, @param for each parameter and @returns when it
      // returns a value.
      'jsdoc/require-jsdoc': ['error', { require: { FunctionDeclaration: true } }],
      'jsdoc/require-description': 'error',
      'jsdoc/require-param': 'error',
      'jsdoc/require-param-type': 'error',
      'jsdoc/check-param-names': 'error',
      'jsdoc/require-returns': 'error',
      'jsdoc/require-returns-type': 'error',
      'jsdoc/check-tag-names': 'error',
      'jsdoc/check-types': 'error',
      'jsdoc/no-undefined-types': 'off',
      // What a file declares at its top level is used by the others (decision 165)
      'no-unused-vars': ['error', { vars: 'local' }],
    },
  },
  ...scripts.map((file) => ({
    files: [relative('.', file).replaceAll('\\', '/')],
    languageOptions: { globals: othersOf(file) },
  })),
];
