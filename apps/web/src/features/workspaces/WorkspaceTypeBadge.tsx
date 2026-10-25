import { Badge } from '@mantine/core';
import { useTranslation } from 'react-i18next';

import { TeamIcon, UserIcon } from '@/components/icons';

import type { WorkspaceType } from './api';

/**
 * The workspace type as icon + text, so it never depends on colour (NFR-084, E2E-03). The `default` variant keeps
 * dark text on a light background (contrast, NFR-085).
 */
export function WorkspaceTypeBadge({ type }: { type: WorkspaceType }) {
  const { t } = useTranslation('workspace');

  return (
    <Badge
      variant="default"
      tt="none"
      leftSection={type === 'PERSONAL' ? <UserIcon size={12} /> : <TeamIcon size={12} />}
    >
      {t(`type.${type}`)}
    </Badge>
  );
}
