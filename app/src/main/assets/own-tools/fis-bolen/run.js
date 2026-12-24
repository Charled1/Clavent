// Every amount is counted in kuruş, so no share is lost to rounding.
const cents = (value, what) => {
  const n = Math.round(Number(value) * 100);
  if (!Number.isFinite(n)) throw new Error(`${what} is not an amount`);
  return n;
};
const lira = (n) => (n / 100).toFixed(2);

// Splits an amount evenly; the leftover kuruş go to the first ones, one each.
const evenly = (amount, count) => {
  const base = Math.trunc(amount / count);
  const rest = amount - base * count;
  return Array.from({ length: count }, (_, i) => base + (i < Math.abs(rest) ? Math.sign(rest) : 0));
};

async function run(input, phone) {
  const people = input.people.map((p) => String(p).trim());
  if (people.length < 2 || new Set(people).size !== people.length || people.includes("")) {
    throw new Error("people must be at least two different names");
  }
  const total = cents(input.total, "total");
  const shares = new Map(people.map((p) => [p, 0]));
  let sum = 0;
  let shared = 0;
  for (const item of input.items) {
    const price = cents(item.price, item.name);
    sum += price;
    const eaters = item.for && item.for.length ? item.for.map((p) => String(p).trim()) : null;
    if (!eaters) {
      shared += price;
      continue;
    }
    const stranger = eaters.find((p) => !shares.has(p));
    if (stranger) throw new Error(`${stranger} is on "${item.name}" but not among the people`);
    evenly(price, eaters.length).forEach((part, i) => shares.set(eaters[i], shares.get(eaters[i]) + part));
  }
  // The lines must make the receipt before anybody is told a number.
  if (sum !== total) throw new Error(`the lines add up to ${lira(sum)}, the receipt says ${lira(total)}; read it again`);
  evenly(shared, people.length).forEach((part, i) => shares.set(people[i], shares.get(people[i]) + part));

  const me = input.me ? input.me.trim() : "";
  if (me && !shares.has(me)) throw new Error(`${me} is not among the people`);
  const mine = me ? shares.get(me) : 0;
  if (mine > 0) {
    const record = { amount: mine / 100, kind: "değişken", category: input.category || "Yemek", note: "Fiş payı", source: "receipt" };
    if (input.day) record.date = input.day;
    phone.write("budget_add", record);
  }
  return {
    total: total / 100,
    shares: people.map((p) => ({ who: p, amount: shares.get(p) / 100 })),
    written: mine > 0 ? mine / 100 : 0,
  };
}
