import { zodResolver } from '@hookform/resolvers/zod';
import { act, renderHook } from '@testing-library/react';
import { type FieldErrors, useForm } from 'react-hook-form';
import { describe, expect, it, vi } from 'vitest';
import { z } from 'zod';

/** Guards the pinned React Hook Form 7 + @hookform/resolvers 6 + Zod 4 combination used by every form. */
const schema = z.object({
  email: z.email(),
  password: z.string().min(8),
});

type FormValues = z.infer<typeof schema>;

describe('React Hook Form with a Zod schema', () => {
  it('reports schema violations per field and does not submit', async () => {
    const { result } = renderHook(() =>
      useForm<FormValues>({
        resolver: zodResolver(schema),
        defaultValues: { email: 'not-an-email', password: 'short' },
      }),
    );
    const onValid = vi.fn();
    const onInvalid = vi.fn<(errors: FieldErrors<FormValues>) => void>();

    await act(() => result.current.handleSubmit(onValid, onInvalid)());

    expect(onValid).not.toHaveBeenCalled();
    const errors = onInvalid.mock.calls[0]?.[0];
    expect(errors?.email?.type).toBe('invalid_format');
    expect(errors?.password?.type).toBe('too_small');
  });

  it('submits parsed values when the schema passes', async () => {
    const { result } = renderHook(() =>
      useForm<FormValues>({
        resolver: zodResolver(schema),
        defaultValues: { email: 'member@example.com', password: 'long enough' },
      }),
    );
    const onValid = vi.fn();

    await act(() => result.current.handleSubmit(onValid)());

    expect(onValid).toHaveBeenCalledWith({ email: 'member@example.com', password: 'long enough' }, undefined);
  });
});
