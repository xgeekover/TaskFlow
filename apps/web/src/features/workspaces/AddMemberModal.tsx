import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Modal, Radio, Stack, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { emailSchema } from '@/features/auth/schemas';
import { useTranslateMessage } from '@/i18n/messages';

import { refreshWorkspace, useAddWorkspaceMember, type WorkspaceMember } from './api';
import { ADDABLE_ROLES } from './permissions';

const addSchema = z.object({
  email: emailSchema,
  role: z.enum(ADDABLE_ROLES),
});

type AddValues = z.infer<typeof addSchema>;

interface AddMemberModalProps {
  workspaceId: string;
  opened: boolean;
  onClose: () => void;
  onAdded: (member: WorkspaceMember) => void;
}

/**
 * Adds an already registered user by email — no invitation mail (contract `addWorkspaceMember`, D-013a). The
 * modal returns focus to the button that opened it (Mantine `returnFocus`).
 */
export function AddMemberModal({ workspaceId, opened, onClose, onAdded }: AddMemberModalProps) {
  const { t } = useTranslation('workspace');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const add = useAddWorkspaceMember(workspaceId);
  const [formError, setFormError] = useState<unknown>(null);
  const {
    register,
    control,
    handleSubmit,
    setError,
    reset,
    formState: { errors },
  } = useForm<AddValues>({
    resolver: zodResolver(addSchema),
    defaultValues: { email: '', role: 'MEMBER' },
  });

  const close = () => {
    reset();
    setFormError(null);
    add.reset();
    onClose();
  };

  const onSubmit = handleSubmit((values) => {
    setFormError(null);
    add.mutate(values, {
      onSuccess: (member) => {
        reset();
        onAdded(member);
      },
      onError: (error) => {
        if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'RESOURCE_NOT_FOUND')) {
          void refreshWorkspace(queryClient, workspaceId);
        }
        const shownAtFields = applyServerErrors(error, setError, ['email', 'role'], {
          codes: { USER_NOT_REGISTERED: 'email', MEMBER_ALREADY_EXISTS: 'email' },
        });
        if (!shownAtFields) {
          setFormError(error);
        }
      },
    });
  });

  return (
    <Modal
      opened={opened}
      onClose={close}
      title={t('addMember.title')}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <form noValidate onSubmit={(event) => void onSubmit(event)}>
        <Stack gap="md">
          {formError ? (
            <ErrorAlert
              error={formError}
              overrides={{ LIMIT_EXCEEDED: 'workspace:addMember.limitExceeded' }}
              focusOnShow
            />
          ) : null}
          <TextInput
            label={t('addMember.email')}
            description={t('addMember.emailHint')}
            type="email"
            required
            data-autofocus
            error={translate(errors.email?.message)}
            {...register('email')}
          />
          <Controller
            control={control}
            name="role"
            render={({ field, fieldState }) => (
              <Radio.Group
                label={t('addMember.role')}
                value={field.value}
                onChange={field.onChange}
                error={translate(fieldState.error?.message)}
              >
                <Group gap="lg" mt={6}>
                  {ADDABLE_ROLES.map((role) => (
                    <Radio key={role} value={role} label={t(`role.${role}`)} />
                  ))}
                </Group>
              </Radio.Group>
            )}
          />
          <Group justify="flex-end" gap="sm">
            <Button variant="default" onClick={close}>
              {tCommon('actions.cancel')}
            </Button>
            <Button type="submit" loading={add.isPending}>
              {t('addMember.submit')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
