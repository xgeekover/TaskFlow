import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Select, SimpleGrid, Stack, Text, Textarea, TextInput } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useEffect, useMemo, useRef, useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { Section } from '@/components/Section';
import { teamListQuery } from '@/features/teams/api';
import { memberOptionLabel } from '@/features/workspaces/member-label';
import { useTranslateMessage } from '@/i18n/messages';
import { type ChangedFields, changedFields, hasChanges } from '@/lib/edit-base';
import { blankToNull } from '@/lib/form-values';
import { LIMITS } from '@/lib/limits';
import { notifySuccess } from '@/lib/notify';
import { useEditBase } from '@/lib/use-edit-base';

import {
  PROJECT_STATUSES,
  type Project,
  projectKeys,
  projectMembersQuery,
  refreshProject,
  type UpdateProjectRequest,
  useSetProjectArchived,
  useUpdateProject,
} from './api';
import { canManageProject } from './permissions';
import { PROJECT_FORM_FIELDS, projectFormSchema, type ProjectFormValues } from './schemas';

function formValues(project: Project): ProjectFormValues {
  return {
    name: project.name,
    description: project.description ?? '',
    status: project.status,
    startDate: project.startDate ?? '',
    dueDate: project.dueDate ?? '',
    teamId: project.teamId ?? '',
  };
}

function toUpdateRequest(version: number, changes: ChangedFields<ProjectFormValues>): UpdateProjectRequest {
  return {
    version,
    ...(changes.name === undefined ? {} : { name: changes.name }),
    ...(changes.description === undefined ? {} : { description: blankToNull(changes.description) }),
    ...(changes.status === undefined ? {} : { status: changes.status }),
    ...(changes.startDate === undefined ? {} : { startDate: changes.startDate || null }),
    ...(changes.dueDate === undefined ? {} : { dueDate: changes.dueDate || null }),
    ...(changes.teamId === undefined ? {} : { teamId: changes.teamId || null }),
  };
}

/** SCR-08 settings — shown to managers only (the tab is not offered to others). */
export function ProjectSettings({ project }: { project: Project }) {
  const { t } = useTranslation('project');

  return (
    <Stack gap="lg">
      <Section
        id="project-settings"
        title={t('settings.infoTitle')}
        description={project.archived ? t('settings.archivedHint') : undefined}
      >
        <ProjectDetailsForm project={project} />
      </Section>
      <Section id="project-owner" title={t('settings.ownerTitle')} description={t('settings.ownerDescription')}>
        <OwnerTransfer project={project} />
      </Section>
      <Section id="project-archive" title={t('settings.archiveTitle')} description={t('settings.archiveDescription')}>
        <ArchiveProject project={project} />
      </Section>
    </Stack>
  );
}

/**
 * Name, description, status, dates and team, saved with the project `version` (D-009, FR-024) — only what changed
 * is sent. A 409 loads the latest project and offers to re-apply or discard (FR-345).
 */
function ProjectDetailsForm({ project }: { project: Project }) {
  const { t } = useTranslation('project');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const update = useUpdateProject(project.id);
  const editable = canManageProject(project);
  const isTeamWorkspace = project.workspace.type === 'TEAM';
  const teams = useQuery({ ...teamListQuery(project.workspaceId), enabled: isTeamWorkspace });
  const [formError, setFormError] = useState<unknown>(null);
  const [conflictChanges, setConflictChanges] = useState<ChangedFields<ProjectFormValues> | null>(null);
  const form = useForm<ProjectFormValues>({
    resolver: zodResolver(projectFormSchema),
    defaultValues: formValues(project),
  });
  const { isDirty, errors } = form.formState;
  const server = useMemo(() => ({ version: project.version, values: formValues(project) }), [project]);
  const baseRef = useEditBase(server, isDirty, form.reset);

  const teamOptions = useMemo(() => {
    const options = [
      { value: '', label: t('form.teamNone') },
      ...(teams.data ?? []).map((team) => ({ value: team.id, label: team.name })),
    ];
    if (project.team && !options.some((option) => option.value === project.team?.id)) {
      options.push({ value: project.team.id, label: project.team.name });
    }
    return options;
  }, [teams.data, project.team, t]);

  const save = (version: number, changes: ChangedFields<ProjectFormValues>) => {
    setFormError(null);
    update.mutate(toUpdateRequest(version, changes), {
      onSuccess: (saved) => {
        const values = formValues(saved);
        baseRef.current = { version: saved.version, values };
        form.reset(values);
        setConflictChanges(null);
        notifySuccess(t('settings.saved'));
      },
      onError: (error) => {
        if (isApiError(error, 'VERSION_CONFLICT')) {
          void queryClient
            .refetchQueries({ queryKey: projectKeys.detail(project.id), exact: true })
            .catch(() => undefined)
            .then(() => setConflictChanges(changes));
          return;
        }
        setConflictChanges(null);
        if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
          void refreshProject(queryClient, project.id);
        }
        const shownAtFields = applyServerErrors(error, form.setError, PROJECT_FORM_FIELDS, {
          codes: { INVALID_SCHEDULE: 'dueDate', TEAM_NOT_IN_WORKSPACE: 'teamId' },
        });
        if (!shownAtFields) {
          setFormError(error);
        }
      },
    });
  };

  const submitValues = (values: ProjectFormValues) => {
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
    const values = formValues(project);
    baseRef.current = { version: project.version, values };
    form.reset(values);
    setConflictChanges(null);
  };

  const disabled = !editable;

  return (
    <>
      <form noValidate onSubmit={onSubmit}>
        <Stack gap="md">
          {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
          <TextInput
            label={t('form.name')}
            required
            disabled={disabled}
            error={translate(errors.name?.message)}
            {...form.register('name')}
          />
          <Textarea
            label={t('form.description')}
            description={t('form.descriptionHint', LIMITS)}
            autosize
            minRows={2}
            maxRows={8}
            disabled={disabled}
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
                  disabled={disabled}
                />
              )}
            />
            {isTeamWorkspace ? (
              <Controller
                control={form.control}
                name="teamId"
                render={({ field, fieldState }) => (
                  <Select
                    ref={field.ref}
                    label={t('form.team')}
                    description={t('form.teamHint')}
                    data={teamOptions}
                    value={field.value}
                    onChange={(value) => field.onChange(value ?? '')}
                    onBlur={field.onBlur}
                    allowDeselect={false}
                    disabled={disabled}
                    error={translate(fieldState.error?.message)}
                  />
                )}
              />
            ) : null}
          </SimpleGrid>
          <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="md">
            <TextInput
              type="date"
              label={t('form.startDate')}
              min={LIMITS.dateMin}
              max={LIMITS.dateMax}
              disabled={disabled}
              error={translate(errors.startDate?.message)}
              {...form.register('startDate')}
            />
            <TextInput
              type="date"
              label={t('form.dueDate')}
              min={LIMITS.dateMin}
              max={LIMITS.dateMax}
              disabled={disabled}
              error={translate(errors.dueDate?.message)}
              {...form.register('dueDate')}
            />
          </SimpleGrid>
          {editable ? (
            <Group>
              <Button type="submit" loading={update.isPending}>
                {tCommon('actions.save')}
              </Button>
            </Group>
          ) : null}
        </Stack>
      </form>
      <ConflictDialog
        opened={conflictChanges !== null}
        reapplying={update.isPending}
        onReapply={() => {
          if (conflictChanges) {
            save(project.version, conflictChanges);
          }
        }}
        onDiscard={discard}
        onClose={() => setConflictChanges(null)}
      />
    </>
  );
}

/**
 * Ownership transfer (FR-024, AC-035): the new owner must be an explicit MANAGER member (D-019b), so only they are
 * offered. The previous owner keeps the MANAGER role. Confirmed first; a refusal is shown in the dialog.
 */
function OwnerTransfer({ project }: { project: Project }) {
  const { t } = useTranslation('project');
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const members = useQuery(projectMembersQuery(project.id));
  const update = useUpdateProject(project.id);
  const [newOwnerId, setNewOwnerId] = useState<string | null>(null);
  // The project version the decision was based on travels with the confirmation (D-009).
  const [confirm, setConfirm] = useState<{ ownerId: string; version: number; open: boolean } | null>(null);
  const [pickError, setPickError] = useState<string | undefined>(undefined);
  const editable = canManageProject(project);
  const candidates = (members.data ?? []).filter(
    (member) => member.role === 'MANAGER' && member.userId !== project.ownerId,
  );
  const target = confirm ? (members.data ?? []).find((member) => member.userId === confirm.ownerId) : undefined;

  const transfer = async (ownerId: string, version: number) => {
    try {
      await update.mutateAsync({ version, ownerId });
    } catch (error) {
      if (isApiError(error, 'VERSION_CONFLICT')) {
        // The dialog now says the project changed elsewhere; confirming again uses the server's version.
        const latest = error.currentVersion ?? version;
        setConfirm((current) => (current ? { ...current, version: latest } : null));
      }
      // A member who stopped being a manager, or my role: show what is true now.
      await refreshProject(queryClient, project.id).catch(() => undefined);
      throw error;
    }
    setConfirm((current) => (current ? { ...current, open: false } : null));
    setNewOwnerId(null);
    notifySuccess(t('settings.transferred', { name: target?.displayName ?? '' }));
  };

  return (
    <Stack gap="md">
      <Text size="sm">{t('settings.currentOwner', { name: project.owner.displayName })}</Text>
      {members.isError ? <ErrorAlert error={members.error} onRetry={() => void members.refetch()} /> : null}
      {members.isSuccess && candidates.length === 0 ? (
        <Text size="sm">{t('settings.noCandidates')}</Text>
      ) : (
        <Group align="flex-end" gap="sm">
          <Select
            label={t('settings.newOwner')}
            description={t('settings.newOwnerHint')}
            data={candidates.map((member) => ({ value: member.userId, label: memberOptionLabel(member) }))}
            value={newOwnerId}
            onChange={(value) => {
              setNewOwnerId(value);
              setPickError(undefined);
            }}
            searchable
            disabled={!editable || !members.isSuccess}
            error={pickError}
            w={{ base: '100%', sm: 360 }}
          />
          <Button
            variant="default"
            disabled={!editable}
            onClick={() => {
              if (!newOwnerId) {
                setPickError(translate('validation:ownerRequired'));
                return;
              }
              setConfirm({ ownerId: newOwnerId, version: project.version, open: true });
            }}
          >
            {t('settings.transfer')}
          </Button>
        </Group>
      )}
      <ConfirmDialog
        opened={confirm?.open ?? false}
        targetKey={confirm?.ownerId ?? 'none'}
        title={t('settings.transferTitle')}
        confirmLabel={t('settings.transfer')}
        onClose={() => setConfirm((current) => (current ? { ...current, open: false } : null))}
        onConfirm={() => (confirm ? transfer(confirm.ownerId, confirm.version) : Promise.resolve())}
      >
        <Stack gap="xs">
          <Text fw={700}>{t('settings.transferConfirm', { name: target?.displayName ?? '' })}</Text>
          <Text size="sm">{t('settings.transferConsequences')}</Text>
        </Stack>
      </ConfirmDialog>
    </Stack>
  );
}

/**
 * Archive (MANAGER, FR-029): confirmed first; the project becomes read-only and leaves the default lists. Restoring
 * is offered by the "archived" banner at the top of the page.
 */
function ArchiveProject({ project }: { project: Project }) {
  const { t } = useTranslation('project');
  const queryClient = useQueryClient();
  const setArchived = useSetProjectArchived(project.id);
  const [opened, setOpened] = useState(false);
  // The project version the decision was based on (D-009); after a 409 the server's version.
  const [version, setVersion] = useState(project.version);
  // The archive button is replaced once archived; the section heading then takes the focus (NFR-083).
  const moveFocus = useRef(false);

  useEffect(() => {
    if (moveFocus.current && project.archived) {
      moveFocus.current = false;
      document.getElementById('project-archive-heading')?.focus();
    }
  }, [project.archived]);

  const archive = async () => {
    moveFocus.current = true;
    try {
      await setArchived.mutateAsync({ archive: true, version });
    } catch (error) {
      moveFocus.current = false;
      if (isApiError(error, 'VERSION_CONFLICT')) {
        setVersion(error.currentVersion ?? version);
      }
      await refreshProject(queryClient, project.id).catch(() => undefined);
      throw error;
    }
    setOpened(false);
    notifySuccess(t('settings.archived'));
  };

  return (
    <>
      {project.archived ? (
        <Text size="sm">{t('settings.restoreDescription')}</Text>
      ) : (
        <Group>
          <Button
            variant="outline"
            color="var(--tf-danger-outline)"
            onClick={() => {
              setVersion(project.version);
              setOpened(true);
            }}
          >
            {t('settings.archive')}
          </Button>
        </Group>
      )}
      <ConfirmDialog
        opened={opened}
        targetKey={project.id}
        title={t('settings.archiveTitle')}
        confirmLabel={t('settings.archiveSubmit')}
        danger
        onClose={() => setOpened(false)}
        onConfirm={archive}
      >
        <Stack gap="xs">
          <Text fw={700}>{t('settings.archiveConfirm', { name: project.name })}</Text>
          <Text size="sm">{t('settings.archiveDescription')}</Text>
        </Stack>
      </ConfirmDialog>
    </>
  );
}
