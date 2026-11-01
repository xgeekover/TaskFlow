import { Anchor, Group } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { PROJECT_VIEWS, type ProjectView, projectViewPath } from './paths';

const VIEW_LABELS = {
  list: 'detail.viewList',
  board: 'detail.viewBoard',
  timeline: 'detail.viewTimeline',
  milestones: 'detail.viewMilestones',
  fields: 'detail.viewFields',
} as const satisfies Record<ProjectView, string>;

interface ProjectViewNavProps {
  projectId: string;
  /** The view on screen; none on the project screen itself, the hub of the views (SCR-08). */
  current?: ProjectView;
}

/**
 * The views of one project — task list, board, timeline, milestones, custom field settings — as plain links in a named
 * navigation landmark, so they work with the keyboard and are listed by screen readers. The view on screen is marked
 * `aria-current="page"` (read out as "current page") and set in bold and underlined, never told apart by colour alone
 * (NFR-084). Every project screen shows the same navigation in the same place, under its title.
 */
export function ProjectViewNav({ projectId, current }: ProjectViewNavProps) {
  const { t } = useTranslation('project');

  return (
    <nav aria-label={t('detail.views')}>
      <Group component="ul" gap="md" m={0} p={0} style={{ listStyle: 'none' }}>
        {PROJECT_VIEWS.map((view) => {
          const isCurrent = view === current;
          return (
            <li key={view}>
              <Anchor
                component={Link}
                to={projectViewPath(projectId, view)}
                size="sm"
                aria-current={isCurrent ? 'page' : undefined}
                fw={isCurrent ? 700 : undefined}
                underline={isCurrent ? 'always' : 'hover'}
              >
                {t(VIEW_LABELS[view])}
              </Anchor>
            </li>
          );
        })}
      </Group>
    </nav>
  );
}
