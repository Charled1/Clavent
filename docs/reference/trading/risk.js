#!/usr/bin/env node
'use strict';
// R5/R6 denetçisi — kripto işlem disiplinini dosyaya bağlar (hafızaya değil).
//   risk.js show
//   risk.js record --result=loss|win --pnl=-0.98 --symbol=LINKUSDT [--at="2026-11-10 16:30"] [--equity=7.09]
//   risk.js check [--risk=0.35] [--equity=7.09]        → GO (0) / BLOCK (1)
//   risk.js reset --resume | --newday | --equity=7.20
// Durum: ~/state/risk.json (test için RISK_FILE ile değiştirilebilir)
const fs = require('fs'), path = require('path'), os = require('os');
const FILE = process.env.RISK_FILE || path.join(os.homedir(), 'state', 'risk.json');
const MAX_TRADES_DAY = 1, MAX_CONSEC = 2, PAUSE_H = 24, MAX_RISK_PCT = 5;
const pad = n => String(n).padStart(2, '0');
const fmt = ms => { const d = new Date(ms + 3 * 3600e3); return `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())} ${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}`; };
const parse = s => {
  if (!s) return Date.now();
  const m = /^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})$/.exec(String(s).trim());
  if (!m) throw new Error('tarih biçimi "YYYY-MM-DD HH:MM" olmalı');
  return Date.UTC(+m[1], +m[2] - 1, +m[3], +m[4], +m[5]) - 3 * 3600e3;
};
const todayStr = () => fmt(Date.now()).slice(0, 10);
const def = () => ({ v: 1, equity: null, day: todayStr(), tradesToday: 0, consecutiveLosses: 0, pauseUntil: null, updated: fmt(Date.now()), history: [] });
const load = () => { try { return Object.assign(def(), JSON.parse(fs.readFileSync(FILE, 'utf8'))); } catch { return def(); } };
const save = s => { fs.mkdirSync(path.dirname(FILE), { recursive: true }); s.updated = fmt(Date.now()); fs.writeFileSync(FILE, JSON.stringify(s, null, 1)); };
const args = process.argv.slice(2), cmd = args[0];
const opt = k => {
  const eq = args.find(a => a.startsWith('--' + k + '='));
  if (eq) return eq.slice(k.length + 3);
  const i = args.indexOf('--' + k);
  return i >= 0 ? args[i + 1] : null;
};
const flag = k => args.includes('--' + k);

if (cmd === 'show') {
  const s = load(), paused = s.pauseUntil && Date.now() < s.pauseUntil;
  const eq = s.equity, maxRisk = eq ? +(eq * MAX_RISK_PCT / 100).toFixed(3) : null;
  console.log(`durum      ${paused ? 'PAUSE (R5)' : 'aktif'}`);
  console.log(`bakiye     ${eq ? eq + ' USDT' : 'bilinmiyor'}   maks risk (R6) ${maxRisk ? maxRisk + ' USDT (%' + MAX_RISK_PCT + ')' : '-'}`);
  console.log(`bugün      ${s.day} · işlem ${s.tradesToday}/${MAX_TRADES_DAY}`);
  console.log(`seri       ${s.consecutiveLosses} ardışık zarar (limit ${MAX_CONSEC})` + (s.pauseUntil ? ` · ara bitişi ${fmt(s.pauseUntil)}` : ''));
  if (s.history.length) {
    console.log('son işlemler');
    for (const h of s.history.slice(-5).reverse()) console.log(`  ${h.at}  ${h.symbol.padEnd(9)} ${h.result.padEnd(4)} ${h.pnl >= 0 ? '+' : ''}${h.pnl} USDT`);
  }
  process.exit(0);
} else if (cmd === 'record') {
  const s = load();
  const at = parse(opt('at')) , atStr = fmt(at);
  const day = atStr.slice(0, 10);
  if (s.day !== day) { s.day = day; s.tradesToday = 0; }
  const pnl = Number(opt('pnl') ?? 0);
  const result = opt('result') || (pnl < 0 ? 'loss' : 'win');
  if (!['loss', 'win'].includes(result)) { console.log('--result=loss|win olmalı'); process.exit(3); }
  s.tradesToday += 1;
  if (result === 'loss') {
    s.consecutiveLosses += 1;
    if (s.consecutiveLosses >= MAX_CONSEC) s.pauseUntil = at + PAUSE_H * 3600e3;
  } else { s.consecutiveLosses = 0; s.pauseUntil = null; }
  if (opt('equity') != null) s.equity = Number(opt('equity'));
  s.history.push({ at: atStr, symbol: opt('symbol') || '?', result, pnl });
  if (s.history.length > 50) s.history = s.history.slice(-50);
  save(s);
  console.log(`kayıt: ${atStr} ${opt('symbol') || '?'} ${result} ${pnl} USDT · seri ${s.consecutiveLosses} · gün ${s.tradesToday}/${MAX_TRADES_DAY}` + (s.pauseUntil ? ` · PAUSE ${fmt(s.pauseUntil)}'e kadar` : ''));
  process.exit(0);
} else if (cmd === 'check') {
  const s = load();
  const eq = Number(opt('equity') ?? s.equity);
  const reasons = [];
  if (s.pauseUntil && Date.now() < s.pauseUntil) reasons.push(`R5: ${s.consecutiveLosses} ardışık zarar → ${fmt(s.pauseUntil)}'e kadar yeni işlem yok`);
  if (s.day === todayStr() && s.tradesToday >= MAX_TRADES_DAY) reasons.push(`günlük limit: bugün ${s.tradesToday}/${MAX_TRADES_DAY} işlem`);
  if (!eq) reasons.push('bakiye bilinmiyor (--equity veya risk.js reset --equity=)');
  const maxRisk = eq ? +(eq * MAX_RISK_PCT / 100).toFixed(3) : null;
  const risk = Number(opt('risk') ?? (maxRisk || 0));
  if (eq && risk > maxRisk + 1e-9) reasons.push(`R6: işlem riski ${risk} USDT > ${maxRisk} USDT (bakiyenin %${MAX_RISK_PCT}'i)`);
  if (reasons.length) { console.log('BLOCK'); for (const r of reasons) console.log('  - ' + r); process.exit(1); }
  console.log(`GO — risk ${risk} USDT (bakiye ${eq}, %${(risk / eq * 100).toFixed(1)}) · bugün ${s.tradesToday}/${MAX_TRADES_DAY} · seri ${s.consecutiveLosses}`);
  process.exit(0);
} else if (cmd === 'reset') {
  const s = load();
  if (flag('resume')) { s.pauseUntil = null; s.consecutiveLosses = 0; }
  if (flag('newday')) { s.day = todayStr(); s.tradesToday = 0; }
  if (opt('equity') != null) s.equity = Number(opt('equity'));
  save(s);
  console.log(`güncellendi: seri ${s.consecutiveLosses} · bugün ${s.tradesToday}/${MAX_TRADES_DAY} · bakiye ${s.equity ?? '-'}` + (s.pauseUntil ? ` · PAUSE ${fmt(s.pauseUntil)}` : ''));
  process.exit(0);
}
console.log('risk.js show | record --result=loss|win --pnl=-0.98 --symbol=X [--at="YYYY-MM-DD HH:MM"] [--equity=] | check [--risk=] | reset --resume|--newday|--equity=');
process.exit(2);
