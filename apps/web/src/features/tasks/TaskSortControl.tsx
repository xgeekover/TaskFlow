import { Button, Group, Select, Stack, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';

import { LIMITS } from '@/lib/limits';

import {
  LIST_SORT_FIELDS,
  type ListSortField,
  SORT_DIRECTIONS,
  type SortDirection,
  type SortKey,
} from './view-search';

interface TaskSortControlProps {
  /** The order shown: the URL's keys, or the server default. */
  keys: readonly SortKey[];
  onChange: (keys: SortKey[]) => void;
}

function isField(value: string | null): value is ListSortField {
  return LIST_SORT_FIELDS.some((field) => field === value);
}

function isDirection(value: string | null): value is SortDirection {
  return SORT_DIRECTIONS.some((direction) => direction === value);
}

/**
 * The list's order (FR-083): up to three keys from the contract's allow list, the first deciding first, each ascending
 * or descending — the server breaks ties by `id`, so pages never overlap. Each key is a pair of labelled selects
 * ("정렬 기준 1", "정렬 방향 1"); a field already used by another key is not offered again.
 */
export function TaskSortControl({ keys, onChange }: TaskSortControlProps) {
  const { t } = useTranslation('task');
  const unused = LIST_SORT_FIELDS.filter((field) => !keys.some((key) => key.field === field));

  const replace = (index: number, key: SortKey) => onChange(keys.map((item, at) => (at === index ? key : item)));

  return (
    <Stack gap="xs">
      <Text size="sm">{t('sort.hint')}</Text>
      {keys.map((key, index) => {
        const position = index + 1;
        const fieldChoices = LIST_SORT_FIELDS.filter(
          (field) => field === key.field || !keys.some((other) => other.field === field),
        );
        return (
          // Rows are positions ("key 1", "key 2"): changing a row's field keeps the row and its focus.
          <Group key={position} gap="xs" align="flex-end" wrap="wrap">
            <Select
              label={t('sort.field', { position })}
              data={fieldChoices.map((field) => ({ value: field, label: t(`sort.fields.${field}`) }))}
              value={key.field}
              onChange={(value) => {
                if (isField(value)) {
                  replace(index, { ...key, field: value });
                }
              }}
              allowDeselect={false}
              w={200}
            />
            <Select
              label={t('sort.direction', { position })}
              data={SORT_DIRECTIONS.map((direction) => ({ value: direction, label: t(`sort.directions.${direction}`) }))}
              value={key.direction}
              onChange={(value) => {
                if (isDirection(value)) {
                  replace(index, { ...key, direction: value });
                }
              }}
              allowDeselect={false}
              w={150}
            />
            {keys.length > 1 ? (
              <Button variant="default" onClick={() => onChange(keys.filter((_, at) => at !== index))}>
                {t('sort.remove', { position })}
              </Button>
            ) : null}
          </Group>
        );
      })}
      {keys.length < LIMITS.sortKeysMax && unused[0] ? (
        <Group>
          <Button
            variant="default"
            onClick={() => {
              const [next] = unused;
              if (next) {
                onChange([...keys, { field: next, direction: 'asc' }]);
              }
            }}
          >
            {t('sort.add')}
          </Button>
        </Group>
      ) : null}
    </Stack>
  );
}
