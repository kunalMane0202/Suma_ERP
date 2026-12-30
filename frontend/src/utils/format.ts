export const APP_TIME_ZONE = 'Asia/Kolkata';

export function duration(seconds: number | null | undefined): string {
  if (seconds == null || Number.isNaN(seconds)) return '—';
  const s = Math.max(0, Math.round(seconds));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  if (h > 0) return `${h}h ${String(m).padStart(2, '0')}m`;
  if (m > 0) return `${m}m ${String(s % 60).padStart(2, '0')}s`;
  return `${s}s`;
}

export function clock(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const r = s % 60;
  return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:${String(r).padStart(2, '0')}`;
}

export function formatTimestamp(iso: string | null | undefined, timeZone: string, options: Intl.DateTimeFormatOptions, locale?: string): string {
  if (!iso) return '—';
  const instant = new Date(iso);
  if (Number.isNaN(instant.getTime())) return '—';

  // Java can return fixed-offset zone IDs that browsers cannot pass to Intl.
  const offset = /^(?:UTC|GMT|UT)?([+-])([01]\d):([0-5]\d)(?::([0-5]\d))?$/.exec(timeZone);
  if (offset) {
    const [, sign, hours, minutes, seconds = '0'] = offset;
    const offsetSeconds = Number(hours) * 3600 + Number(minutes) * 60 + Number(seconds);
    if (offsetSeconds <= 18 * 3600) {
      const shifted = new Date(instant.getTime() + (sign === '-' ? -1 : 1) * offsetSeconds * 1000);
      return new Intl.DateTimeFormat(locale, { ...options, timeZone: 'UTC' }).format(shifted);
    }
  }

  let formatter: Intl.DateTimeFormat;
  try {
    formatter = new Intl.DateTimeFormat(locale, { ...options, timeZone });
  } catch (error) {
    if (!(error instanceof RangeError)) throw error;
    formatter = new Intl.DateTimeFormat(locale, { ...options, timeZone: APP_TIME_ZONE });
  }
  return formatter.format(instant);
}

export function time(iso: string | null | undefined, tz = APP_TIME_ZONE): string {
  return formatTimestamp(iso, tz, { hour: '2-digit', minute: '2-digit' });
}

export function dateTime(iso: string | null | undefined, tz = APP_TIME_ZONE): string {
  return formatTimestamp(iso, tz, { dateStyle: 'medium', timeStyle: 'short' });
}

export function date(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = iso.length === 10 ? new Date(iso + 'T00:00:00Z') : new Date(iso);
  return new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeZone: APP_TIME_ZONE }).format(d);
}

export function relative(iso: string | null | undefined): string {
  if (!iso) return '—';
  const diff = (Date.now() - new Date(iso).getTime()) / 1000;
  const abs = Math.abs(diff);
  const rtf = new Intl.RelativeTimeFormat(undefined, { numeric: 'auto' });
  if (abs < 60) return rtf.format(-Math.round(diff), 'second');
  if (abs < 3600) return rtf.format(-Math.round(diff / 60), 'minute');
  if (abs < 86400) return rtf.format(-Math.round(diff / 3600), 'hour');
  return rtf.format(-Math.round(diff / 86400), 'day');
}

export function isoDate(d: Date): string {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: APP_TIME_ZONE,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(d);
  const part = (type: string) => parts.find((value) => value.type === type)?.value ?? '';
  return `${part('year')}-${part('month')}-${part('day')}`;
}

export function titleCase(code: string | null | undefined): string {
  if (!code) return '';
  return code.toLowerCase().split('_').map((w, i) => (i === 0 ? w.charAt(0).toUpperCase() + w.slice(1) : w)).join(' ');
}

export function initials(name: string): string {
  return name.split(/\s+/).filter(Boolean).slice(0, 2).map((p) => p[0]?.toUpperCase()).join('');
}
