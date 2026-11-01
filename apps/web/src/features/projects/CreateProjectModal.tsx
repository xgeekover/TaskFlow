import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Modal, Select, SimpleGrid, Stack, Text, Textarea, TextInput } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { teamListQuery } from '@/features/teams/api';
import type { Workspace } from '@/features/workspaces/api';
import { useTranslateMessage } from '@/i18n/messages';
import { blankToNull } from '@/lib/form-values';
import { LIMITS } from '@/lib/limits';

import { type CreateProjectRequest, PROJECT_STATUSES, type Project, useCreateProject } from './api';
import { PROJECT_FORM_FIELDS, projectFormSchema, type ProjectFormValues } from './schemas';

const EMPTY: ProjectFormValues = {
  name: '',
  description: '',
  status: 'ACTIVE',
  startDate: '',
  dueDate: '',
  teamId: '',
};

function toCreateRequest(workspaceId: string, values: ProjectFormValues): CreateProjectRequest {
  return {
    workspaceId,
    name: values.name,
    description: blankToNull(values.description),
    status: values.status,
    startDate: values.startDate || null,
    dueDate: values.dueDate || null,
    teamId: values.teamId || null,
  };
}

interface CreateProjectModalProps {
  workspace: Pick<Workspace, 'id' | 'type'>;
  opened: boolean;
  onClose: () => void;
  onCreated: (project: Project) => void;
}

/**
 * Creates a project in a workspace (FR-021, AC-021): any member may, and becomes its owner and a MANAGER. A team can
 * be chosen in a TEAM workspace (teams are grouping only). `startDate ≤ dueDate` is checked here and by the server.
 */
export function CreateProjectModal({ workspace, opened, onClose, onCreated }: CreateProjectModalProps) {
  const { t } = useTranslation('project');
  const { t: tCommon } = useTranslation();
  const translate = useTranslateMessage();
  const create = useCreateProject();
  const isTeamWorkspace = workspace.type === 'TEAM';
  const teams = useQuery({ ...teamListQuery(workspace.id), enabled: opened && isTeamWorkspace });
  const [formError, setFormError] = useState<unknown>(null);
  const form = useForm<ProjectFormValues>({ resolver: zodResolver(projectFormSchema), defaultValues: EMPTY });
  const { errors } = form.formState;

  const close = () => {
    form.reset(EMPTY);
    setFormError(null);
    create.reset();
    onClose();
  };

  const onSubmit = form.handleSubmit((values) => {
    setFormError(null);
    create.mutate(toCreateRequest(workspace.id, values), {
      onSuccess: (project) => {
        form.reset(EMPTY);
        onCreated(project);
      },
      onError: (error) => {
        const shownAtFields = applyServerErrors(error, form.setError, PROJECT_FORM_FIELDS, {
          codes: { INVALID_SCHEDULE: 'dueDate', TEAM_NOT_IN_WORKSPACE: 'teamId' },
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
      size="lg"
      title={t('create.title')}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <form noValidate onSubmit={(event) => void onSubmit(event)}>
        <Stack gap="md">
          {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
          <Text size="sm">{t('create.ownerNote')}</Text>
          <TextInput
            label={t('form.name')}
            required
            data-autofocus
            error={translate(errors.name?.message)}
            {...form.register('name')}
          />
          <Textarea
            label={t('form.description')}
            description={t('form.descriptionHint', LIMITS)}
            autosize
            minRows={2}
            maxRows={6}
            error={translate(errors.description?.message)}
            {...form.register('description')}
          />
          <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="md">
            <Controller
              control={form.control}
              name="status"
              render={({ field }) => (
                <Select
                  ref={field.ref}
                  label={t('form.status')}
                  data={PROJECT_STATUSES.map((status) => ({ value: status, label: t(`status.${status}`) }))}
                  value={field.value}
                  onChange={(value) => {
                    const next = PROJECT_STATUSES.find((status) => status === value);
                    if (next) {
                      field.onChange(next);
                    }
                  }}
                  onBlur={field.onBlur}
                  allowDeselect={false}
                />
              )}
            />
            {isTeamWorkspace ? (
              teams.isError ? (
                <ErrorAlert error={teams.error} onRetry={() => void teams.refetch()} />
              ) : (
                <Controller
                  control={form.control}
                  name="teamId"
                  render={({ field, fieldState }) => (
                    <Select
                      ref={field.ref}
                      label={t('form.team')}
                      description={t('form.teamHint')}
                      data={[
                        { value: '', label: t('form.teamNone') },
                        ...(teams.data ?? []).map((team) => ({ value: team.id, label: team.name })),
                      ]}
                      value={field.value}
                      onChange={(value) => field.onChange(value ?? '')}
                      onBlur={field.onBlur}
                      allowDeselect={false}
                      disabled={!teams.data}
                      error={translate(fieldState.error?.message)}
                    />
                  )}
                />
              )
            ) : null}
          </SimpleGrid>
          <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="md">
            <TextInput
              type="date"
              label={t('form.startDate')}
              min={LIMITS.dateMin}
              max={LIMITS.dateMax}
              error={translate(errors.startDate?.message)}
              {...form.register('startDate')}
            />
            <TextInput
              type="date"
              label={t('form.dueDate')}
              min={LIMITS.dateMin}
              max={LIMITS.dateMax}
              error={translate(errors.dueDate?.message)}
              {...form.register('dueDate')}
            />
          </SimpleGrid>
          <Group justify="flex-end" gap="sm">
            <Button variant="default" onClick={close}>
              {tCommon('actions.cancel')}
            </Button>
            <Button type="submit" loading={create.isPending}>
              {t('create.submit')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
