import { Button, Group, Loader, Menu, Text } from '@mantine/core';
import type { Ref } from 'react';
import { useTranslation } from 'react-i18next';

import { BlockedIcon, ChevronDownIcon } from '@/components/icons';
import type { StatusRef, TaskSummary } from '@/features/tasks/api';
import { useStatusName } from '@/features/tasks/status';

import type { BoardColumn } from './board-cache';

interface StatusMenuProps {
  task: TaskSummary;
  /** The board's columns: every active status, in board order. */
  columns: readonly BoardColumn[];
  /** Statuses the rules allow from the card's status; `null` when the rules are not enforced (D-015). */
  allowed: ReadonlySet<string> | null;
  /** VIEWER, or an archived project: the menu cannot be used (SCR-10). */
  disabled: boolean;
  /** A move of this card is on its way: the menu waits for it. The button keeps the focus meanwhile. */
  pending: boolean;
  onMove: (to: StatusRef) => void;
  /** Open while choosing — the board marks the columns the rules forbid (FR-068). */
  onOpenChange: (opened: boolean) => void;
  buttonRef: Ref<HTMLButtonElement>;
}

/**
 * The keyboard way to move a card (FR-064, K-3): the card's "change status" button opens a menu of the board's
 * statuses — the current one checked — and choosing one moves the card. Statuses the transition rules forbid are
 * marked "not allowed" by icon and text, yet can still be chosen: the server decides (the rules on screen may be
 * outdated) and a refused move comes back with its reason (FR-068, AC-069).
 */
export function StatusMenu({
  task,
  columns,
  allowed,
  disabled,
  pending,
  onMove,
  onOpenChange,
  buttonRef,
}: StatusMenuProps) {
  const { t } = useTranslation('task');
  const statusName = useStatusName();

  return (
    <Menu
      position="bottom-end"
      disabled={disabled || pending}
      onChange={onOpenChange}
      // The menu opens on the current status (the checked item) instead of Mantine's hidden focus placeholder, a
      // focusable non-item inside role="menu" that assistive technology cannot ignore (axe aria-required-children).
      withInitialFocusPlaceholder={false}
    >
      <Menu.Target>
        <Button
          ref={buttonRef}
          variant="default"
          size="compact-sm"
          disabled={disabled}
          aria-disabled={pending || undefined}
          aria-label={t('board.statusMenuFor', { title: task.title })}
          rightSection={pending ? <Loader size={12} aria-hidden="true" /> : <ChevronDownIcon size={14} />}
        >
          {t('board.statusMenu')}
        </Button>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.Label>{t('board.menuTitle')}</Menu.Label>
        <Menu.RadioGroup
          value={task.statusId}
          onChange={(statusId) => {
            const column = columns.find((candidate) => candidate.status.id === statusId);
            if (column) {
              onMove(column.status);
            }
          }}
        >
          {columns.map(({ status }) => {
            const name = statusName(status);
            const blocked = allowed !== null && status.id !== task.statusId && !allowed.has(status.id);
            return (
              <Menu.RadioItem
                key={status.id}
                value={status.id}
                closeMenuOnClick
                data-autofocus={status.id === task.statusId || undefined}
                aria-label={blocked ? t('board.notAllowedItem', { name }) : undefined}
                rightSection={
                  blocked ? (
                    <Group gap={4} wrap="nowrap" aria-hidden="true">
                      <BlockedIcon size={14} />
                      <Text size="xs">{t('board.notAllowed')}</Text>
                    </Group>
                  ) : undefined
                }
              >
                {name}
              </Menu.RadioItem>
            );
          })}
        </Menu.RadioGroup>
      </Menu.Dropdown>
    </Menu>
  );
}
