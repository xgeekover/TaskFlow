import type { AppLanguage } from './config';
import enActivity from './en/activity.json';
import enAdmin from './en/admin.json';
import enApiErrors from './en/apiErrors.json';
import enAttachment from './en/attachment.json';
import enAuth from './en/auth.json';
import enComment from './en/comment.json';
import enCommon from './en/common.json';
import enCustomField from './en/customField.json';
import enDashboard from './en/dashboard.json';
import enDependency from './en/dependency.json';
import enErrors from './en/errors.json';
import enMilestone from './en/milestone.json';
import enNav from './en/nav.json';
import enNotification from './en/notification.json';
import enPages from './en/pages.json';
import enProject from './en/project.json';
import enSettings from './en/settings.json';
import enTask from './en/task.json';
import enTeam from './en/team.json';
import enTimeline from './en/timeline.json';
import enValidation from './en/validation.json';
import enWorkflow from './en/workflow.json';
import enWiki from './en/wiki.json';
import enWorkspace from './en/workspace.json';
import koActivity from './ko/activity.json';
import koAdmin from './ko/admin.json';
import koApiErrors from './ko/apiErrors.json';
import koAttachment from './ko/attachment.json';
import koAuth from './ko/auth.json';
import koComment from './ko/comment.json';
import koCommon from './ko/common.json';
import koCustomField from './ko/customField.json';
import koDashboard from './ko/dashboard.json';
import koDependency from './ko/dependency.json';
import koErrors from './ko/errors.json';
import koMilestone from './ko/milestone.json';
import koNav from './ko/nav.json';
import koNotification from './ko/notification.json';
import koPages from './ko/pages.json';
import koProject from './ko/project.json';
import koSettings from './ko/settings.json';
import koTask from './ko/task.json';
import koTeam from './ko/team.json';
import koTimeline from './ko/timeline.json';
import koValidation from './ko/validation.json';
import koWorkflow from './ko/workflow.json';
import koWiki from './ko/wiki.json';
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
  project: koProject,
  task: koTask,
  team: koTeam,
  workflow: koWorkflow,
  customField: koCustomField,
  timeline: koTimeline,
  milestone: koMilestone,
  dependency: koDependency,
  comment: koComment,
  attachment: koAttachment,
  activity: koActivity,
  notification: koNotification,
  dashboard: koDashboard,
  wiki: koWiki,
  admin: koAdmin,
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
  project: enProject,
  task: enTask,
  team: enTeam,
  workflow: enWorkflow,
  customField: enCustomField,
  timeline: enTimeline,
  milestone: enMilestone,
  dependency: enDependency,
  comment: enComment,
  attachment: enAttachment,
  activity: enActivity,
  notification: enNotification,
  dashboard: enDashboard,
  wiki: enWiki,
  admin: enAdmin,
} satisfies typeof ko;

export const resources = { ko, en } satisfies Record<AppLanguage, typeof ko>;

export type Namespace = keyof typeof ko;

export const namespaces = Object.keys(ko) as Namespace[];
