import { Button, Group, Modal, Stack } from '@mantine/core';
import { type ReactNode, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import type { ErrorMessageOverrides } from '@/api/error-messages';

import { ErrorAlert } from './ErrorAlert';

interface ConfirmDialogProps {
  opened: boolean;
  /**
   * Identifies what is being confirmed (e.g. the member's id). The dialog body is keyed by it, so confirming another
   * target on the same screen starts from a fresh dialog — never one still showing the previous target's error or
   * progress (front-end rule: a risky confirmation for another target is a new dialog).
   */
  targetKey: string;
  title: string;
  /** What will happen, in plain words — the consequences, not just "are you sure?". */
  children: ReactNode;
  confirmLabel: string;
  /** Runs the action. Resolve when done (the caller closes the dialog); a rejection is shown in the dialog. */
  onConfirm: () => Promise<unknown>;
  onClose: () => void;
  /**
   * Where the focus goes after the action succeeded, when the control that opened the dialog goes away with it (a
   * removed member's row). By default the focus returns to that control if it is still there.
   */
  focusAfterSuccess?: () => HTMLElement | null;
  /** Destructive actions (removing, archiving) get a red confirm button, and the cancel button gets the first focus. */
  danger?: boolean;
  errorOverrides?: ErrorMessageOverrides;
}

/**
 * Confirmation before a risky action. The modal stays mounted and only `opened` changes; the body is the part keyed by
 * the target. The dialog returns the focus itself (NFR-083) instead of Mantine's delayed return, which could otherwise
 * move it back to a control that the action is about to remove.
 */
export function ConfirmDialog({ opened, targetKey, title, onClose, focusAfterSuccess, ...body }: ConfirmDialogProps) {
  const { t } = useTranslation();
  const opener = useRef<HTMLElement | null>(null);

  useEffect(() => {
    if (opened) {
      // Runs right after the dialog renders, before its focus trap moves the focus inside.
      opener.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    }
  }, [opened]);

  const focus = (target: HTMLElement | null) => {
    const element = target ?? opener.current;
    if (element?.isConnected) {
      element.focus();
    }
  };

  const close = () => {
    onClose();
    focus(null);
  };

  return (
    <Modal
      opened={opened}
      onClose={close}
      returnFocus={false}
      title={title}
      closeButtonProps={{ 'aria-label': t('actions.close') }}
    >
      <ConfirmBody
        key={targetKey}
        onCancel={close}
        onSucceeded={() => focus(focusAfterSuccess?.() ?? null)}
        {...body}
      />
    </Modal>
  );
}

interface ConfirmBodyProps extends Pick<
  ConfirmDialogProps,
  'children' | 'confirmLabel' | 'onConfirm' | 'danger' | 'errorOverrides'
> {
  onCancel: () => void;
  onSucceeded: () => void;
}

function ConfirmBody({
  children,
  confirmLabel,
  onConfirm,
  onCancel,
  onSucceeded,
  danger = false,
  errorOverrides,
}: ConfirmBodyProps) {
  const { t } = useTranslation();
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const confirm = () => {
    if (pending) {
      return;
    }
    setPending(true);
    setError(null);
    onConfirm()
      .then(onSucceeded, (reason: unknown) => setError(reason))
      .finally(() => setPending(false));
  };

  return (
    <Stack gap="md">
      {error ? <ErrorAlert error={error} overrides={errorOverrides} focusOnShow /> : null}
      {children}
      <Group justify="flex-end" gap="sm">
        <Button variant="default" onClick={onCancel} disabled={pending} data-autofocus={danger ? true : undefined}>
          {t('actions.cancel')}
        </Button>
        <Button
          // red.9: white text on the default red.7 is only 3.8:1; red.9 reaches 5.4:1 (NFR-085).
          color={danger ? 'red.9' : undefined}
          onClick={confirm}
          loading={pending}
          data-autofocus={danger ? undefined : true}
        >
          {confirmLabel}
        </Button>
      </Group>
    </Stack>
  );
}
