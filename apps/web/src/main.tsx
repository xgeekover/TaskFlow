import '@mantine/core/styles.css';
import '@mantine/dates/styles.css';
import '@mantine/notifications/styles.css';
import './app/global.css';

import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { RouterProvider } from 'react-router/dom';

import { api } from '@/api/client';
import { installChunkReloadHandler } from '@/app/chunk-reload';
import { AppProviders } from '@/app/providers/AppProviders';
import { router } from '@/app/router/router';

installChunkReloadHandler();

// Start-up CSRF bootstrap (contract `getCsrfToken`). If it fails (API not up yet) the transport fetches a token
// on demand before the first state-changing request.
void api.csrf.refresh().catch(() => undefined);

const rootElement = document.getElementById('root');
if (!rootElement) {
  throw new Error('index.html must contain an element with id "root".');
}

createRoot(rootElement).render(
  <StrictMode>
    <AppProviders>
      <RouterProvider router={router} />
    </AppProviders>
  </StrictMode>,
);
