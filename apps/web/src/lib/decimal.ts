import { LIMITS } from './limits';

/** Plain decimal notation as typed: optional sign, digits, optional point and fraction (no grouping, no exponent). */
const DECIMAL = /^([+-])?(?:(\d+)(?:\.(\d*))?|\.(\d+))$/;

export type DecimalInput =
  | { kind: 'empty' }
  | { kind: 'invalid' }
  /** More than 15 significant digits or more than 9 after the point — the server refuses it (400 `OUT_OF_RANGE`). */
  | { kind: 'outOfRange' }
  | { kind: 'number'; value: number };

/**
 * A NUMBER custom field value typed into a text box (D-021b): at most 15 significant digits and 9 digits after the
 * point, so it survives the JS double and DECIMAL(38,9) both ways and is sent as a JSON number. It is checked on the
 * text, before any conversion — a double could not tell `1.1234567891` from its rounding. Zeros that do not change
 * the value (leading, or trailing after the point) do not count. Bounded by 15 digits before the point, the value
 * also stays inside the contract's ±10^15 (exclusive).
 */
export function parseDecimalInput(text: string): DecimalInput {
  const trimmed = text.trim();
  if (trimmed === '') {
    return { kind: 'empty' };
  }
  const match = DECIMAL.exec(trimmed);
  if (!match) {
    return { kind: 'invalid' };
  }
  const integer = (match[2] ?? '').replace(/^0+/, '');
  const fraction = (match[3] ?? match[4] ?? '').replace(/0+$/, '');
  const significant = integer.length > 0 ? integer.length + fraction.length : fraction.replace(/^0+/, '').length;
  if (significant > LIMITS.customFieldNumberDigitsMax || fraction.length > LIMITS.customFieldNumberFractionMax) {
    return { kind: 'outOfRange' };
  }
  const value = Number(trimmed);
  return Number.isFinite(value) ? { kind: 'number', value } : { kind: 'invalid' };
}

/**
 * A number as plain decimal text for an input, never in exponent form: `String(1e-9)` is `"1e-9"`, shown here as
 * `0.000000001`. The digits are those of the shortest round-trip form, so a value of at most 15 significant digits
 * reads exactly as it was saved.
 */
export function toPlainDecimal(value: number): string {
  const text = String(value);
  const exponentAt = text.search(/e/i);
  if (exponentAt < 0) {
    return text;
  }
  const mantissa = text.slice(0, exponentAt);
  const exponent = Number(text.slice(exponentAt + 1));
  const sign = mantissa.startsWith('-') ? '-' : '';
  const unsigned = sign ? mantissa.slice(1) : mantissa;
  const pointAt = unsigned.indexOf('.');
  const digits = unsigned.replace('.', '');
  const point = (pointAt < 0 ? unsigned.length : pointAt) + exponent;
  if (point <= 0) {
    return `${sign}0.${'0'.repeat(-point)}${digits}`;
  }
  if (point >= digits.length) {
    return `${sign}${digits}${'0'.repeat(point - digits.length)}`;
  }
  return `${sign}${digits.slice(0, point)}.${digits.slice(point)}`;
}
