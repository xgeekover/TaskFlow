import { describe, expect, it } from 'vitest';

import { parseDecimalInput, toPlainDecimal } from '@/lib/decimal';

describe('NUMBER custom field input (D-021b: 15 significant digits, 9 after the point)', () => {
  it.each([
    // AC-175 (a)–(c): accepted, and the JSON number keeps exactly these digits
    ['123456789012345', 123456789012345],
    ['123456.123456789', 123456.123456789],
    ['-0.000000001', -0.000000001],
    ['12345.123456789', 12345.123456789],
    ['0', 0],
    ['+5', 5],
    ['.5', 0.5],
    ['1.', 1],
    // Zeros that do not change the value do not count.
    ['000123.4500000000', 123.45],
    ['  42  ', 42],
  ])('accepts %s', (text, value) => {
    expect(parseDecimalInput(text)).toEqual({ kind: 'number', value });
  });

  it.each([
    '1234567890123456', // AC-175 (d): 16 significant digits (and ≥ 10^15)
    '1.1234567891', // AC-175 (e): 10 digits after the point
    '123456789.1234567', // AC-175 (f): 16 significant digits
    '1000000000000000', // 10^15 itself is outside the contract's exclusive bound
  ])('refuses %s before sending — the server would answer 400 OUT_OF_RANGE', (text) => {
    expect(parseDecimalInput(text)).toEqual({ kind: 'outOfRange' });
  });

  it.each(['abc', '1,000', '1e5', '1.2.3', '--1', '.', '- 1', '0x10'])('rejects %s as not a plain number', (text) => {
    expect(parseDecimalInput(text)).toEqual({ kind: 'invalid' });
  });

  it('treats an empty or blank input as no value', () => {
    expect(parseDecimalInput('')).toEqual({ kind: 'empty' });
    expect(parseDecimalInput('   ')).toEqual({ kind: 'empty' });
  });
});

describe('a stored number in an input', () => {
  it.each([
    [123.45, '123.45'],
    [-1e-9, '-0.000000001'],
    [1.5e-7, '0.00000015'],
    [123456789012345, '123456789012345'],
    [1e21, '1000000000000000000000'],
    [0, '0'],
  ])('shows %s as %s, never in exponent form', (value, text) => {
    expect(toPlainDecimal(value)).toBe(text);
  });

  it('reads back as the same number', () => {
    for (const value of [-0.000000001, 0.000000123, 99999.999999999, 123456.123456789]) {
      expect(parseDecimalInput(toPlainDecimal(value))).toEqual({ kind: 'number', value });
    }
  });
});
