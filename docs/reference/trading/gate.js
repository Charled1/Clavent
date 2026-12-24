#!/usr/bin/env node
'use strict';
// R8 "A+ kurulum kapısı" — emirden önce çalıştırılan TEK kapı. risk.js + size.js + R/R + trend tek yerde.
//   gate.js --side=short --entry=10.36 --stop=10.50 --tp=10.06 --atr=0.115 --atr3d=0.42 --wick=10.447 --trend=down
// Çıkış: 0 = GO (emir açılabilir) · 1 = BLOCK (gerekçeler yazılır)
const fs = require('fs'), path = require('path'), os = require('os');
const FILE = process.env.RISK_FILE || path.join(os.homedir(), 'state', 'risk.json');
const raw = process.argv.slice(2).map(a => a.replace(/^--([^=]+)=/, '--$1 ')).join(' ').split(/\s+/).filter(Boolean);
const get = k => { const i = raw.indexOf('--' + k); return i >= 0 ? raw[i + 1] : null; };
const num = (k, d) => { const v = parseFloat(String(get(k) ?? '').replace(',', '.')); return isNaN(v) ? d : v; };
const st = (() => { try { return JSON.parse(fs.readFileSync(FILE, 'utf8')); } catch { return {}; } })();

const MAX_TRADES_DAY = 1;      // A+ modu: günde tek işlem
const MIN_RR = 2.5;            // net R/R tabanı
const RISK_PCT = 5, LEV = 10, FEE_RT = 0.001; // taker 0.05% x2
(async () => {
const side = String(get('side') || '').toLowerCase();
const entry = num('entry'), stop = num('stop'), tp = num('tp');
const atr = num('atr'), atr3d = num('atr3d'), wick = num('wick');
const trend = String(get('trend') || '').toLowerCase();
const equity = num('equity', st.equity || 0);
const stopPct = Math.abs(stop - entry) / entry * 100;
const budget = equity * RISK_PCT / 100;
const notional = Math.min(budget / (stopPct / 100), equity * LEV * 0.95);
const qty = Math.floor((notional / entry) / 0.01) * 0.01;
const realNotional = qty * entry;
const fees = realNotional * FEE_RT;
const grossRisk = realNotional * stopPct / 100;
const grossReward = qty * Math.abs(entry - tp);
const netRR = (grossReward - fees) / (grossRisk + fees);
const f = n => (Math.round(n * 100) / 100).toFixed(2);
const bad = [], ok = [];

if (!['long', 'short'].includes(side) || !entry || !stop || !tp) { console.error('kullanım: gate.js --side=long|short --entry=.. --stop=.. --tp=.. [--trend=up|down] [--atr=..] [--atr3d=..] [--wick=..] [--equity=..]'); process.exit(2); }
if (side === 'short' ? (stop <= entry || tp >= entry) : (stop >= entry || tp <= entry)) bad.push('seviye yönü hatalı (short: stop>giriş>tp · long: stop<giriş<tp)');

// R5 / günlük sayaç / bakiye
if (st.pauseUntil && Date.now() < st.pauseUntil) bad.push('R5: 24 saat ara aktif (' + new Date(st.pauseUntil + 3e6).toISOString().slice(0, 16).replace('T', ' ') + ')');
// günlük sayaç yalnızca BUGÜN yazıldıysa geçerli (risk.json günü eskiyse sıfır sayılır)
const today = new Date(Date.now() + 3 * 3600e3).toISOString().slice(0, 10);
const tradesToday = st.day === today ? (st.tradesToday || 0) : 0;
if (tradesToday >= MAX_TRADES_DAY) bad.push(`R8: bugün işlem ${tradesToday}/${MAX_TRADES_DAY} dolu — yeni pozisyon yok`);
if (!equity) bad.push('bakiye bilinmiyor → ekrandan oku');

// R1 BTC ayagi: BTC 24s negatifse long yasak (veri yoksa emir yok)
let btc = num('btc', null);
if (btc === null) { try { const r = await fetch('https://fapi.binance.com/fapi/v1/ticker/24hr?symbol=BTCUSDT', { signal: AbortSignal.timeout(5000) }); btc = parseFloat((await r.json()).priceChangePercent); } catch { btc = null; } }
if (btc === null) bad.push('R1: BTC 24s verisi alinamadi (--btc=<%> ile ver)');
else if (side === 'long' && btc < 0) bad.push(`R1: BTC 24s %${f(btc)} negatif — long yasak`);
else ok.push(`R1: BTC 24s %${f(btc)} · ${side} icin engel yok`);

// R8 trend filtresi
const want = side === 'short' ? 'down' : 'up';
if (trend && trend !== want) bad.push(`R8: 4h trend "${trend}" iken ${side} yönü ters`);
if (!trend) bad.push('R8: --trend (4h EMA20 yönü) verilmeli');
else ok.push(`R8: 4h trend ${trend} · ${side} uyumlu`);

// R7a fitil
if (wick) {
  const need = wick * (side === 'short' ? 1.002 : 0.998);
  (side === 'short' ? stop >= need : stop <= need) ? ok.push(`R7a: stop fitil (${wick}) ötesinde`) : bad.push(`R7a: stop fitilin içinde — en az ${f(need)}`);
} else bad.push('R7a: --wick (son 12×1h en yüksek fitil) verilmeli');

// R7b ATR
if (atr) {
  const d = stopPct / 100 * entry;
  d >= atr * 1.2 ? ok.push(`R7b: stop ${f(d)} ≥ 1h ATR×1,2 (${f(atr * 1.2)})`) : bad.push(`R7b: stop ${f(d)} < 1h ATR×1,2 (${f(atr * 1.2)}) — fitil riski`);
} else bad.push('R7b: --atr (1h ATR) verilmeli');

// R4 TP mesafesi
if (atr3d) {
  const d = Math.abs(tp - entry);
  d <= atr3d * 1.5 ? ok.push(`R4: TP mesafesi ${f(d)} ≤ 3g ATR×1,5 (${f(atr3d * 1.5)})`) : bad.push(`R4: TP ${f(d)} > 3g ATR×1,5 (${f(atr3d * 1.5)})`);
}

// R8 R/R
netRR >= MIN_RR ? ok.push(`R8: net R/R ${f(netRR)} ≥ ${MIN_RR}`) : bad.push(`R8: net R/R ${f(netRR)} < ${MIN_RR} (komisyon ${f(fees)} USDT düşülmüş)`);

// R6 risk + asgari emir
grossRisk <= budget * 1.001 ? ok.push(`R6: risk ${f(grossRisk)} ≤ ${f(budget)} USDT`) : bad.push(`R6: risk ${f(grossRisk)} > ${f(budget)} USDT`);
if (realNotional < 5) bad.push(`BLOCK: notional ${f(realNotional)} < 5 USDT (asgari emir)`);

console.log(`A+ kapı · ${side.toUpperCase()} giriş ${entry} · stop ${stop} (%${f(stopPct)}) · TP ${tp}`);
console.log(`miktar ${Math.round(qty * 1e4) / 1e4} LINK · notional ${f(realNotional)} · marj ${f(realNotional / LEV)} · risk ${f(grossRisk)} · ödül ${f(grossReward)} · net R/R ${f(netRR)}`);
ok.forEach(s => console.log(' ok  ' + s));
bad.forEach(s => console.log(' BLOCK  ' + s));
console.log(bad.length ? `\nSONUÇ: BLOCK (${bad.length} neden) — emir açılmaz` : '\nSONUÇ: GO — emir açılabilir');
process.exit(bad.length ? 1 : 0);
})();
