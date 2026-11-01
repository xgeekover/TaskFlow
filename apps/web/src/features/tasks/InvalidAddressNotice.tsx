import { Alert, Button, Stack, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';

import { InfoIcon } from '@/components/icons';

import type { CheckedParam } from './view-search';

interface InvalidAddressNoticeProps {
  /** The conditions whose value the server would refuse (or did — 400). */
  invalid: readonly CheckedParam[];
  /** Removes just those from the address; the other conditions stay. */
  onRestore: () => void;
}

/**
 * A hand-edited address with values that cannot be sent (SCR-09: "400 → 기본값으로 복구 안내"): which conditions are
 * wrong, by name, and the way back to their defaults. Nothing is listed until then — no guess at what was meant.
 */
export function InvalidAddressNotice({ invalid, onRestore }: InvalidAddressNoticeProps) {
  const { t } = useTranslation('task');
  const names = invalid.map((name) => t(`listView.param.${name}`)).join(', ');

  return (
    <Alert color="yellow" variant="light" icon={<InfoIcon />}>
      <Stack gap="xs" align="flex-start">
        <Text size="sm" fw={700}>
          {t('listView.invalidTitle')}
        </Text>
        <Text size="sm">{t('listView.invalidDescription', { names })}</Text>
        <Button variant="default" onClick={onRestore}>
          {t('listView.restoreDefaults')}
        </Button>
      </Stack>
    </Alert>
  );
}
