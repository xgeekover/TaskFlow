import { PasswordInput, type PasswordInputProps } from '@mantine/core';
import type { Ref } from 'react';
import { useTranslation } from 'react-i18next';

interface PasswordFieldProps extends PasswordInputProps {
  ref?: Ref<HTMLInputElement>;
}

/**
 * Mantine `PasswordInput` with three accessibility fixes used by every password input:
 * - `aria-invalid` on the input when there is an error (Mantine sets it on `TextInput` but not here; NFR-086);
 * - the show/hide button is reachable with Tab (Mantine skips it by default — NFR-082);
 * - the button has a translated name (Mantine's default is English). Its state is exposed as `aria-pressed`.
 */
export function PasswordField({ error, ...props }: PasswordFieldProps) {
  const { t } = useTranslation('auth');

  return (
    <PasswordInput
      error={error}
      aria-invalid={error ? true : undefined}
      visibilityToggleFocusable
      visibilityToggleButtonProps={{ 'aria-label': t('passwordToggle') }}
      {...props}
    />
  );
}
