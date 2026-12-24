#!/usr/bin/env node
'use strict';
// R7 — "Stop yerini yapı belirler, miktarı risk belirler" hesapçısı.
//   size.js --side=short --entry=10.36 --stop=10.50 [--equity=6.76] [--wick=10.447] [--atr=0.12] [--step=0.01] [--lev=10] [--riskpct=5]
const fs = require('fs'), path = require('path'), os = require('os');
const FILE = process.env.RISK_FILE || path.join(os.homedir(), 'state', 'risk.json');
const raw = process.argv.slice(2).map(a => a.replace(/^--([^=]+)=/, '--$1 ')).join(' ').split(/\s+/).filter(Boolean);
const get = k => { const i = raw.indexOf('--' + k); return i >= 0 ? raw[i + 1] : null; };
const num = (k, d) => { const v = parseFloat(String(get(k) ?? '').replace(',', '.')); return isNaN(v) ? d : v; };
const state = (() => { try { return JSON.parse(fs.readFileSync(FILE, 'utf8')); } catch { return {}; } })();
const side = String(get('side') || '').toLowerCase();
const entry = num('entry'), stop = num('stop'), wick = num('wick'), atr = num('atr');
const equity = num('equity', state.equity || 0);
const riskPct = num('riskpct', 5), lev = num('lev', 10), step = num('step', 0.01);
if (!['long', 'short'].includes(side) || !entry || !stop) {
  console.error('kullanım: size.js --side=long|short --entry=<fiyat> --stop=<fiyat> [--wick=<son fitil>] [--atr=<1h ATR>] [--equity=<USDT>]');
  process.exit(2);
}
const dir = side === 'short' ? 1 : -1;
if (dir * (stop - entry) <= 0) { console.error(`HATA: ${side} için stop ${side === 'short' ? 'girişin üstünde' : 'girişin altında'} olmalı`); process.exit(2); }
const stopPct = Math.abs(stop - entry) / entry * 100;
const budget = equity * riskPct / 100;
const rawNotional = budget / (stopPct / 100);
const capNotional = equity * lev * 0.95;            // marj tavanı: notional > bakiye×kaldıraç olamaz
const capped = rawNotional > capNotional;
const notional = Math.min(rawNotional, capNotional);
const qty = Math.floor((notional / entry) / step) * step;
const realNotional = qty * entry;
const realRisk = realNotional * stopPct / 100;
const margin = realNotional / lev;
const f = n => (Math.round(n * 100) / 100).toFixed(2);
const stopUsd = stopPct / 100 * entry;
const L = [];
L.push(`R7 hesap · ${side.toUpperCase()} · giriş ${entry} · stop ${stop} → mesafe %${f(stopPct)} (${f(stopUsd)} USDT)`);
L.push(`bakiye ${f(equity)} USDT · risk bütçesi %${riskPct} = ${f(budget)} USDT · kaldıraç ${lev}x`);
L.push(`miktar ${Math.round(qty * 1e8) / 1e8} · notional ${f(realNotional)} USDT · marj ${f(margin)} USDT · gerçek risk ${f(realRisk)} USDT`);
if (atr) L.push(stopUsd >= atr * 1.2
  ? `OK(R7b): stop mesafesi 1h ATR ×1,2 üstünde (${f(stopUsd)} ≥ ${f(atr * 1.2)})`
  : `WARN(R7b): stop mesafesi 1h ATR ×1,2 ALTINDA (${f(stopUsd)} < ${f(atr * 1.2)}) → fitille süpürülme riski`);
if (wick) {
  const need = wick * (side === 'short' ? 1.002 : 0.998);
  const ok = side === 'short' ? stop >= need : stop <= need;
  L.push(ok ? `OK(R7a): stop son fitilin (${wick}) ötesinde` : `WARN(R7a): stop son fitilin (${wick}) İÇİNDE — en az ${f(need)} olmalı`);
}
if (capped) L.push(`NOT: stop dar olduğu için risk bütçesi marj tavanını aşıyor → notional ${f(capNotional)} USDT'de kesildi (marj ${lev}x). Gerçek risk ${f(realRisk)} USDT.`);
if (margin > equity * 0.6) L.push('WARN: marj bakiyenin %60 üstünde — tek işlemde tüm hesap riske giriyor.');
if (realNotional < 5) L.push('BLOCK: notional < 5 USDT (Binance asgari emir) — işlem açılamaz.');
if (qty <= 0) L.push('BLOCK: hesaplanan miktar 0 — stop fazla geniş.');
console.log(L.join('\n'));
process.exit(qty <= 0 || realNotional < 5 ? 1 : 0);
