// Desktop test for app/src/main/assets/scanner.js: runs the same steps as the Android app
// (load, wait until stable, discover, count, walk pages) in headless Chrome over CDP.
// No dependencies; needs Node 22+ and Chrome.
//
//   node tools/scan.mjs <url> [label to count] [maxPages]
//
import { spawn } from 'node:child_process';
import { readFileSync, mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const [url, wanted, maxPagesArg] = process.argv.slice(2);
if (!url) { console.error('usage: node tools/scan.mjs <url> [label] [maxPages]'); process.exit(1); }
const maxPages = Number(maxPagesArg || 10);
const here = dirname(fileURLToPath(import.meta.url));
const SCANNER = readFileSync(join(here, '../app/src/main/assets/scanner.js'), 'utf8');
const CHROME = process.env.CHROME || 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const PORT = 9334;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const chrome = spawn(CHROME, ['--headless=new', '--disable-gpu', `--user-data-dir=${mkdtempSync(join(tmpdir(), 'pw-'))}`,
  `--remote-debugging-port=${PORT}`, '--window-size=1400,3000', 'about:blank'], { stdio: 'ignore' });

let wsUrl;
for (let i = 0; i < 50 && !wsUrl; i++) {
  try { wsUrl = (await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json()).find((t) => t.type === 'page')?.webSocketDebuggerUrl; } catch {}
  if (!wsUrl) await sleep(200);
}
const ws = new WebSocket(wsUrl);
await new Promise((r) => ws.addEventListener('open', r, { once: true }));
let id = 0; const pending = new Map();
ws.addEventListener('message', (ev) => { const m = JSON.parse(ev.data); if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); } });
const send = (method, params = {}) => new Promise((res) => { const mid = ++id; pending.set(mid, res); ws.send(JSON.stringify({ id: mid, method, params })); });
// Same wrapping as Scanner.kt: inject (guarded), then evaluate one expression.
const js = async (expr) => {
  const r = await send('Runtime.evaluate', { expression: `${SCANNER};JSON.stringify(${expr})`, returnByValue: true });
  const v = r.result?.result?.value; return v ? JSON.parse(v) : null;
};

async function waitStable(opts, base, endOpt, known, prevSig) {
  let last = -1, stable = 0, c;
  for (let t = 0; t < 50; t++) {
    c = await js(`__PW.count(${JSON.stringify(opts)}, ${JSON.stringify(base)}, ${JSON.stringify(endOpt)}, ${JSON.stringify(known)})`);
    const sig = await js(`__PW.signature(${JSON.stringify(base)})`);
    const moved = prevSig == null || sig !== prevSig;
    if (moved && c.base > 0 && c.base === last && c.ready === 'complete') { if (++stable >= 3) return { c, sig }; } else stable = 0;
    last = c.base;
    await sleep(600);
  }
  return { c, sig: await js(`__PW.signature(${JSON.stringify(base)})`), timeout: true };
}

await send('Page.enable');
await send('Page.navigate', { url });
await sleep(4000);
let disc;
for (let t = 0; t < 20; t++) { disc = await js('__PW.discover()'); if (disc.families.length) break; await sleep(800); }
console.log('page:', await js(`({title: document.title, url: location.href, text: document.body.innerText.replace(/\\s+/g, ' ').slice(0, 200)})`));
console.log('next button:', disc.next);
for (const f of disc.families) {
  console.log(`\n[${f.kind}] ${f.base}  total=${f.total}  end=${f.endKey}${f.example ? `  e.g. "${f.example}"` : ''}`);
  for (const o of f.options) console.log(`   ${String(o.count).padStart(3)}  ${o.label}   (${o.selector}${o.text ? ` = "${o.text}"` : ''})`);
}

if (wanted) {
  const fam = disc.families.find((f) => f.options.some((o) => o.label.toLowerCase() === wanted.toLowerCase()));
  if (!fam) { console.log(`\nno family with label "${wanted}"`); }
  else {
    const opts = fam.options.filter((o) => o.label.toLowerCase() === wanted.toLowerCase()).map((o) => ({ selector: o.selector, text: o.text }));
    const end = fam.endKey ? fam.options.find((o) => o.key === fam.endKey) : null;
    const endOpt = end ? { selector: end.selector, text: end.text } : null;
    const known = fam.options.map((o) => ({ selector: o.selector, text: o.text }));
    console.log(`\ncounting "${wanted}" in ${fam.base}; stop at a page that is all "${end?.label ?? '-'}"`);
    let total = 0, sig = null;
    for (let p = 1; p <= maxPages; p++) {
      const r = await waitStable(opts, fam.base, endOpt, known, sig);
      sig = r.sig; total += r.c.sum;
      console.log(`page ${p}: ${r.c.sum} (items ${r.c.base}, known statuses ${r.c.known}, end ${r.c.end})${r.timeout ? ' [timeout]' : ''}`);
      if (endOpt ? r.c.base > 0 && r.c.end === r.c.base : r.c.known === 0) { console.log('stop: end of interesting items'); break; }
      if (!(await js('__PW.clickNext()'))) { console.log('stop: no next button'); break; }
    }
    console.log(`TOTAL ${wanted}: ${total}`);
  }
}
ws.close(); chrome.kill(); process.exit(0);
