import { Box, Pagination } from '@mantine/core';
import { useTranslation } from 'react-i18next';

interface LabelledPaginationProps {
  /** Names the `<nav>` landmark, e.g. "Task list pages". */
  label: string;
  /** 1-based, as in the URL. */
  page: number;
  totalPages: number;
  onChange: (page: number) => void;
}

/** Page buttons with spoken names ("Page 2", "Next page"); renders nothing for a single page. */
export function LabelledPagination({ label, page, totalPages, onChange }: LabelledPaginationProps) {
  const { t } = useTranslation();
  if (totalPages <= 1) {
    return null;
  }
  return (
    <Box component="nav" aria-label={label}>
      <Pagination
        total={totalPages}
        value={Math.min(page, totalPages)}
        onChange={onChange}
        getControlProps={(control) =>
          control === 'previous'
            ? { 'aria-label': t('pagination.previous') }
            : control === 'next'
              ? { 'aria-label': t('pagination.next') }
              : {}
        }
        getItemProps={(item) => ({ 'aria-label': t('pagination.page', { page: item }) })}
      />
    </Box>
  );
}
