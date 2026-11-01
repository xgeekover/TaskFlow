import { Tabs } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import { Section } from '@/components/Section';
import { TaskActivities } from '@/features/activities/TaskActivities';
import { TaskComments } from '@/features/comments/TaskComments';
import type { Project } from '@/features/projects/api';
import type { Task } from '@/features/tasks/api';
import { withParam } from '@/lib/search-params';

/** Which tab is open, in the URL so a reload or a shared link keeps it: absent = comments, `activity` = history. */
export const DISCUSSION_TAB_PARAM = 'tab';
const ACTIVITY_TAB = 'activity';

/**
 * SCR-14's comments (SCR-15) and activity history (FR-282) as two tabs of one section. Only the open tab is mounted,
 * so the history is requested when someone looks at it.
 */
export function TaskDiscussion({ task, project }: { task: Task; project: Project }) {
  const { t } = useTranslation('comment');
  const [searchParams, setSearchParams] = useSearchParams();
  const tab = searchParams.get(DISCUSSION_TAB_PARAM) === ACTIVITY_TAB ? ACTIVITY_TAB : 'comments';

  return (
    <Section id="task-discussion" title={t('sectionTitle')}>
      <Tabs
        value={tab}
        onChange={(value) =>
          setSearchParams(
            (current) => withParam(current, DISCUSSION_TAB_PARAM, value === ACTIVITY_TAB ? ACTIVITY_TAB : null),
            { replace: true },
          )
        }
        keepMounted={false}
      >
        <Tabs.List aria-label={t('tabs.label')}>
          <Tabs.Tab value="comments">{t('tabs.comments')}</Tabs.Tab>
          <Tabs.Tab value={ACTIVITY_TAB}>{t('tabs.activity')}</Tabs.Tab>
        </Tabs.List>
        <Tabs.Panel value="comments" pt="md">
          <TaskComments task={task} project={project} />
        </Tabs.Panel>
        <Tabs.Panel value={ACTIVITY_TAB} pt="md">
          <TaskActivities taskId={task.id} />
        </Tabs.Panel>
      </Tabs>
    </Section>
  );
}
