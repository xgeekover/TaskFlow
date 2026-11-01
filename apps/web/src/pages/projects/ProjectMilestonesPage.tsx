import { useTranslation } from 'react-i18next';

import { ProjectMilestones } from '@/features/milestones/ProjectMilestones';
import type { Project } from '@/features/projects/api';
import { ProjectViewLayout, ProjectViewRoute } from '@/features/projects/ProjectViewLayout';

/**
 * SCR-12 milestones of a project: create, edit, complete, archive and restore them (managers), link and unlink tasks
 * (members), see their progress (everyone). A project I cannot read is 404, shown like one that does not exist.
 */
export function ProjectMilestonesPage() {
  return <ProjectViewRoute>{(project) => <MilestonesView project={project} />}</ProjectViewRoute>;
}

function MilestonesView({ project }: { project: Project }) {
  const { t } = useTranslation('pages');
  return (
    <ProjectViewLayout project={project} view="milestones" title={t('projectMilestones.title')}>
      <ProjectMilestones project={project} />
    </ProjectViewLayout>
  );
}
