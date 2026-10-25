import { zodResolver } from '@hookform/resolvers/zod';
import { Anchor, Button, Stack, Text, TextInput, Title } from '@mantine/core';
import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { Link, useSearchParams } from 'react-router';
import { z } from 'zod';

import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { LanguageSelect } from '@/components/LanguageSwitcher';
import { browserTimeZone } from '@/features/account/time-zones';
import { useRegister } from '@/features/auth/api';
import { PasswordField } from '@/features/auth/PasswordField';
import { RETURN_TO_PARAM, sanitizeReturnTo, withReturnTo } from '@/features/auth/return-to';
import {
  checkNewPassword,
  checkPasswordConfirmation,
  displayNameSchema,
  emailSchema,
} from '@/features/auth/schemas';
import { toAppLanguage } from '@/i18n/config';
import { changeLanguage } from '@/i18n/i18n';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { usePageTitle } from '@/lib/use-page-title';

const registerSchema = z
  .object({
    email: emailSchema,
    displayName: displayNameSchema,
    password: z.string(),
    passwordConfirm: z.string(),
  })
  .superRefine((values, context) => {
    checkNewPassword(values.password, context, 'password', values.email);
    checkPasswordConfirmation(values.password, values.passwordConfirm, context, 'passwordConfirm');
  });

type RegisterValues = z.infer<typeof registerSchema>;

const FORM_FIELDS = ['email', 'displayName', 'password', 'passwordConfirm'] as const;

/**
 * SCR-02. The account language is the screen language (FR-322); registering signs the user in and the guard moves on
 * to the dashboard with the personal workspace selected.
 */
export function RegisterPage() {
  const { t, i18n } = useTranslation('auth');
  const { t: tPages } = useTranslation('pages');
  const title = tPages('register.title');
  usePageTitle(title);
  const [searchParams] = useSearchParams();
  const returnTo = sanitizeReturnTo(searchParams.get(RETURN_TO_PARAM));
  const translate = useTranslateMessage();
  const registration = useRegister();
  const [formError, setFormError] = useState<unknown>(null);
  const language = toAppLanguage(i18n.resolvedLanguage);
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors },
  } = useForm<RegisterValues>({
    resolver: zodResolver(registerSchema),
    defaultValues: { email: '', displayName: '', password: '', passwordConfirm: '' },
  });

  const onSubmit = handleSubmit(({ email, displayName, password }) => {
    setFormError(null);
    registration.mutate(
      { email, displayName, password, locale: language, timeZone: browserTimeZone() ?? undefined },
      {
        onError: (error) => {
          const shownAtFields = applyServerErrors(error, setError, FORM_FIELDS, {
            codes: { EMAIL_ALREADY_REGISTERED: 'email', PASSWORD_POLICY_VIOLATION: 'password' },
          });
          if (!shownAtFields) {
            setFormError(error);
          }
        },
      },
    );
  });

  return (
    <Stack gap="lg">
      <Title order={1}>{title}</Title>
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
          <TextInput
            label={t('fields.displayName')}
            description={t('hints.displayName', LIMITS)}
            autoComplete="nickname"
            required
            error={translate(errors.displayName?.message)}
            {...register('displayName')}
          />
          <PasswordField
            label={t('fields.password')}
            description={t('hints.passwordPolicy', LIMITS)}
            autoComplete="new-password"
            required
            error={translate(errors.password?.message)}
            {...register('password')}
          />
          <PasswordField
            label={t('fields.passwordConfirm')}
            autoComplete="new-password"
            required
            error={translate(errors.passwordConfirm?.message)}
            {...register('passwordConfirm')}
          />
          <LanguageSelect
            value={language}
            onChange={(next) => void changeLanguage(next)}
            label={t('fields.accountLanguage')}
            description={t('hints.accountLanguage')}
            visibleLabel
            size="sm"
          />
          <Button type="submit" loading={registration.isPending}>
            {t('register.submit')}
          </Button>
        </Stack>
      </form>
      <Text size="sm">
        {t('register.haveAccount')}{' '}
        <Anchor component={Link} to={withReturnTo('/login', returnTo)}>
          {t('register.toLogin')}
        </Anchor>
      </Text>
    </Stack>
  );
}
