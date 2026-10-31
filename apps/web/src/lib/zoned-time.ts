/**
 * DATETIME custom field values (D-007, FR-170): the API holds an instant in UTC (`…Z`); the user reads and types the
 * wall-clock time of their account's time zone in a `datetime-local` input (`YYYY-MM-DDTHH:mm`). Only `Intl` is used —
 * no time zone data of our own.
 */

interface WallClock {
  year: number;
  month: number;
  day: number;
  hour: number;
  minute: number;
  second: number;
}

const LOCAL_INPUT = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?$/;

/**
 * Numeric parts in the given zone. `hourCycle: 'h23'` keeps midnight at 00 (`hour12: false` alone may say 24). An
 * unknown zone falls back to the browser's, like the other date formatting (`lib/format.ts`).
 */
function partsFormat(timeZone: string | undefined): Intl.DateTimeFormat {
  const options: Intl.DateTimeFormatOptions = {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  };
  try {
    return new Intl.DateTimeFormat('en-US', options);
  } catch {
    return new Intl.DateTimeFormat('en-US', { ...options, timeZone: undefined });
  }
}

function wallClock(instant: number, format: Intl.DateTimeFormat): WallClock {
  const parts = Object.fromEntries(format.formatToParts(new Date(instant)).map((part) => [part.type, part.value]));
  const number = (type: string) => Number(parts[type] ?? '0');
  return {
    year: number('year'),
    month: number('month'),
    day: number('day'),
    hour: number('hour'),
    minute: number('minute'),
    second: number('second'),
  };
}

function asUtc(clock: WallClock): number {
  return Date.UTC(clock.year, clock.month - 1, clock.day, clock.hour, clock.minute, clock.second);
}

/** How far the zone's wall clock is ahead of UTC at that instant, in milliseconds. */
function offsetAt(instant: number, format: Intl.DateTimeFormat): number {
  // Sub-second parts are not formatted, so compare at whole seconds.
  const whole = Math.floor(instant / 1000) * 1000;
  return asUtc(wallClock(whole, format)) - whole;
}

const pad = (value: number, length = 2) => String(value).padStart(length, '0');

/**
 * An API instant as the `datetime-local` value of that moment in `timeZone`, to the minute (`2026-10-25T15:30:00Z` in
 * Asia/Seoul → `2026-10-26T00:30`). `''` for a value that is not a timestamp.
 */
export function toZonedInputValue(isoInstant: string, timeZone: string | undefined): string {
  const instant = Date.parse(isoInstant);
  if (Number.isNaN(instant)) {
    return '';
  }
  const clock = wallClock(instant, partsFormat(timeZone));
  return `${pad(clock.year, 4)}-${pad(clock.month)}-${pad(clock.day)}T${pad(clock.hour)}:${pad(clock.minute)}`;
}

/** The parts of a `datetime-local` value, or `null` when it does not name a real calendar time. */
function localParts(value: string): WallClock | null {
  const match = LOCAL_INPUT.exec(value);
  if (!match) {
    return null;
  }
  const [year = 0, month = 0, day = 0, hour = 0, minute = 0, second = 0] = match
    .slice(1)
    .map((part: string | undefined) => Number(part ?? '0'));
  if (hour > 23 || minute > 59 || second > 59) {
    return null;
  }
  const date = new Date(Date.UTC(year, month - 1, day));
  if (date.getUTCFullYear() !== year || date.getUTCMonth() !== month - 1 || date.getUTCDate() !== day) {
    return null;
  }
  return { year, month, day, hour, minute, second };
}

/** Whether a `datetime-local` value names a real calendar time (the browser may hand over anything typed). */
export function isZonedInputValue(value: string): boolean {
  return localParts(value) !== null;
}

/**
 * A `datetime-local` value read in `timeZone` → the API's UTC instant without fractional seconds
 * (`2026-10-26T00:30` in Asia/Seoul → `2026-10-25T15:30:00Z`; the contract refuses more than 6 fraction digits, so none
 * are sent). A wall time that a daylight saving change skips or repeats resolves to one of its neighbouring instants.
 * `null` for anything that is not a valid value.
 */
export function fromZonedInputValue(value: string, timeZone: string | undefined): string | null {
  const parts = localParts(value);
  if (!parts) {
    return null;
  }
  const asIfUtc = asUtc(parts);
  const format = partsFormat(timeZone);
  const firstOffset = offsetAt(asIfUtc, format);
  let instant = asIfUtc - firstOffset;
  const secondOffset = offsetAt(instant, format);
  if (secondOffset !== firstOffset) {
    instant = asIfUtc - secondOffset;
  }
  return new Date(instant).toISOString().replace(/\.\d{3}Z$/, 'Z');
}
