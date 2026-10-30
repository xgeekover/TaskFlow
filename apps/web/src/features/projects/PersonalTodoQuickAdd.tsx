import { Anchor, Button, Paper, Skeleton, Stack, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { ErrorAlert } from '@/components/ErrorAlert';
import { useErrorText } from '@/components/use-error-text';
import { QuickAddTask } from '@/features/tasks/QuickAddTask';
import { notifyError, notifySuccess } from '@/lib/notify';

import { defaultProjectQuery, useCreateProject } from './api';
import { projectPath } from './paths';

/**
 * "My to-dos" in the personal workspace (FR-042, US-021): a quick add box writing into the default project created at
 * sign-up ("내 할 일"/"My Tasks" — FR-001, FR-328). The contract does not mark that project, so it is the oldest active
 * project of the personal workspace. When there is none (an account from before the sign-up chain created it, or it
 * was archived), the user can create it here, named in the current UI language.
 */
export function PersonalTodoQuickAdd({ workspaceId }: { workspaceId: string }) {
  const { t } = useTranslation('project');
  const errorText = useErrorText();
  const defaultProject = useQuery(defaultProjectQuery(workspaceId));
  const create = useCreateProject();

  const createDefault = () => {
    const name = t('personalTodo.defaultName');
    create.mutate(
      { workspaceId, name },
      {
        onSuccess: (project) => notifySuccess(t('personalTodo.created', { name: project.name })),
        onError: (error) => notifyError(errorText(error).message),
      },
    );
  };

  return (
    <Paper component="section" aria-labelledby="personal-todo-heading" withBorder p="lg">
      <Stack gap="sm">
        <Title order={2} size="h4" id="personal-todo-heading">
          {t('personalTodo.title')}
        </Title>
        {defaultProject.isPending ? (
          <Skeleton height={64} aria-hidden="true" />
        ) : defaultProject.isError ? (
          <ErrorAlert error={defaultProject.error} onRetry={() => void defaultProject.refetch()} />
        ) : defaultProject.data ? (
          <>
            <Text size="sm">{t('personalTodo.description', { project: defaultProject.data.name })}</Text>
            <QuickAddTask projectId={defaultProject.data.id} />
            <Anchor component={Link} to={projectPath(defaultProject.data.id)} size="sm">
              {t('personalTodo.open')}
            </Anchor>
          </>
        ) : (
          <Stack gap="xs" align="flex-start">
            <Text fw={700}>{t('personalTodo.missingTitle')}</Text>
            <Text size="sm">{t('personalTodo.missingDescription')}</Text>
            <Button variant="light" onClick={createDefault} loading={create.isPending}>
              {t('personalTodo.createDefault')}
            </Button>
          </Stack>
        )}
      </Stack>
    </Paper>
  );
}
