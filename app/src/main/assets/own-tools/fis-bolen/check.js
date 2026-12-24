// Proves the split from the other end: the shares alone must rebuild the receipt.
function check(input, output) {
  const cents = (n) => Math.round(n * 100);
  const sum = output.shares.reduce((all, s) => all + cents(s.amount), 0);
  if (sum !== cents(input.total)) return `the shares make ${(sum / 100).toFixed(2)}, the receipt says ${Number(input.total).toFixed(2)}`;
  if (output.shares.length !== input.people.length) return "somebody is missing from the split";
  // Nobody pays less than what only they had (discounts aside).
  const discount = input.items.some((i) => Number(i.price) < 0);
  for (const share of output.shares) {
    const alone = input.items
      .filter((i) => i.for && i.for.length === 1 && String(i.for[0]).trim() === share.who)
      .reduce((all, i) => all + cents(Number(i.price)), 0);
    if (!discount && cents(share.amount) < alone) return `${share.who} would pay less than what only they had`;
  }
  return true;
}
