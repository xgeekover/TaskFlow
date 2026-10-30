import { Anchor, Breadcrumbs, Text } from '@mantine/core';
import { Link } from 'react-router';

export interface BreadcrumbItem {
  label: string;
  /** Omitted for the current page, which is not a link. */
  to?: string;
}

/** Where a page sits (workspace › project › task). The last item is the current page (`aria-current`). */
export function PageBreadcrumbs({ label, items }: { label: string; items: readonly BreadcrumbItem[] }) {
  return (
    <nav aria-label={label}>
      <Breadcrumbs separatorMargin={6} style={{ flexWrap: 'wrap' }}>
        {items.map((item, index) =>
          item.to ? (
            <Anchor key={`${index}-${item.to}`} component={Link} to={item.to} size="sm">
              {item.label}
            </Anchor>
          ) : (
            <Text key={`${index}-current`} size="sm" aria-current="page">
              {item.label}
            </Text>
          ),
        )}
      </Breadcrumbs>
    </nav>
  );
}
