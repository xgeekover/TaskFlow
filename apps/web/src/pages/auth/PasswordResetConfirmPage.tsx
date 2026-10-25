import { zodResolver } from '@hookform/resolvers/zod';
import { Alert, Anchor, Button, Stack, Text, Title } from '@mantine/core';
import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { Link, useLocation, useNavigate } from 'react-router';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { AlertIcon } from '@/components/icons';
import { useConfirmPasswordReset } from '@/features/auth/api';
import { loginNoticeState } from '@/features/auth/login-notice';
import { PasswordField } from '@/features/auth/PasswordField';
import { LOGIN_PATH } from '@/features/auth/return-to';
import { readResetToken } from '@/features/auth/reset-token';
import { checkNewPassword, checkPasswordConfirmation } from '@/features/auth/schemas';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { usePageTitle } from '@/lib/use-page-title';

const confirmSchema = z
  .object({
    newPassword: z.string(),
    newPasswordConfirm: z.string(),
  })
  .superRefine((values, context) => {
    // The account's email is unknown here; the server checks "same as email" (400 PASSWORD_POLICY_VIOLATION).
    checkNewPassword(values.newPassword, context, 'newPassword');
    checkPasswordConfirmation(values.newPassword, values.newPasswordConfirm, context, 'newPasswordConfirm');
  });

type ConfirmValues = z.infer<typeof confirmSchema>;

const FORM_FIELDS = ['newPassword', 'newPasswordConfirm'] as const;

function isTokenRejection(error: unknown): boolean {
  return (
    isApiError(error, 'PASSWORD_RESET_TOKEN_INVALID') ||
    (isApiError(error, 'VALIDATION_FAILED') && error.fieldErrors.some((fieldError) => fieldError.field === 'token'))
  );
}

/**
 * SCR-03 (confirm), opened from the mail link `/password-reset/confirm#token=…`. The token is read once and then removed
 * from the address bar and the history entry (ADR-005 §3.5). Success signs nobody in: the user signs in with the new
 * password (contract `confirmPasswordReset`).
 */
export function PasswordResetConfirmPage() {
  const { t } = useTranslation('auth');
  const { t: tPages } = useTranslation('pages');
  const title = tPages('passwordResetConfirm.title');
  usePageTitle(title);
  const location = useLocation();
  const navigate = useNavigate();
  const [token] = useState(() => readResetToken(location.hash));
  const [tokenRejected, setTokenRejected] = useState(false);
  const [formError, setFormError] = useState<unknown>(null);
  const translate = useTranslateMessage();
  const confirm = useConfirmPasswordReset();
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors },
  } = useForm<ConfirmValues>({
    resolver: zodResolver(confirmSchema),
    defaultValues: { newPassword: '', newPasswordConfirm: '' },
  });

  useEffect(() => {
    if (location.hash) {
      // `replace` swaps the history entry, so neither the address bar nor Back shows the token again.
      void navigate({ pathname: location.pathname, search: location.search }, { replace: true });
    }
  }, [location.hash, location.pathname, location.search, navigate]);

  const onSubmit = handleSubmit(({ newPassword }) => {
    if (!token) {
      return;
    }
    setFormError(null);
    confirm.mutate(
      { token, newPassword },
      {
        onSuccess: () => {
          void navigate(LOGIN_PATH, { replace: true, state: loginNoticeState('passwordReset') });
        },
        onError: (error) => {
          if (isTokenRejection(error)) {
            setTokenRejected(true);
            return;
          }
          const shownAtFields = applyServerErrors(error, setError, FORM_FIELDS, {
            codes: { PASSWORD_POLICY_VIOLATION: 'newPassword' },
          });
          if (!shownAtFields) {
            setFormError(error);
          }
        },
      },
    );
  });

  if (!token || tokenRejected) {
    return (
      <Stack gap="lg">
        <Title order={1}>{title}</Title>
        <Alert color="red" variant="light" icon={<AlertIcon />}>
          {tokenRejected ? translate('apiErrors:code.PASSWORD_RESET_TOKEN_INVALID') : t('passwordResetConfirm.missingToken')}
        </Alert>
        <Anchor component={Link} to="/password-reset">
          {t('passwordResetConfirm.requestAgain')}
        </Anchor>
      </Stack>
    );
  }

  return (
    <Stack gap="lg">
      <Title order={1}>{title}</Title>
      <Text>{t('passwordResetConfirm.description')}</Text>
      {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
      <form noValidate onSubmit={(event) => void onSubmit(event)}>
        <Stack gap="md">
          <PasswordField
            label={t('fields.newPassword')}
            description={t('hints.passwordPolicy', LIMITS)}
            autoComplete="new-password"
            required
            error={translate(errors.newPassword?.message)}
            {...register('newPassword')}
          />
          <PasswordField
            label={t('fields.newPasswordConfirm')}
            autoComplete="new-password"
            required
            error={translate(errors.newPasswordConfirm?.message)}
            {...register('newPasswordConfirm')}
          />
          <Button type="submit" loading={confirm.isPending}>
            {t('passwordResetConfirm.submit')}
          </Button>
        </Stack>
      </form>
    </Stack>
  );
}
