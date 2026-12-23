export type Lang = 'en' | 'tr';

const locale = (lang: Lang) => (lang === 'tr' ? 'tr-TR' : 'en-GB');

export function number(lang: Lang, value: number, digits = 0): string {
  return new Intl.NumberFormat(locale(lang), { maximumFractionDigits: digits, minimumFractionDigits: digits }).format(value);
}

/** Three significant figures are all a measurement on a laptop supports. */
export function ms(lang: Lang, value: number): string {
  const unit = lang === 'tr' ? { s: 'sn', ms: 'ms' } : { s: 's', ms: 'ms' };
  if (value >= 1000) return `${number(lang, value / 1000, 2)} ${unit.s}`;
  const digits = value >= 100 ? 0 : value >= 10 ? 1 : value >= 0.0995 ? 2 : 3;
  return `${number(lang, value, digits)} ${unit.ms}`;
}

/** Compact row counts for edges: 14, 1.2 k, 3 M. */
export function compact(lang: Lang, value: number): string {
  // en-GB abbreviates a million as "m", which next to timings reads as minutes or metres.
  const text = new Intl.NumberFormat(lang === 'tr' ? 'tr-TR' : 'en-US', { notation: 'compact', maximumFractionDigits: 1 }).format(Math.round(value));
  // The Turkish short form of "thousand" is "B", which reads as "billion" next to PostgreSQL's numbers.
  return lang === 'tr' ? text.replace(/B$/, 'bin') : text;
}

export function bytes(lang: Lang, value: number): string {
  if (value >= 1024 * 1024) return `${number(lang, value / 1024 / 1024, value < 10 * 1024 * 1024 ? 1 : 0)} MB`;
  return `${number(lang, value / 1024)} kB`;
}

export function percent(lang: Lang, share: number): string {
  const value = share * 100;
  const tiny = value > 0 && value < 1;
  const text = number(lang, tiny ? 1 : value);
  return (tiny ? '<' : '') + (lang === 'tr' ? `%${text}` : `${text}%`);
}

/** "1,800×" style factor; small factors keep one decimal. */
export function times(lang: Lang, factor: number): string {
  return `${number(lang, factor, factor < 10 ? 1 : 0)}${lang === 'tr' ? ' kat' : '×'}`;
}

export function date(lang: Lang, iso: string): string {
  return new Intl.DateTimeFormat(locale(lang), { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(iso));
}
