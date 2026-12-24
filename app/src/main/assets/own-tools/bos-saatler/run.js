const DAY_MS = 86400000;
const minutesOf = (text) => {
  const m = /^(\d{1,2}):(\d{2})$/.exec(text);
  if (!m || Number(m[1]) > 24 || Number(m[2]) > 59) throw new Error(`${text} is not a time like 09:00`);
  return Number(m[1]) * 60 + Number(m[2]);
};
const clock = (n) => `${String(Math.floor(n / 60)).padStart(2, "0")}:${String(n % 60).padStart(2, "0")}`;
const dayAfter = (day, n) => new Date(Date.parse(`${day}T00:00:00Z`) + n * DAY_MS).toISOString().slice(0, 10);

// "- 24 Ara 10:00–11:00: Title @ place [event 7]" or "- 24 Ara (tüm gün): Title [event 8]"
const LINE = /^- (\d{1,2}) \S+ (?:(\d{2}:\d{2})[–-](\d{2}:\d{2})|\(tüm gün\)): (.*?)(?: \[event (\d+)\])?$/;

async function eventsOf(day, phone) {
  const text = await phone.read("calendar_events", { from: day, to: day });
  const lines = text.split("\n").filter((l) => l.startsWith("- "));
  if (lines.length >= 50) throw new Error(`${day} has too many events to be sure`);
  return lines.map((line) => {
    const m = LINE.exec(line.trim());
    if (!m) throw new Error("the calendar answered in a form this tool does not know");
    return { date: Number(m[1]), from: m[2], to: m[3], title: m[4], id: m[5] };
  });
}

async function run(input, phone) {
  const first = minutesOf(input.earliest || "09:00");
  const last = minutesOf(input.latest || "18:00");
  const days = Math.round((Date.parse(input.to) - Date.parse(input.from)) / DAY_MS) + 1;
  if (days < 1 || days > 15) throw new Error("the days must be in order and at most two weeks apart");
  if (first >= last) throw new Error("the day has to start before it ends");
  if (!(input.minutes >= 5)) throw new Error("minutes must be at least 5");

  const now = new Date();
  const today = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(now.getDate()).padStart(2, "0")}`;
  const free = [];
  const busy = [];
  const allDay = [];
  let events = await eventsOf(input.from, phone);
  for (let i = 0; i < days; i++) {
    const day = dayAfter(input.from, i);
    // The next day is read too: an event that is still there tomorrow runs through midnight.
    const next = await eventsOf(dayAfter(day, 1), phone);
    const date = Number(day.slice(8));
    const taken = [];
    for (const e of events) {
      if (!e.from) {
        allDay.push({ day, title: e.title });
        continue;
      }
      const goesOn = e.id !== undefined && next.some((n) => n.from && n.id === e.id && n.date === e.date);
      const from = e.date === date ? minutesOf(e.from) : 0;
      const to = goesOn || e.to === "00:00" ? 1440 : minutesOf(e.to);
      taken.push([from, Math.max(from, to)]);
      busy.push({ day, from: clock(from), to: clock(Math.max(from, to)) });
    }
    taken.sort((a, b) => a[0] - b[0]);
    let at = day === today ? Math.max(first, now.getHours() * 60 + now.getMinutes()) : first;
    for (const [from, to] of [...taken, [last, last]]) {
      const end = Math.min(from, last);
      if (day >= today && end - at >= input.minutes) free.push({ day, from: clock(at), to: clock(end), minutes: end - at });
      at = Math.max(at, to);
    }
    events = next;
  }
  return { free, busy, allDay };
}
