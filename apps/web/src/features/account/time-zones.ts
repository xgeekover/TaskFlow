import { LIMITS } from '@/lib/limits';

/** The contract's syntax for IANA zone ids (`timeZone` pattern) — a fixed offset such as `+09:00` never matches. */
const TIME_ZONE_PATTERN = /^[A-Za-z][A-Za-z0-9_+-]*(\/[A-Za-z0-9_+-]+)*$/;

export function isTimeZoneId(value: string): boolean {
  return value.length <= LIMITS.timeZoneMax && TIME_ZONE_PATTERN.test(value);
}

/** The browser's zone, sent at registration (contract `RegisterRequest.timeZone`); `null` if unusable. */
export function browserTimeZone(): string | null {
  try {
    const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
    return isTimeZoneId(zone) ? zone : null;
  } catch {
    return null;
  }
}

/**
 * Choices for the time zone picker: the zones this browser knows plus `UTC` (which `Intl.supportedValuesOf` omits)
 * and the account's current zone, so the saved value is always selectable. The server validates the final id.
 */
export function timeZoneOptions(current?: string): string[] {
  const zones = new Set(Intl.supportedValuesOf('timeZone'));
  zones.add('UTC');
  if (current) {
    zones.add(current);
  }
  return [...zones].sort((a, b) => a.localeCompare(b, 'en'));
}
