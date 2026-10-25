import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Stack } from '@mantine/core';
import { useMemo, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { PasswordField } from '@/features/auth/PasswordField';
import { checkNewPassword, checkPasswordConfirmation, existingPasswordSchema } from '@/features/auth/schemas';
import { useSignedInUser } from '@/features/auth/session';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { notifySuccess } from '@/lib/notify';

import { useChangePassword } from './api';

const FORM_FIELDS = ['currentPassword', 'newPassword', 'newPasswordConfirm'] as const;

function passwordChangeSchema(email: string) {
  return z
    .object({
      currentPassword: existingPasswordSchema('currentPasswordRequired'),
      newPassword: z.string(),
      newPasswordConfirm: z.string(),
    })
    .superRefine((values, context) => {
      checkNewPassword(values.newPassword, context, 'newPassword', email);
      checkPasswordConfirmation(values.newPassword, values.newPasswordConfirm, context, 'newPasswordConfirm');
    });
}

type PasswordChangeValues = z.infer<ReturnType<typeof passwordChangeSchema>>;

/**
 * SCR-17 password change (FR-311). A wrong current password is shown under that input and the session stays
 * (400 `CURRENT_PASSWORD_MISMATCH`, not 401). Other devices are signed out by the server.
 */
export function PasswordChangeForm() {
  const { t } = useTranslation('settings');
  const { t: tAuth } = useTranslation('auth');
  const user = useSignedInUser();
  const translate = useTranslateMessage();
  const changePassword = useChangePassword();
  const [formError, setFormError] = useState<unknown>(null);
  const schema = useMemo(() => passwordChangeSchema(user.email), [user.email]);
  const {
    register,
    handleSubmit,
    setError,
    reset,
    formState: { errors },
  } = useForm<PasswordChangeValues>({
    resolver: zodResolver(schema),
    defaultValues: { currentPassword: '', newPassword: '', newPasswordConfirm: '' },
  });

  const onSubmit = handleSubmit(({ currentPassword, newPassword }) => {
    setFormError(null);
    changePassword.mutate(
      { currentPassword, newPassword },
      {
        onSuccess: () => {
          reset();
          notifySuccess(t('password.changed'));
        },
        onError: (error) => {
          const shownAtFields = applyServerErrors(error, setError, FORM_FIELDS, {
            codes: { CURRENT_PASSWORD_MISMATCH: 'currentPassword', PASSWORD_POLICY_VIOLATION: 'newPassword' },
          });
          if (!shownAtFields) {
            setFormError(error);
          }
        },
      },
    );
  });

  return (
    <form noValidate onSubmit={(event) => void onSubmit(event)}>
      <Stack gap="md">
        {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
        <PasswordField
          label={t('password.current')}
          autoComplete="current-password"
          required
          error={translate(errors.currentPassword?.message)}
          {...register('currentPassword')}
        />
        <PasswordField
          label={t('password.new')}
          description={tAuth('hints.passwordPolicy', LIMITS)}
          autoComplete="new-password"
          required
          error={translate(errors.newPassword?.message)}
          {...register('newPassword')}
        />
        <PasswordField
          label={t('password.confirm')}
          autoComplete="new-password"
          required
          error={translate(errors.newPasswordConfirm?.message)}
          {...register('newPasswordConfirm')}
        />
        <Group>
          <Button type="submit" loading={changePassword.isPending}>
            {t('password.submit')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
