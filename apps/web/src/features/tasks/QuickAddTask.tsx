import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Stack, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import type { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useSignedInUser } from '@/features/auth/session';
import { refreshProject } from '@/features/projects/api';
import { useTranslateMessage } from '@/i18n/messages';
import { notifySuccess } from '@/lib/notify';

import { type Task, useCreateTask } from './api';
import { quickAddSchema } from './schemas';

type QuickAddValues = z.infer<typeof quickAddSchema>;

interface QuickAddTaskProps {
  projectId: string;
  /** Called after each to-do is created (the input is already cleared and focused again). */
  onAdded?: (task: Task) => void;
}

/**
 * Personal to-do quick add (FR-042, AC-041): type a title and press Enter. The task is created in the given personal
 * project with me as the assignee — the screen fills it in, the server does not (A-18). Afterwards the input is empty
 * and keeps the focus, so the next to-do can be typed at once.
 */
export function QuickAddTask({ projectId, onAdded }: QuickAddTaskProps) {
  const { t } = useTranslation('task');
  const me = useSignedInUser();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const create = useCreateTask(projectId);
  const [formError, setFormError] = useState<unknown>(null);
  const form = useForm<QuickAddValues>({ resolver: zodResolver(quickAddSchema), defaultValues: { title: '' } });

  const onSubmit = form.handleSubmit(({ title }) => {
    if (create.isPending) {
      return;
    }
    setFormError(null);
    create.mutate(
      { title, assigneeId: me.id },
      {
        onSuccess: (task) => {
          form.reset({ title: '' });
          form.setFocus('title');
          notifySuccess(t('quickAdd.success', { title: task.title }));
          onAdded?.(task);
        },
        onError: (error) => {
          if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
            void refreshProject(queryClient, projectId);
          }
          if (!applyServerErrors(error, form.setError, ['title'])) {
            setFormError(error);
          }
        },
      },
    );
  });

  return (
    <form noValidate onSubmit={(event) => void onSubmit(event)}>
      <Stack gap="xs">
        <TextInput
          label={t('quickAdd.label')}
          description={t('quickAdd.hint')}
          placeholder={t('quickAdd.placeholder')}
          autoComplete="off"
          error={translate(form.formState.errors.title?.message)}
          // The button sits next to the input itself, so label, hint and error still line up with the input.
          inputContainer={(input) => (
            <Group gap="sm" wrap="nowrap" align="flex-start">
              <div style={{ flex: 1 }}>{input}</div>
              <Button type="submit" loading={create.isPending}>
                {t('quickAdd.submit')}
              </Button>
            </Group>
          )}
          {...form.register('title')}
        />
        {formError ? (
          <ErrorAlert
            error={formError}
            // A title alone cannot fill the project's required custom fields (D-021): the full form can.
            overrides={{ CUSTOM_FIELD_REQUIRED: 'task:quickAdd.requiredFields' }}
            focusOnShow
          />
        ) : null}
      </Stack>
    </form>
  );
}
