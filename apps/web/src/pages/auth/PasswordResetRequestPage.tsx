import { zodResolver } from '@hookform/resolvers/zod';
import { Alert, Anchor, Button, Stack, Text, TextInput, Title } from '@mantine/core';
import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';
import { z } from 'zod';

import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InfoIcon } from '@/components/icons';
import { useRequestPasswordReset } from '@/features/auth/api';
import { emailSchema } from '@/features/auth/schemas';
import { useTranslateMessage } from '@/i18n/messages';
import { usePageTitle } from '@/lib/use-page-title';

const requestSchema = z.object({ email: emailSchema });

type RequestValues = z.infer<typeof requestSchema>;

/**
 * SCR-03 (request). The answer is the same whether or not the email is registered (contract: always 202), so the
 * screen cannot be used to find out who has an account.
 */
export function PasswordResetRequestPage() {
  const { t } = useTranslation('auth');
  const { t: tPages } = useTranslation('pages');
  const title = tPages('passwordReset.title');
  usePageTitle(title);
  const translate = useTranslateMessage();
  const request = useRequestPasswordReset();
  const [formError, setFormError] = useState<unknown>(null);
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors },
  } = useForm<RequestValues>({
    resolver: zodResolver(requestSchema),
    defaultValues: { email: '' },
  });

  const onSubmit = handleSubmit((values) => {
    setFormError(null);
    request.mutate(values, {
      onError: (error) => {
        if (!applyServerErrors(error, setError, ['email'])) {
          setFormError(error);
        }
      },
    });
  });

  return (
    <Stack gap="lg">
      <Title order={1}>{title}</Title>
      {request.isSuccess ? (
        <Alert color="teal" variant="light" icon={<InfoIcon />} role="status">
          {t('passwordReset.sent')}
        </Alert>
      ) : (
        <>
          <Text>{t('passwordReset.description')}</Text>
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
              <Button type="submit" loading={request.isPending}>
                {t('passwordReset.submit')}
              </Button>
            </Stack>
          </form>
        </>
      )}
      <Anchor component={Link} to="/login" size="sm">
        {t('passwordReset.backToLogin')}
      </Anchor>
    </Stack>
  );
}
