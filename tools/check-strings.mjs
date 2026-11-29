// Checks res/values*/strings.xml for things aapt rejects: bare apostrophes and bad \u escapes,
// and that every language has the same keys.  node tools/check-strings.mjs
import { readFileSync, readdirSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const res = join(dirname(fileURLToPath(import.meta.url)), '../app/src/main/res');
const dirs = readdirSync(res).filter((d) => d.startsWith('values'));
let problems = 0;
const keys = {};
for (const d of dirs) {
  let text;
  try { text = readFileSync(join(res, d, 'strings.xml'), 'utf8'); } catch { continue; }
  keys[d] = new Set();
  text.split('\n').forEach((line, i) => {
    const m = line.match(/<string name="([^"]+)"[^>]*>(.*)<\/string>/);
    if (!m) return;
    keys[d].add(m[1]);
    const body = m[2];
    if (/(^|[^\\])'/.test(body)) { console.log(`${d}/strings.xml:${i + 1} bare apostrophe in ${m[1]}`); problems++; }
    if (/\\u(?![0-9a-fA-F]{4})/.test(body)) { console.log(`${d}/strings.xml:${i + 1} bad \\u escape in ${m[1]}`); problems++; }
  });
}
const base = keys.values ?? new Set();
for (const [d, ks] of Object.entries(keys)) {
  if (d === 'values') continue;
  for (const k of base) if (!ks.has(k) && k !== 'app_name') { console.log(`${d}: missing ${k}`); problems++; }
  for (const k of ks) if (!base.has(k)) { console.log(`${d}: extra ${k}`); problems++; }
}
console.log(problems ? `${problems} problem(s)` : 'strings OK');
process.exit(problems ? 1 : 0);
