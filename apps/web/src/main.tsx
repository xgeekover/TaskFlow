import '@mantine/core/styles.css';
import '@mantine/dates/styles.css';
import '@mantine/notifications/styles.css';
import './app/global.css';

import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { RouterProvider } from 'react-router/dom';

import { installChunkReloadHandler } from '@/app/chunk-reload';
import { AppProviders } from '@/app/providers/AppProviders';
import { router } from '@/app/router/router';

installChunkReloadHandler();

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
