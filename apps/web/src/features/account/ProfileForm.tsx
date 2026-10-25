import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Select, Stack, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useMemo, useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { displayNameSchema } from '@/features/auth/schemas';
import { useSignedInUser } from '@/features/auth/session';
import { useTranslateMessage, validationMessage } from '@/i18n/messages';
import { type ChangedFields, changedFields, hasChanges } from '@/lib/edit-base';
import { notifySuccess } from '@/lib/notify';
import { useEditBase } from '@/lib/use-edit-base';

import { refetchCurrentUser, useUpdateAccount } from './api';
import { isTimeZoneId, timeZoneOptions } from './time-zones';

const profileSchema = z.object({
  displayName: displayNameSchema,
  timeZone: z
    .string()
    .min(1, validationMessage('timeZoneRequired'))
    .refine(isTimeZoneId, validationMessage('timeZoneInvalid')),
});

type ProfileValues = z.infer<typeof profileSchema>;

const FORM_FIELDS = ['displayName', 'timeZone'] as const;

/**
 * SCR-17 profile: display name and time zone, saved with the account `version` (D-041 C-01). A setting changed in
 * another tab or device first is reported as a conflict (409): the latest values are loaded and the user chooses to
 * apply their changes again or discard them (FR-345) — nothing is overwritten silently.
 */
export function ProfileForm() {
  const { t } = useTranslation('settings');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const user = useSignedInUser();
  const translate = useTranslateMessage();
  const update = useUpdateAccount();
  const [formError, setFormError] = useState<unknown>(null);
  const [conflictChanges, setConflictChanges] = useState<ChangedFields<ProfileValues> | null>(null);
  const timeZones = useMemo(() => timeZoneOptions(user.timeZone), [user.timeZone]);
  const form = useForm<ProfileValues>({
    resolver: zodResolver(profileSchema),
    defaultValues: { displayName: user.displayName, timeZone: user.timeZone },
  });
  const { isDirty, errors } = form.formState;
  const server = useMemo(
    () => ({ version: user.version, values: { displayName: user.displayName, timeZone: user.timeZone } }),
    [user.version, user.displayName, user.timeZone],
  );
  const baseRef = useEditBase(server, isDirty, form.reset);

  const save = (version: number, changes: ChangedFields<ProfileValues>) => {
    setFormError(null);
    update.mutate(
      { version, ...changes },
      {
        onSuccess: (saved) => {
          const values = { displayName: saved.displayName, timeZone: saved.timeZone };
          baseRef.current = { version: saved.version, values };
          form.reset(values);
          setConflictChanges(null);
          notifySuccess(t('profile.saved'));
        },
        onError: (error) => {
          if (isApiError(error, 'VERSION_CONFLICT')) {
            // Show the conflict only once the latest settings are on screen (D-009).
            void refetchCurrentUser(queryClient)
              .catch(() => null)
              .then(() => setConflictChanges(changes));
            return;
          }
          setConflictChanges(null);
          if (!applyServerErrors(error, form.setError, FORM_FIELDS)) {
            setFormError(error);
          }
        },
      },
    );
  };

  const submitValues = (values: ProfileValues) => {
    const changes = changedFields(values, baseRef.current.values);
    if (!hasChanges(changes)) {
      form.reset(values);
      return;
    }
    save(baseRef.current.version, changes);
  };

  const onSubmit = (event: FormEvent<HTMLFormElement>) => {
    void form.handleSubmit(submitValues)(event);
  };

  const discard = () => {
    const values = { displayName: user.displayName, timeZone: user.timeZone };
    baseRef.current = { version: user.version, values };
    form.reset(values);
    setConflictChanges(null);
  };

  return (
    <>
      <form noValidate onSubmit={onSubmit}>
        <Stack gap="md">
          {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
          <TextInput label={t('profile.email')} description={t('profile.emailHint')} value={user.email} readOnly />
          <TextInput
            label={t('profile.displayName')}
            autoComplete="nickname"
            required
            error={translate(errors.displayName?.message)}
            {...form.register('displayName')}
          />
          <Controller
            control={form.control}
            name="timeZone"
            render={({ field, fieldState }) => (
              <Select
                label={t('profile.timeZone')}
                description={t('profile.timeZoneHint')}
                data={timeZones}
                searchable
                required
                allowDeselect={false}
                nothingFoundMessage={t('profile.timeZoneNothingFound')}
                value={field.value}
                onChange={(value) => field.onChange(value ?? '')}
                onBlur={field.onBlur}
                ref={field.ref}
                error={translate(fieldState.error?.message)}
              />
            )}
          />
          <Group>
            {/* Never disabled: a disabled button cannot take focus back from the conflict dialog (NFR-083). An
                unchanged form is simply not sent. */}
            <Button type="submit" loading={update.isPending}>
              {tCommon('actions.save')}
            </Button>
          </Group>
        </Stack>
      </form>
      <ConflictDialog
        opened={conflictChanges !== null}
        reapplying={update.isPending}
        onReapply={() => {
          if (conflictChanges) {
            save(user.version, conflictChanges);
          }
        }}
        onDiscard={discard}
        onClose={() => setConflictChanges(null)}
      />
    </>
  );
}
