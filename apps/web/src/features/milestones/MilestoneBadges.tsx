import { Badge } from '@mantine/core';
import { useTranslation } from 'react-i18next';

import { DoneIcon, InProgressIcon } from '@/components/icons';

import type { MilestoneStatus } from './api';

/** A milestone's status as icon + translated text (D-023 OPEN/COMPLETED — never colour alone, NFR-084). */
export function MilestoneStatusBadge({ status }: { status: MilestoneStatus }) {
  const { t } = useTranslation('milestone');
  const Icon = status === 'COMPLETED' ? DoneIcon : InProgressIcon;
  return (
    <Badge variant="default" tt="none" leftSection={<Icon size={12} />}>
      {t(`status.${status}`)}
    </Badge>
  );
}
