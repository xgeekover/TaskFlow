import { useCallback } from 'react';

import { describeError, type ErrorMessageOverrides } from '@/api/error-messages';
import type { ErrorCode } from '@/api/errors';
import { useFormatters } from '@/features/account/use-formatters';
import { useTranslateMessage } from '@/i18n/messages';

export interface ErrorText {
  /** Localized, ready to show. Never the server's `title`/`detail`. */
  message: string;
  /** Present for unexpected errors only (shown so it can be reported). */
  traceId: string | null;
  code: ErrorCode | null;
}

/** Localized text for an error thrown by an API call (or a network failure). */
export function useErrorText(): (error: unknown, overrides?: ErrorMessageOverrides) => ErrorText {
  const translate = useTranslateMessage();
  const { time } = useFormatters();
  return useCallback(
    (error, overrides) => {
      const description = describeError(error, overrides);
      const values = description.retryAt ? { time: time(description.retryAt) } : undefined;
      return {
        message: translate(description.message, values) ?? '',
        traceId: description.traceId,
        code: description.code,
      };
    },
    [translate, time],
  );
}
