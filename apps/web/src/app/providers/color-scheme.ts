import { localStorageColorSchemeManager } from '@mantine/core';

import { COLOR_SCHEME_STORAGE_KEY } from './color-scheme-config';

/**
 * Mantine keeps the scheme in localStorage under the app's key (D-121) and follows a change made in another tab (its
 * `storage` listener). Created once: MantineProvider subscribes to the manager it is given, so a manager created on
 * every render would subscribe again each time.
 */
export const colorSchemeManager = localStorageColorSchemeManager({ key: COLOR_SCHEME_STORAGE_KEY });
