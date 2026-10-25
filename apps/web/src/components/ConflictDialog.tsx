import { Button, Group, Modal, Stack, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';

interface ConflictDialogProps {
  opened: boolean;
  /** Send my changes again on top of the latest version (FR-345 "내 변경 다시 적용"). */
  onReapply: () => void;
  /** Keep the latest version and drop my changes (FR-345 "버리기"). */
  onDiscard: () => void;
  /** Closing without choosing saves nothing; my edits stay in the form. */
  onClose: () => void;
  reapplying?: boolean;
}

/**
 * Shown after 409 `VERSION_CONFLICT` once the latest data has been fetched again (D-009). Nothing is saved until the
 * user chooses. Mantine's modal traps focus and returns it to the control that was focused before it opened (NFR-083).
 */
export function ConflictDialog({ opened, onReapply, onDiscard, onClose, reapplying = false }: ConflictDialogProps) {
  const { t } = useTranslation();

  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={t('conflict.title')}
      closeButtonProps={{ 'aria-label': t('actions.close') }}
    >
      <Stack gap="lg">
        <Text>{t('conflict.description')}</Text>
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onDiscard} disabled={reapplying}>
            {t('conflict.discard')}
          </Button>
          <Button onClick={onReapply} loading={reapplying} data-autofocus>
            {t('conflict.reapply')}
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}
