import { Box, NavLink } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link, useMatch } from 'react-router';

const NAV_ITEMS = [
  { to: '/', labelKey: 'dashboard', end: true },
  { to: '/my-tasks', labelKey: 'myTasks', end: false },
  { to: '/workspaces', labelKey: 'workspaces', end: false },
  { to: '/projects', labelKey: 'projects', end: false },
  { to: '/notifications', labelKey: 'notifications', end: false },
  { to: '/settings', labelKey: 'settings', end: false },
] as const;

interface MainNavigationProps {
  /** Called after a link is chosen (closes the collapsed mobile navigation). */
  onNavigate: () => void;
}

export function MainNavigation({ onNavigate }: MainNavigationProps) {
  const { t } = useTranslation('nav');

  return (
    <Box component="ul" m={0} p={0} style={{ listStyle: 'none' }}>
      {NAV_ITEMS.map((item) => (
        <li key={item.to}>
          <MainNavLink to={item.to} end={item.end} label={t(`items.${item.labelKey}`)} onNavigate={onNavigate} />
        </li>
      ))}
    </Box>
  );
}

interface MainNavLinkProps {
  to: string;
  end: boolean;
  label: string;
  onNavigate: () => void;
}

/**
 * The current section is marked three ways, never by colour alone:
 * `aria-current="page"` for assistive technology, a bold label and a bar on the inline-start edge.
 */
function MainNavLink({ to, end, label, onNavigate }: MainNavLinkProps) {
  const active = useMatch({ path: to, end }) !== null;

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
