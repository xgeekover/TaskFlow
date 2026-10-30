import { Select } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useQuery } from '@tanstack/react-query';
import { type Ref, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { LIMITS } from '@/lib/limits';

import { type WorkspaceMember, workspaceMembersQuery } from './api';
import { memberOptionLabel } from './member-label';

interface WorkspaceMemberPickerProps {
  ref?: Ref<HTMLInputElement>;
  workspaceId: string;
  /** People who cannot be chosen (already in the project or team). */
  excludeUserIds: ReadonlySet<string>;
  value: string | null;
  onChange: (member: WorkspaceMember | null) => void;
  onBlur?: () => void;
  label: string;
  description?: string;
  placeholder?: string;
  nothingFound: string;
  error?: string;
  required?: boolean;
  disabled?: boolean;
}

/**
 * Chooses a member of a workspace. A workspace has up to 1,000 members (D-048 A-23), so the list is searched on the
 * server by name or email (`listWorkspaceMembers?q=`) as the user types, a page of 20 at a time. Keyboard: type to
 * search, arrows to move, Enter to choose (Mantine combobox).
 */
export function WorkspaceMemberPicker({
  ref,
  workspaceId,
  excludeUserIds,
  value,
  onChange,
  onBlur,
  label,
  description,
  placeholder,
  nothingFound,
  error,
  required,
  disabled,
}: WorkspaceMemberPickerProps) {
  const { t } = useTranslation();
  const [search, setSearch] = useState('');
  const [selected, setSelected] = useState<WorkspaceMember | null>(null);
  const [debouncedSearch] = useDebouncedValue(search, 250);
  // Once a member is chosen the box shows their label; that is not a new search.
  const query =
    selected && debouncedSearch === memberOptionLabel(selected)
      ? ''
      : debouncedSearch.trim().slice(0, LIMITS.searchQueryMax);
  const members = useQuery(workspaceMembersQuery(workspaceId, { q: query, page: 0 }));

  const candidates = (members.data?.items ?? []).filter((member) => !excludeUserIds.has(member.userId));
  if (selected && selected.userId === value && !candidates.some((member) => member.userId === selected.userId)) {
    candidates.unshift(selected);
  }

  return (
    <Select
      ref={ref}
      label={label}
      description={description}
      placeholder={placeholder}
      required={required}
      disabled={disabled}
      error={error}
      searchable
      clearable
      searchValue={search}
      onSearchChange={setSearch}
      data={candidates.map((member) => ({ value: member.userId, label: memberOptionLabel(member) }))}
      value={value}
      onChange={(userId) => {
        const member = candidates.find((candidate) => candidate.userId === userId) ?? null;
        setSelected(member);
        onChange(member);
      }}
      onBlur={onBlur}
      nothingFoundMessage={members.isFetching ? t('loading') : nothingFound}
      clearButtonProps={{ 'aria-label': t('actions.clear') }}
    />
  );
}
