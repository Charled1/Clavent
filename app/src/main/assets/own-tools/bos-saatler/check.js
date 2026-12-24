// Walks every offered minute and makes sure nothing in the calendar stands on it.
function check(input, output) {
  const min = (t) => Number(t.slice(0, 2)) * 60 + Number(t.slice(3));
  const first = min((input.earliest || "09:00").padStart(5, "0"));
  const last = min((input.latest || "18:00").padStart(5, "0"));
  for (const slot of output.free) {
    const from = min(slot.from);
    const to = min(slot.to);
    if (slot.day < input.from || slot.day > input.to) return `${slot.day} was not asked for`;
    if (to - from < input.minutes || from < first || to > last) return `${slot.day} ${slot.from} does not fit what was asked`;
    for (const b of output.busy) {
      if (b.day !== slot.day) continue;
      for (let m = min(b.from); m < min(b.to); m++) if (m >= from && m < to) return `${slot.day} ${slot.from} is not free`;
    }
  }
  return true;
}
