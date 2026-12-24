#!/usr/bin/env node
'use strict';
// DSH altyapı öz-testi: toolchain/undo/memory/vault/watcher. Sonuçları geçmişe yazar.
const fs = require('fs'), path = require('path'), crypto = require('crypto'), { execFileSync } = require('child_process');
const HOME = process.env.HOME, BIN = path.join(HOME, 'bin'), V = process.env.VAULT || '/sdcard/SecondBrain';
const H = path.join('/sdcard/dsh/evals'); const HIST = path.join(H, 'history.jsonl');
const now = () => { const p = n => String(n).padStart(2, '0'); const d = new Date(Date.now() + 3 * 3600e3);
  return d.getUTCFullYear() + '-' + p(d.getUTCMonth() + 1) + '-' + p(d.getUTCDate()) + ' ' + p(d.getUTCHours()) + ':' + p(d.getUTCMinutes()) + ':' + p(d.getUTCSeconds()); };
const results = [];
const check = (name, fn) => { try { const d = fn(); results.push({ name, ok: true, detail: d == null ? '' : String(d) }); } catch (e) { results.push({ name, ok: false, detail: e.message }); } };
const must = (c, m) => { if (!c) throw new Error(m); };
const run = (args) => execFileSync(process.execPath, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });

const T = fs.mkdtempSync(path.join(HOME, 'tmp', 'vfy-'));
check('node sürümü ≥ 20', () => { const v = process.versions.node.split('.').map(Number); must(v[0] >= 20, 'eski: ' + process.version); return process.version; });
check('yardımcı scriptler var', () => { for (const f of ['undo.js', 'undo-watch.js', 'memory.js']) must(fs.existsSync(path.join(BIN, f)), f + ' yok'); return '3 script'; });

check('undo: snap → boz → restore döngüsü', () => {
  const d = path.join(T, 'u'); fs.mkdirSync(path.join(d, 'sub'), { recursive: true });
  fs.writeFileSync(path.join(d, 'a.txt'), 'A1'); fs.writeFileSync(path.join(d, 'sub/b.txt'), 'B1'); fs.writeFileSync(path.join(d, 'sub/c.txt'), 'C1');
  run([path.join(BIN, 'undo.js'), 'snap', d, '-m', 'selftest']);
  fs.writeFileSync(path.join(d, 'a.txt'), 'A2'); fs.rmSync(path.join(d, 'sub/c.txt')); fs.writeFileSync(path.join(d, 'sub/yeni.txt'), 'Y');
  run([path.join(BIN, 'undo.js'), 'restore', 'last', '--prune']);
  must(fs.readFileSync(path.join(d, 'a.txt'), 'utf8') === 'A1', 'değişen dosya geri gelmedi');
  must(fs.existsSync(path.join(d, 'sub/c.txt')), 'silinen dosya dönmedi');
  must(!fs.existsSync(path.join(d, 'sub/yeni.txt')), 'fazla dosya silinmedi');
  return '3/3 doğru';
});
check('undo: depo sağlığı', () => { const out = run([path.join(BIN, 'undo.js'), 'stats']); must(/nesne/.test(out), 'stats okunamadı'); return out.trim().split(' · ').slice(1, 3).join(' · '); });
check('memory: boot özeti bölümleri', () => {
  const out = run([path.join(BIN, 'memory.js'), 'boot']);
  for (const s of ['# BAĞLAM', '## Açık işler', '## Log (son 5)']) must(out.includes(s), 'eksik bölüm: ' + s);
  must(out.length > 400 && out.length < 20000, 'boyut anormal: ' + out.length);
  return out.split('\n').length + ' satır / ' + out.length + ' bayt';
});
check('vault: zorunlu dosyalar', () => { for (const f of ['index.md', '90 System/profile.md', '90 System/context.md', '90 System/log.md', '90 System/handoff.md', 'AGENTS.md']) must(fs.existsSync(path.join(V, f)), 'yok: ' + f); return '6 dosya'; });
check('vault: bugünün log kaydı', () => { const today = now().slice(0, 10); const lg = fs.readFileSync(path.join(V, '90 System/log.md'), 'utf8');
  must(lg.includes(today), 'bugün (' + today + ') log kaydı yok'); return 'tarih ' + today; });
check('watcher çalışıyor', () => { let alive = false;
  for (const p of fs.readdirSync('/proc')) { if (!/^\d+$/.test(p)) continue; try { if (fs.readFileSync('/proc/' + p + '/cmdline', 'utf8').includes('undo-watch.js')) { alive = true; break; } } catch {} }
  must(alive, 'undo-watch süreci yok'); return 'süreç canlı'; });
check('politika: kademeler', () => {
  const { spawnSync } = require('child_process');
  const st = (k) => spawnSync(process.execPath, [path.join(BIN, 'policy.js'), 'check', k], { encoding: 'utf8' }).status;
  must(st('write.vault') === 0, 'write.vault AUTO değil');
  must(st('trade.order') === 2, 'trade.order ASK değil');
  must(st('privacy.credentials') === 1, 'privacy.credentials BLOCK değil');
  return 'AUTO / ASK / BLOCK doğru';
});
check('görme araçları', () => {
  for (const f of ['ocr.js', 'policy.js']) must(fs.existsSync(path.join(BIN, f)), f + ' yok');
  must(fs.existsSync('/sdcard/dsh/ocr/scan.sh'), 'scan.sh yok');
  return 'ocr + policy hazır';
});
check('R7 hesapçı: size.js bant kontrolü', () => {
  const mk = (stop) => { try { return execFileSync(process.execPath, [path.join(BIN, 'size.js'), '--side=short', '--entry=10.36', '--stop=' + stop, '--equity=6.76', '--atr=0.115', '--wick=10.447'], { encoding: 'utf8' }); } catch (e) { return e.stdout || ''; } };
  const tight = mk(10.40), wide = mk(10.50);
  must(/WARN\(R7a\)/.test(tight), 'dar stop fitil içinde uyarısı yok');
  must(/OK\(R7a\)/.test(wide), 'geniş stop onayı yok');
  must(/miktar [0-9]/.test(wide), 'miktar hesaplanmadı');
  return 'dar→WARN · geniş→OK';
});
check('R8 A+ kapı: gate.js GO/BLOCK', () => {
  const tmp = path.join(T, 'risk-aplus.json');
  const mk = (args) => { try { return { out: execFileSync(process.execPath, [path.join(BIN, 'gate.js')].concat(args), { encoding: 'utf8', env: Object.assign({}, process.env, { RISK_FILE: tmp }) }) }; } catch (e) { return { out: (e.stdout || '') + (e.stderr || '') }; } };
  fs.writeFileSync(tmp, JSON.stringify({ v: 1, equity: 6.76, day: now().slice(0, 10), tradesToday: 0, consecutiveLosses: 0, pauseUntil: null, history: [] }));
  const base = ['--side=short', '--entry=10.360', '--stop=10.500', '--trend=down', '--atr=0.115', '--wick=10.447'];
  const good = mk(base.concat(['--tp=9.950'])), bad = mk(base.concat(['--tp=10.140']));
  must(/SONUÇ: GO/.test(good.out), 'uygun kurulum GO vermedi: ' + good.out.split('\n').slice(-2).join(' '));
  must(/SONUÇ: BLOCK/.test(bad.out), 'kötü R/R BLOCK vermedi');
  return 'GO + BLOCK doğru';
});
check('disk boş alan > 1 GB', () => { const s = fs.statfsSync('/sdcard'); const free = s.bavail * s.bsize; must(free > 1e9, 'az yer: ' + (free / 1e9).toFixed(2) + 'GB'); return (free / 1e9).toFixed(0) + ' GB'; });

try { fs.rmSync(T, { recursive: true, force: true }); } catch {}
const ok = results.every(r => r.ok), pass = results.filter(r => r.ok).length;
console.log((ok ? '✅' : '❌') + ` ${pass}/${results.length} geçti · ${now()}`);
for (const r of results) console.log(`${r.ok ? ' ok ' : 'HATA'}  ${r.name}${r.detail ? '  — ' + r.detail : ''}`);
fs.mkdirSync(H, { recursive: true });
fs.appendFileSync(HIST, JSON.stringify({ ts: now(), ok, pass, total: results.length, results }) + '\n');
process.exit(ok ? 0 : 1);
