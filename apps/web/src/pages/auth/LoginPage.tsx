import { zodResolver } from '@hookform/resolvers/zod';
import { Alert, Anchor, Button, Stack, Text, TextInput, Title } from '@mantine/core';
import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { Link, useLocation, useSearchParams } from 'react-router';
import { z } from 'zod';

import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InfoIcon } from '@/components/icons';
import { useLogin } from '@/features/auth/api';
import { readLoginNotice } from '@/features/auth/login-notice';
import { PasswordField } from '@/features/auth/PasswordField';
import { RETURN_TO_PARAM, sanitizeReturnTo, withReturnTo } from '@/features/auth/return-to';
import { emailSchema, existingPasswordSchema } from '@/features/auth/schemas';
import { useTranslateMessage } from '@/i18n/messages';
import { usePageTitle } from '@/lib/use-page-title';

const loginSchema = z.object({
  email: emailSchema,
  password: existingPasswordSchema('passwordRequired'),
});

type LoginValues = z.infer<typeof loginSchema>;

/**
 * SCR-01. A failed sign-in says only "email or password is incorrect" (401 `INVALID_CREDENTIALS` — which one is never
 * revealed). After success the guard sends the user to `returnTo` or the dashboard (`GuestOnlyRoute`).
 */
export function LoginPage() {
  const { t } = useTranslation('auth');
  const { t: tPages } = useTranslation('pages');
  const title = tPages('login.title');
  usePageTitle(title);
  const location = useLocation();
  const [searchParams] = useSearchParams();
  const returnTo = sanitizeReturnTo(searchParams.get(RETURN_TO_PARAM));
  const notice = readLoginNotice(location.state);
  const translate = useTranslateMessage();
  const login = useLogin();
  const [formError, setFormError] = useState<unknown>(null);
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors },
  } = useForm<LoginValues>({
    resolver: zodResolver(loginSchema),
    defaultValues: { email: '', password: '' },
  });

  const onSubmit = handleSubmit((values) => {
    setFormError(null);
    login.mutate(values, {
      onError: (error) => {
        if (!applyServerErrors(error, setError, ['email', 'password'])) {
          setFormError(error);
        }
      },
    });
  });

  return (
    <Stack gap="lg">
      <Title order={1}>{title}</Title>
      {notice ? (
        <Alert color="blue" variant="light" icon={<InfoIcon />} role="status">
          {t(`notice.${notice}`)}
        </Alert>
      ) : null}
      {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
      <form noValidate onSubmit={(event) => void onSubmit(event)}>
        <Stack gap="md">
          <TextInput
            label={t('fields.email')}
            type="email"
            autoComplete="email"
            required
            error={translate(errors.email?.message)}
            {...register('email')}
          />
          <PasswordField
            label={t('fields.password')}
            autoComplete="current-password"
            required
            error={translate(errors.password?.message)}
            {...register('password')}
          />
          <Button type="submit" loading={login.isPending}>
            {t('login.submit')}
          </Button>
        </Stack>
      </form>
      <Stack gap={6}>
        <Anchor component={Link} to="/password-reset" size="sm">
          {t('login.forgotPassword')}
        </Anchor>
        <Text size="sm">
          {t('login.noAccount')}{' '}
          <Anchor component={Link} to={withReturnTo('/register', returnTo)}>
            {t('login.toRegister')}
          </Anchor>
        </Text>
      </Stack>
    </Stack>
  );
}
