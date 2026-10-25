import type { AppLanguage } from './config';
import enApiErrors from './en/apiErrors.json';
import enAuth from './en/auth.json';
import enCommon from './en/common.json';
import enErrors from './en/errors.json';
import enNav from './en/nav.json';
import enPages from './en/pages.json';
import enSettings from './en/settings.json';
import enValidation from './en/validation.json';
import enWorkspace from './en/workspace.json';
import koApiErrors from './ko/apiErrors.json';
import koAuth from './ko/auth.json';
import koCommon from './ko/common.json';
import koErrors from './ko/errors.json';
import koNav from './ko/nav.json';
import koPages from './ko/pages.json';
import koSettings from './ko/settings.json';
import koValidation from './ko/validation.json';
import koWorkspace from './ko/workspace.json';

export const defaultNS = 'common';

/** Korean is the source language: its JSON files define the key set (and the i18next key types). */
const ko = {
  common: koCommon,
  nav: koNav,
  pages: koPages,
  errors: koErrors,
  apiErrors: koApiErrors,
  validation: koValidation,
  auth: koAuth,
  workspace: koWorkspace,
  settings: koSettings,
};

/** `satisfies` makes tsc fail when English lacks a Korean key; tests/i18n/keys.test.ts also checks the reverse. */
const en = {
  common: enCommon,
  nav: enNav,
  pages: enPages,
  errors: enErrors,
  apiErrors: enApiErrors,
  validation: enValidation,
  auth: enAuth,
  workspace: enWorkspace,
  settings: enSettings,
} satisfies typeof ko;

export const resources = { ko, en } satisfies Record<AppLanguage, typeof ko>;

export type Namespace = keyof typeof ko;

export const namespaces = Object.keys(ko) as Namespace[];
