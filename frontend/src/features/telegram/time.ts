const zone = 'Asia/Kolkata';
const inputFormat = new Intl.DateTimeFormat('en-CA', { timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });

export function indiaInput(instant: string): string {
  const date = new Date(instant);
  if (!Number.isFinite(date.getTime())) throw new Error('Choose a valid date and time in India');
  const parts = Object.fromEntries(inputFormat.formatToParts(date).map(part => [part.type, part.value]));
  return `${parts.year}-${parts.month}-${parts.day}T${parts.hour}:${parts.minute}`;
}

export function scheduleInstant(local: string): string {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(local)) throw new Error('Choose a valid date and time in India');
  const value = new Date(`${local}:00+05:30`);
  if (!Number.isFinite(value.getTime()) || indiaInput(value.toISOString()) !== local) throw new Error('Choose a valid date and time in India');
  return value.toISOString();
}

export const indiaText = (instant: string) => new Intl.DateTimeFormat('en-IN', { timeZone: zone, day: 'numeric', month: 'short', year: 'numeric', hour: 'numeric', minute: '2-digit' }).format(new Date(instant));
