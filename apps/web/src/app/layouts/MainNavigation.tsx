import { Box, Divider, NavLink, Stack } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link, matchPath, useLocation } from 'react-router';

import { useSignedInUser } from '@/features/auth/session';
import { wikiPath } from '@/features/wiki/paths';
import { useCurrentWorkspace, workspaceProjectsPath } from '@/features/workspaces/current-workspace';
import { WorkspaceSwitcher } from '@/features/workspaces/WorkspaceSwitcher';

type NavLabelKey =
  | 'dashboard'
  | 'myTasks'
  | 'projects'
  | 'wiki'
  | 'workspaces'
  | 'notifications'
  | 'settings'
  | 'admin';

interface NavItem {
  to: string;
  labelKey: NavLabelKey;
  /** Route patterns that belong to this section (`end` matching unless they end in `/*`). */
  sections: readonly string[];
}

function navItems(currentWorkspaceId: string, systemAdmin: boolean): NavItem[] {
  const items: NavItem[] = [
    { to: '/', labelKey: 'dashboard', sections: ['/'] },
    { to: '/my-tasks', labelKey: 'myTasks', sections: ['/my-tasks/*'] },
    {
      // Projects belong to a workspace: the link follows the current one (FR-011, A-14).
      to: workspaceProjectsPath(currentWorkspaceId),
      labelKey: 'projects',
      sections: ['/projects/*', '/workspaces/:workspaceId/projects/*', '/tasks/*'],
    },
    {
      // Every workspace has a wiki (FR-349); like projects, the link follows the current workspace.
      to: wikiPath(currentWorkspaceId),
      labelKey: 'wiki',
      sections: ['/workspaces/:workspaceId/wiki/*'],
    },
    { to: '/workspaces', labelKey: 'workspaces', sections: ['/workspaces', '/workspaces/:workspaceId'] },
    { to: '/notifications', labelKey: 'notifications', sections: ['/notifications/*'] },
    { to: '/settings', labelKey: 'settings', sections: ['/settings/*'] },
  ];
  // System administration (D-147) only for system administrators; for anyone else `/admin` is "not found".
  return systemAdmin ? [...items, { to: '/admin', labelKey: 'admin', sections: ['/admin/*'] }] : items;
}

interface MainNavigationProps {
  /** Called after a link is chosen (closes the collapsed mobile navigation). */
  onNavigate: () => void;
}

export function MainNavigation({ onNavigate }: MainNavigationProps) {
  const { t } = useTranslation('nav');
  const { pathname } = useLocation();
  const { currentId } = useCurrentWorkspace();
  const { systemAdmin } = useSignedInUser();

  return (
    <Stack gap="sm">
      <WorkspaceSwitcher onNavigate={onNavigate} />
      <Divider />
      <Box component="ul" m={0} p={0} style={{ listStyle: 'none' }}>
        {navItems(currentId, systemAdmin).map((item) => (
          <li key={item.labelKey}>
            <MainNavLink
              to={item.to}
              active={item.sections.some((pattern) => matchPath(pattern, pathname) !== null)}
              label={t(`items.${item.labelKey}`)}
              onNavigate={onNavigate}
            />
          </li>
        ))}
      </Box>
    </Stack>
  );
}

interface MainNavLinkProps {
  to: string;
  active: boolean;
  label: string;
  onNavigate: () => void;
}

/**
 * The current section is marked three ways, never by colour alone:
 * `aria-current="page"` for assistive technology, a bold label and a bar on the inline-start edge.
 */
function MainNavLink({ to, active, label, onNavigate }: MainNavLinkProps) {
  return (
    <NavLink
      component={Link}
      to={to}
      label={label}
      active={active}
      aria-current={active ? 'page' : undefined}
      onClick={onNavigate}
      fw={active ? 700 : 500}
      styles={{
        root: {
          borderInlineStart: `4px solid ${active ? 'var(--mantine-primary-color-filled)' : 'transparent'}`,
          borderRadius: 'var(--mantine-radius-sm)',
        },
      }}
    />
  );
}
