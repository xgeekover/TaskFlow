import { useTranslation } from 'react-i18next';
import { useParams } from 'react-router';

import { PagePlaceholder } from '@/components/PagePlaceholder';
import { ProjectViewNav } from '@/features/projects/ProjectViewNav';

export function ProjectMilestonesPage() {
  const { t } = useTranslation('pages');
  const { projectId = '' } = useParams();
  return (
    <PagePlaceholder
      title={t('projectMilestones.title')}
      phase={5}
      navigation={<ProjectViewNav projectId={projectId} current="milestones" />}
    />
  );
}
