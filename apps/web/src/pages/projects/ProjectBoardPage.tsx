import { useTranslation } from 'react-i18next';
import { useParams } from 'react-router';

import { PagePlaceholder } from '@/components/PagePlaceholder';
import { ProjectViewNav } from '@/features/projects/ProjectViewNav';

export function ProjectBoardPage() {
  const { t } = useTranslation('pages');
  const { projectId = '' } = useParams();
  return (
    <PagePlaceholder
      title={t('projectBoard.title')}
      phase={5}
      navigation={<ProjectViewNav projectId={projectId} current="board" />}
    />
  );
}
