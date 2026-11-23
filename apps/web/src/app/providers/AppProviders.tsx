import { MantineProvider } from '@mantine/core';
import { DatesProvider } from '@mantine/dates';
import { Notifications } from '@mantine/notifications';
import { type QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ReactQueryDevtools } from '@tanstack/react-query-devtools';
import { type ReactNode, useState } from 'react';
import { I18nextProvider, useTranslation } from 'react-i18next';

import { toAppLanguage } from '@/i18n/config';
import { i18n } from '@/i18n/i18n';

import { colorSchemeManager } from './color-scheme';
import { DEFAULT_COLOR_SCHEME } from './color-scheme-config';
import { createQueryClient } from './query-client';
import { cssVariablesResolver, theme } from './theme';

interface AppProvidersProps {
  children: ReactNode;
  /** Tests pass a fresh client so cached data never leaks between test cases. */
  queryClient?: QueryClient;
  /** `'test'` disables Mantine transitions and portals (Mantine's own test mode). */
  env?: 'default' | 'test';
}

/**
 * Everything that must also wrap the router's error screens: i18n, theme, notifications, dates, server state. The
 * colour scheme is the one stored in this browser, dark when none is (D-121); index.html has already set it on `<html>`
 * before the first paint, and Mantine sets the same value again.
 */
export function AppProviders({ children, queryClient, env = 'default' }: AppProvidersProps) {
  const [defaultClient] = useState(createQueryClient);

  return (
    <I18nextProvider i18n={i18n}>
      <MantineProvider
        theme={theme}
        cssVariablesResolver={cssVariablesResolver}
        colorSchemeManager={colorSchemeManager}
        defaultColorScheme={DEFAULT_COLOR_SCHEME}
        env={env}
      >
        <LocalizedDatesProvider>
          <QueryClientProvider client={queryClient ?? defaultClient}>
            <Notifications position="top-right" />
            {children}
            <ReactQueryDevtools buttonPosition="bottom-left" />
          </QueryClientProvider>
        </LocalizedDatesProvider>
      </MantineProvider>
    </I18nextProvider>
  );
}

/** Mantine date pickers follow the UI language (dayjs locales are loaded in `@/i18n/i18n`). */
function LocalizedDatesProvider({ children }: { children: ReactNode }) {
  // `useTranslation` re-renders this provider whenever the language changes.
  const { i18n: activeI18n } = useTranslation();
  return (
    <DatesProvider settings={{ locale: toAppLanguage(activeI18n.resolvedLanguage) }}>{children}</DatesProvider>
  );
}
