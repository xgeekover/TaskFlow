import { useDocumentTitle } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';

/** `<title>` = "Screen · TaskFlow", in the current language. */
export function usePageTitle(title: string): void {
  const { t } = useTranslation();
  useDocumentTitle(`${title} · ${t('appName')}`);
}
