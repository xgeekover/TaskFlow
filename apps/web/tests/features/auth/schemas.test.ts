import { describe, expect, it } from 'vitest';
import { z } from 'zod';

import { checkNewPassword, emailSchema } from '@/features/auth/schemas';
import { utf8ByteLength } from '@/lib/text';

const EMAIL = 'user@example.com';

const schema = z.object({ email: z.string(), password: z.string() }).superRefine((values, context) => {
  checkNewPassword(values.password, context, 'password', values.email);
});

function firstMessage(password: string, email = EMAIL): string | undefined {
  const result = schema.safeParse({ email, password });
  return result.success ? undefined : result.error.issues[0]?.message;
}

describe('new password policy (D-012, AC-303)', () => {
  it('rejects 7 and 65 characters, accepts exactly 8 and 64', () => {
    expect(firstMessage('a'.repeat(7))).toBe('validation:passwordLength');
    expect(firstMessage('a'.repeat(65))).toBe('validation:passwordLength');
    expect(firstMessage('a'.repeat(8))).toBeUndefined();
    expect(firstMessage('a'.repeat(64))).toBeUndefined();
  });

  it('rejects 25 Korean characters: 75 UTF-8 bytes is over the BCrypt limit of 72', () => {
    const password = '가'.repeat(25);
    expect(utf8ByteLength(password)).toBe(75);
    expect(firstMessage(password)).toBe('validation:passwordBytes');
    expect(firstMessage('가'.repeat(24))).toBeUndefined();
  });

  it('counts characters as code points, like the contract (an emoji is one character)', () => {
    expect(firstMessage('😀'.repeat(8))).toBeUndefined();
  });

  it('rejects the email as the password, ignoring case and surrounding spaces', () => {
    expect(firstMessage(EMAIL)).toBe('validation:passwordSameAsEmail');
    expect(firstMessage('User@Example.COM')).toBe('validation:passwordSameAsEmail');
  });

  it('requires a value', () => {
    expect(firstMessage('')).toBe('validation:passwordRequired');
  });
});

describe('email field', () => {
  it('trims, requires a valid address and at most 254 characters', () => {
    expect(emailSchema.parse('  user@example.com ')).toBe('user@example.com');
    expect(emailSchema.safeParse('').error?.issues[0]?.message).toBe('validation:emailRequired');
    expect(emailSchema.safeParse('not-an-email').error?.issues[0]?.message).toBe('validation:emailInvalid');
    expect(emailSchema.safeParse(`${'a'.repeat(245)}@example.com`).error?.issues[0]?.message).toBe(
      'validation:emailTooLong',
    );
  });
});
