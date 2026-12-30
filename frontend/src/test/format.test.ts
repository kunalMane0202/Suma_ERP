import { APP_TIME_ZONE, clock, date, dateTime, duration, isoDate, time, titleCase } from '@/utils/format';

describe('format helpers', () => {
  it('formats durations', () => {
    expect(duration(0)).toBe('0s');
    expect(duration(65)).toBe('1m 05s');
    expect(duration(3725)).toBe('1h 02m');
    expect(duration(null)).toBe('—');
  });
  it('formats running clocks', () => {
    expect(clock(3725)).toBe('01:02:05');
    expect(clock(-5)).toBe('00:00:00');
  });
  it('turns codes into sentence case', () => {
    expect(titleCase('MISSING_LOGOUT')).toBe('Missing logout');
    expect(titleCase(undefined)).toBe('');
  });
  it('formats application timestamps in IST while preserving explicit timezones', () => {
    const instant = '2026-01-01T22:00:00.000Z';

    expect(time(instant)).toBe(time(instant, APP_TIME_ZONE));
    expect(time(instant)).not.toBe(time(instant, 'UTC'));
    expect(dateTime(instant)).toBe(dateTime(instant, APP_TIME_ZONE));
    expect(dateTime(instant)).not.toBe(dateTime(instant, 'UTC'));
  });
  it('formats fixed-offset attendance zones across date boundaries', () => {
    const instant = '2026-01-01T22:00:00.000Z';
    expect(time(instant, 'UTC+05:30')).toBe(time('2026-01-02T03:30:00.000Z', 'UTC'));
    expect(dateTime(instant, 'UTC+05:30')).toBe(dateTime('2026-01-02T03:30:00.000Z', 'UTC'));
    expect(dateTime('2026-01-02T00:30:00.000Z', 'GMT-03:30')).toBe(
      dateTime('2026-01-01T21:00:00.000Z', 'UTC'),
    );
  });
  it('falls back to the application zone for an unrecognized zone', () => {
    const instant = '2026-01-01T22:00:00.000Z';
    expect(time(instant, 'Unknown/Zone')).toBe(time(instant));
    expect(dateTime(instant, 'Unknown/Zone')).toBe(dateTime(instant));
  });
  it('keeps date-only values stable and derives date filters in IST', () => {
    expect(date('2026-01-01')).toBe(
      new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeZone: APP_TIME_ZONE }).format(new Date('2026-01-01T00:00:00Z')),
    );
    expect(isoDate(new Date('2026-01-01T20:00:00.000Z'))).toBe('2026-01-02');
  });
});
