import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Modal, Stack, Textarea, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { type Project, refreshProject } from '@/features/projects/api';
import { useTranslateMessage } from '@/i18n/messages';
import { blankToNull } from '@/lib/form-values';
import { LIMITS } from '@/lib/limits';

import { type Milestone, type UpdateMilestoneRequest, useCreateMilestone, useUpdateMilestone } from './api';
import { MILESTONE_FORM_FIELDS, milestoneFormSchema, type MilestoneFormValues } from './schemas';

/** What an edit changes (the body of `updateMilestone` without its `version`). */
export type MilestoneChanges = Omit<UpdateMilestoneRequest, 'version'>;

interface MilestoneFormModalProps {
  opened: boolean;
  onClose: () => void;
  project: Project;
  /** The milestone being edited, or `null` to create one. */
  milestone: Milestone | null;
  /** Every opening starts from a fresh form, made from the milestone as it was then. */
  sessionKey: number;
  /** Someone saved the milestone first (409): the changes to offer again on top of the latest version (D-009). */
  onConflict: (milestoneId: string, changes: MilestoneChanges) => void;
  onSaved: (milestone: Milestone, created: boolean) => void;
}

/** Creating (FR-121 — name and due date required, always OPEN) or editing (FR-122) a milestone. */
export function MilestoneFormModal({
  opened,
  onClose,
  project,
  milestone,
  sessionKey,
  onConflict,
  onSaved,
}: MilestoneFormModalProps) {
  const { t } = useTranslation('milestone');
  const { t: tCommon } = useTranslation();

  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={milestone ? t('form.editTitle') : t('form.createTitle')}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <MilestoneForm
        key={sessionKey}
        project={project}
        milestone={milestone}
        onCancel={onClose}
        onConflict={onConflict}
        onSaved={onSaved}
      />
    </Modal>
  );
}

function initialValues(milestone: Milestone | null): MilestoneFormValues {
  return {
    name: milestone?.name ?? '',
    dueDate: milestone?.dueDate ?? '',
    description: milestone?.description ?? '',
  };
}

/** Only what changed is sent; an emptied description is `null` (clears it). */
function changesOf(values: MilestoneFormValues, start: MilestoneFormValues): MilestoneChanges {
  return {
    ...(values.name === start.name ? {} : { name: values.name }),
    ...(values.dueDate === start.dueDate ? {} : { dueDate: values.dueDate }),
    ...(values.description === start.description ? {} : { description: blankToNull(values.description) }),
  };
}

interface MilestoneFormProps {
  project: Project;
  milestone: Milestone | null;
  onCancel: () => void;
  onConflict: (milestoneId: string, changes: MilestoneChanges) => void;
  onSaved: (milestone: Milestone, created: boolean) => void;
}

function MilestoneForm({ project, milestone, onCancel, onConflict, onSaved }: MilestoneFormProps) {
  const { t } = useTranslation('milestone');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const create = useCreateMilestone(project.id);
  const update = useUpdateMilestone(project.id);
  const [formError, setFormError] = useState<unknown>(null);
  // The edit started from this version and these values (D-009): a newer milestone is a conflict, not overwritten.
  const [start] = useState(() => ({ version: milestone?.version ?? 0, values: initialValues(milestone) }));
  const form = useForm<MilestoneFormValues>({ resolver: zodResolver(milestoneFormSchema), defaultValues: start.values });
  const { errors } = form.formState;

  const refused = (error: unknown, changes: MilestoneChanges | null) => {
    if (milestone && changes && isApiError(error, 'VERSION_CONFLICT')) {
      onConflict(milestone.id, changes);
      return;
    }
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, project.id);
    }
    if (!applyServerErrors(error, form.setError, MILESTONE_FORM_FIELDS)) {
      setFormError(error);
    }
  };

  const submit = form.handleSubmit((values) => {
    setFormError(null);
    if (!milestone) {
      create.mutate(
        { name: values.name, dueDate: values.dueDate, description: blankToNull(values.description) },
        { onSuccess: (saved) => onSaved(saved, true), onError: (error) => refused(error, null) },
      );
      return;
    }
    const changes = changesOf(values, start.values);
    if (Object.keys(changes).length === 0) {
      onCancel();
      return;
    }
    update.mutate(
      { milestoneId: milestone.id, body: { version: start.version, ...changes } },
      { onSuccess: (saved) => onSaved(saved, false), onError: (error) => refused(error, changes) },
    );
  });

  const pending = create.isPending || update.isPending;

  return (
    <form noValidate onSubmit={(event) => void submit(event)}>
      <Stack gap="md">
        {formError ? (
          <ErrorAlert
            error={formError}
            overrides={{ LIMIT_EXCEEDED: 'milestone:list.limitExceeded' }}
            focusOnShow
          />
        ) : null}
        <TextInput
          label={t('form.name')}
          required
          data-autofocus
          error={translate(errors.name?.message)}
          {...form.register('name')}
        />
        <TextInput
          type="date"
          label={t('form.dueDate')}
          description={t('form.dueDateHint')}
          required
          min={LIMITS.dateMin}
          max={LIMITS.dateMax}
          error={translate(errors.dueDate?.message)}
          {...form.register('dueDate')}
        />
        <Textarea
          label={t('form.description')}
          description={t('form.descriptionHint', LIMITS)}
          autosize
          minRows={2}
          maxRows={10}
          error={translate(errors.description?.message)}
          {...form.register('description')}
        />
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onCancel} disabled={pending}>
            {tCommon('actions.cancel')}
          </Button>
          <Button type="submit" loading={pending}>
            {milestone ? tCommon('actions.save') : t('form.submitCreate')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
