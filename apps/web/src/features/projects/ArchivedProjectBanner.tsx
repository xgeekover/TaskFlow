import { Alert, Button, Group, Stack, Text } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';

import { ArchiveIcon } from '@/components/icons';
import { useErrorText } from '@/components/use-error-text';
import { useFormatters } from '@/features/account/use-formatters';
import { notifyError, notifySuccess } from '@/lib/notify';

import { type Project, refreshProject, useSetProjectArchived } from './api';
import { isProjectManager } from './permissions';

/**
 * "Archived (read-only)" (SCR-08, D-018): shown to everyone on an archived project; managers can restore it here.
 * A refused restore (newer version, role changed) reloads the project and says why.
 */
export function ArchivedProjectBanner({ project }: { project: Project }) {
  const { t } = useTranslation('project');
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const { dateTime } = useFormatters();
  const setArchived = useSetProjectArchived(project.id);

  return (
    <Alert color="gray" variant="light" icon={<ArchiveIcon />}>
      <Group justify="space-between" align="center" gap="sm">
        <Stack gap={2}>
          <Text size="sm" fw={700}>
            {t('detail.archivedBanner')}
          </Text>
          {project.archivedAt ? (
            <Text size="sm">{t('detail.archivedAt', { time: dateTime(project.archivedAt) })}</Text>
          ) : null}
        </Stack>
        {isProjectManager(project) ? (
          <Button
            variant="default"
            loading={setArchived.isPending}
            onClick={() =>
              setArchived.mutate(
                { archive: false, version: project.version },
                {
                  onSuccess: () => notifySuccess(t('detail.restored')),
                  onError: (error) => {
                    void refreshProject(queryClient, project.id);
                    notifyError(errorText(error).message);
                  },
                },
              )
            }
          >
            {t('detail.restore')}
          </Button>
        ) : null}
      </Group>
    </Alert>
  );
}
