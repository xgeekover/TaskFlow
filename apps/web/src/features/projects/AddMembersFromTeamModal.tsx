import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Modal, Radio, Select, Skeleton, Stack, Text } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { teamListQuery } from '@/features/teams/api';
import { useTranslateMessage, validationMessage } from '@/i18n/messages';

import {
  type AddProjectMembersFromTeamResult,
  PROJECT_ROLES,
  type Project,
  refreshProject,
  useAddProjectMembersFromTeam,
} from './api';

const fromTeamSchema = z.object({
  teamId: z.string().min(1, validationMessage('teamRequired')),
  role: z.enum(PROJECT_ROLES),
});

type FromTeamValues = z.infer<typeof fromTeamSchema>;

interface AddMembersFromTeamModalProps {
  project: Project;
  opened: boolean;
  onClose: () => void;
  onAdded: (result: AddProjectMembersFromTeamResult) => void;
}

/**
 * Adds every member of a team at once (FR-032, AC-033). People who are already members are skipped and keep their
 * role; the result says how many were added and skipped. Over the 1,000-member limit nobody is added (D-049).
 */
export function AddMembersFromTeamModal({ project, opened, onClose, onAdded }: AddMembersFromTeamModalProps) {
  const { t } = useTranslation('project');
  const { t: tTeam } = useTranslation('team');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const teams = useQuery({ ...teamListQuery(project.workspaceId), enabled: opened });
  const add = useAddProjectMembersFromTeam(project.id);
  const [formError, setFormError] = useState<unknown>(null);
  const form = useForm<FromTeamValues>({
    resolver: zodResolver(fromTeamSchema),
    defaultValues: { teamId: '', role: 'MEMBER' },
  });

  const close = () => {
    form.reset();
    setFormError(null);
    add.reset();
    onClose();
  };

  const onSubmit = form.handleSubmit((values) => {
    setFormError(null);
    add.mutate(values, {
      onSuccess: (result) => {
        form.reset();
        onAdded(result);
      },
      onError: (error) => {
        if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
          void refreshProject(queryClient, project.id);
        }
        const shownAtFields = applyServerErrors(error, form.setError, ['teamId', 'role'], {
          codes: { TEAM_NOT_IN_WORKSPACE: 'teamId' },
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
      title={t('addFromTeam.title')}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <form noValidate onSubmit={(event) => void onSubmit(event)}>
        <Stack gap="md">
          {formError ? (
            <ErrorAlert
              error={formError}
              overrides={{ LIMIT_EXCEEDED: 'project:addFromTeam.limitExceeded' }}
              focusOnShow
            />
          ) : null}
          {teams.isPending ? (
            <Skeleton height={56} aria-hidden="true" />
          ) : teams.isError ? (
            <ErrorAlert error={teams.error} onRetry={() => void teams.refetch()} />
          ) : teams.data.length === 0 ? (
            <Text size="sm">{t('addFromTeam.noTeams')}</Text>
          ) : (
            <Controller
              control={form.control}
              name="teamId"
              render={({ field, fieldState }) => (
                <Select
                  ref={field.ref}
                  label={t('addFromTeam.team')}
                  data={teams.data.map((team) => ({
                    value: team.id,
                    label: `${team.name} (${tTeam('memberCount', { count: team.memberCount })})`,
                  }))}
                  value={field.value || null}
                  onChange={(value) => field.onChange(value ?? '')}
                  onBlur={field.onBlur}
                  searchable
                  required
                  data-autofocus
                  error={translate(fieldState.error?.message)}
                />
              )}
            />
          )}
          <Controller
            control={form.control}
            name="role"
            render={({ field }) => (
              <Radio.Group
                label={t('addFromTeam.role')}
                description={t('addFromTeam.roleHint')}
                value={field.value}
                onChange={field.onChange}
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
            <Button type="submit" loading={add.isPending} disabled={!teams.data || teams.data.length === 0}>
              {t('addFromTeam.submit')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
