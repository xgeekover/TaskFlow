import { Alert, Button, Stack, Text } from '@mantine/core';
import { type ReactNode, useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';

import type { ErrorMessageOverrides } from '@/api/error-messages';

import { AlertIcon } from './icons';
import { useErrorText } from './use-error-text';

interface ErrorAlertProps {
  /** Anything an API call threw. */
  error: unknown;
  overrides?: ErrorMessageOverrides;
  /** Offers a retry button (failed loads). */
  onRetry?: () => void;
  /**
   * Moves focus to the alert when it appears — for errors about a whole submitted form, which have no input to focus
   * (NFR-083). The alert is also announced (`role="alert"`).
   */
  focusOnShow?: boolean;
  /** What failed, above the reason (e.g. "Could not move 'X'"). */
  title?: string;
  /** Said after the reason (e.g. what the screen did about it). */
  children?: ReactNode;
  /** Offers a close button with this spoken name. */
  onClose?: () => void;
  closeLabel?: string;
}

/** An API error as text (never the server's developer `title`/`detail`), with the trace ID for unexpected errors. */
export function ErrorAlert({
  error,
  overrides,
  onRetry,
  focusOnShow = false,
  title,
  children,
  onClose,
  closeLabel,
}: ErrorAlertProps) {
  const { t } = useTranslation();
  const { t: tApi } = useTranslation('apiErrors');
  const errorText = useErrorText();
  const ref = useRef<HTMLDivElement>(null);
  const { message, traceId } = errorText(error, overrides);

  useEffect(() => {
    if (focusOnShow) {
      ref.current?.focus();
    }
  }, [focusOnShow, error]);

  return (
    <Alert
      ref={ref}
      tabIndex={-1}
      color="red"
      variant="light"
      icon={<AlertIcon />}
      withCloseButton={onClose !== undefined}
      onClose={onClose}
      closeButtonLabel={closeLabel ?? t('actions.close')}
    >
      <Stack gap={6} align="flex-start">
        {/* Not Mantine's `title`: that takes the alert colour, too faint on the light background (NFR-085). */}
        {title ? (
          <Text size="sm" fw={700}>
            {title}
          </Text>
        ) : null}
        <Text size="sm">{message}</Text>
        {children}
        {traceId ? (
          <Text size="xs" c="dimmed">
            {tApi('traceId', { traceId })}
          </Text>
        ) : null}
        {onRetry ? (
          <Button size="compact-sm" variant="default" onClick={onRetry}>
            {t('actions.retry')}
          </Button>
        ) : null}
      </Stack>
    </Alert>
  );
}
