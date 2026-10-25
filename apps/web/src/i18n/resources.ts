import type { AppLanguage } from './config';
import enCommon from './en/common.json';
import enErrors from './en/errors.json';
import enNav from './en/nav.json';
import enPages from './en/pages.json';
import koCommon from './ko/common.json';
import koErrors from './ko/errors.json';
import koNav from './ko/nav.json';
import koPages from './ko/pages.json';

export const defaultNS = 'common';

/** Korean is the source language: its JSON files define the key set (and the i18next key types). */
const ko = {
  common: koCommon,
  nav: koNav,
  pages: koPages,
  errors: koErrors,
};

/** `satisfies` makes tsc fail when English lacks a Korean key; tests/i18n/keys.test.ts also checks the reverse. */
const en = {
  common: enCommon,
  nav: enNav,
  pages: enPages,
  errors: enErrors,
} satisfies typeof ko;

export const resources = { ko, en } satisfies Record<AppLanguage, typeof ko>;

export type Namespace = keyof typeof ko;

export const namespaces = Object.keys(ko) as Namespace[];
