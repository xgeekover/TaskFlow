import { Button, Select, Skeleton, Stack, Text, VisuallyHidden } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { useLocation, useNavigate } from 'react-router';

import { rememberWorkspaceId, switchWorkspacePath, useCurrentWorkspace } from './current-workspace';
import { workspaceDisplayName } from './permissions';

interface WorkspaceSwitcherProps {
  /** Called after a workspace is chosen (closes the collapsed mobile navigation). */
  onNavigate: () => void;
}

/**
 * Chooses the current workspace (FR-011, AC-013). Options are grouped as "Personal" / "Team" in text, not by colour.
 * Mantine's combobox works with the keyboard: arrows move, Enter chooses, Escape closes, typing filters.
 */
export function WorkspaceSwitcher({ onNavigate }: WorkspaceSwitcherProps) {
  const { t } = useTranslation('workspace');
  const { t: tCommon } = useTranslation();
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const { currentId, urlWorkspaceId, workspaces } = useCurrentWorkspace();

  if (workspaces.isPending) {
    return (
      <div role="status">
        <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
        <Skeleton height={56} aria-hidden="true" />
      </div>
    );
  }
  if (workspaces.isError) {
    return (
      <Stack gap={4} align="flex-start">
        <Text size="sm">{t('switcher.loadFailed')}</Text>
        <Button size="compact-sm" variant="default" onClick={() => void workspaces.refetch()}>
          {tCommon('actions.retry')}
        </Button>
      </Stack>
    );
  }

  const toOption = (workspace: (typeof workspaces.data)[number]) => ({
    value: workspace.id,
    label: workspaceDisplayName(workspace, t),
  });
  const groups = [
    { group: t('switcher.personalGroup'), items: workspaces.data.filter((w) => w.type === 'PERSONAL').map(toOption) },
    { group: t('switcher.teamGroup'), items: workspaces.data.filter((w) => w.type === 'TEAM').map(toOption) },
  ].filter((group) => group.items.length > 0);

  return (
    <Select
      label={t('switcher.label')}
      data={groups}
      value={currentId}
      allowDeselect={false}
      searchable
      openOnFocus={false}
      nothingFoundMessage={t('switcher.nothingFound')}
      onChange={(workspaceId) => {
        if (!workspaceId || workspaceId === currentId) {
          return;
        }
        rememberWorkspaceId(workspaceId);
        void navigate(switchWorkspacePath(pathname, urlWorkspaceId, workspaceId));
        onNavigate();
      }}
    />
  );
}
