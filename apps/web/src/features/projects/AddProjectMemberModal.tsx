import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Modal, Radio, Stack } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { WorkspaceMemberPicker } from '@/features/workspaces/WorkspaceMemberPicker';
import { useTranslateMessage, validationMessage } from '@/i18n/messages';

import { PROJECT_ROLES, type Project, type ProjectMember, refreshProject, useAddProjectMember } from './api';

const addSchema = z.object({
  userId: z.string().min(1, validationMessage('memberRequired')),
  role: z.enum(PROJECT_ROLES),
});

type AddValues = z.infer<typeof addSchema>;

interface AddProjectMemberModalProps {
  project: Project;
  /** Current members: they are not offered again. */
  existingUserIds: ReadonlySet<string>;
  opened: boolean;
  onClose: () => void;
  onAdded: (member: ProjectMember) => void;
}

/**
 * Adds a member of the project's workspace with a role (FR-025, contract `addProjectMember`). Only workspace members
 * can be found; the server still answers 422 `NOT_WORKSPACE_MEMBER` / 409 `MEMBER_ALREADY_EXISTS` under the input.
 */
export function AddProjectMemberModal({
  project,
  existingUserIds,
  opened,
  onClose,
  onAdded,
}: AddProjectMemberModalProps) {
  const { t } = useTranslation('project');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const add = useAddProjectMember(project.id);
  const [formError, setFormError] = useState<unknown>(null);
  const form = useForm<AddValues>({ resolver: zodResolver(addSchema), defaultValues: { userId: '', role: 'MEMBER' } });

  const close = () => {
    form.reset();
    setFormError(null);
    add.reset();
    onClose();
  };

  const onSubmit = form.handleSubmit((values) => {
    setFormError(null);
    add.mutate(values, {
      onSuccess: (member) => {
        form.reset();
        onAdded(member);
      },
      onError: (error) => {
        if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
          void refreshProject(queryClient, project.id);
        }
        const shownAtFields = applyServerErrors(error, form.setError, ['userId', 'role'], {
          codes: { NOT_WORKSPACE_MEMBER: 'userId', MEMBER_ALREADY_EXISTS: 'userId' },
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
              overrides={{ LIMIT_EXCEEDED: 'project:addMember.limitExceeded' }}
              focusOnShow
            />
          ) : null}
          <Controller
            control={form.control}
            name="userId"
            render={({ field, fieldState }) => (
              <WorkspaceMemberPicker
                ref={field.ref}
                workspaceId={project.workspaceId}
                excludeUserIds={existingUserIds}
                value={field.value || null}
                onChange={(member) => field.onChange(member?.userId ?? '')}
                onBlur={field.onBlur}
                label={t('addMember.member')}
                description={t('addMember.memberHint')}
                placeholder={t('addMember.memberPlaceholder')}
                nothingFound={t('addMember.nothingFound')}
                required
                error={translate(fieldState.error?.message)}
              />
            )}
          />
          <Controller
            control={form.control}
            name="role"
            render={({ field, fieldState }) => (
              <Radio.Group
                label={t('addMember.role')}
                value={field.value}
                onChange={field.onChange}
                error={translate(fieldState.error?.message)}
              >
                <Group gap="lg" mt={6}>
                  {PROJECT_ROLES.map((role) => (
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
