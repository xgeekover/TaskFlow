import type { defaultNS, resources } from './resources';

// Typed translation keys: `t('missing.key')` is a compile error.
declare module 'i18next' {
  interface CustomTypeOptions {
    defaultNS: typeof defaultNS;
    resources: (typeof resources)['ko'];
  }
}
