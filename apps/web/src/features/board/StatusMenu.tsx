import { Button, Group, Loader, Menu, Text } from '@mantine/core';
import { useMergedRef } from '@mantine/hooks';
import type { TFunction } from 'i18next';
import { type Ref, useLayoutEffect, useRef, useState } from 'react';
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
 *
 * The menu is created when it is first opened (P8-T10, D-085 F-1); until then the card holds only its button. A
 * Mantine menu costs every card something even while closed — its floating position, three document listeners for
 * "click outside", the portal and transition of its dropdown: measured on a full board of 2,000 cards, about a quarter
 * of the browser's time after the response and 64 MB of heap. Once created, the menu stays: opening it again costs
 * nothing more, and its button is not replaced when the focus comes back to it.
 */
export function StatusMenu(props: StatusMenuProps) {
  const { task, disabled, pending, buttonRef } = props;
  const { t } = useTranslation('task');
  const [created, setCreated] = useState(false);

  if (created) {
    return <CreatedStatusMenu {...props} />;
  }
  return (
    <Button
      ref={buttonRef}
      {...statusButtonProps(t, task, disabled, pending)}
      // A menu button, collapsed. It controls no element yet, so no `aria-controls` (the menu adds it while open).
      aria-haspopup="menu"
      aria-expanded={false}
      // Enter and Space arrive as a click too. While a move is on its way there is nothing to open, as with the menu.
      onClick={pending ? undefined : () => setCreated(true)}
    />
  );
}

/** What the button is, before its menu exists and as the menu's target. */
function statusButtonProps(t: TFunction<'task'>, task: TaskSummary, disabled: boolean, pending: boolean) {
  return {
    variant: 'default',
    size: 'compact-sm',
    disabled,
    'aria-disabled': pending || undefined,
    'aria-label': t('board.statusMenuFor', { title: task.title }),
    rightSection: pending ? <Loader size={12} aria-hidden="true" /> : <ChevronDownIcon size={14} />,
    children: t('board.statusMenu'),
  } as const;
}

/**
 * The menu, mounted by the button's first activation. It mounts closed and opens straight away — before the next
 * paint — by replaying that activation on its own button: so Mantine records the button as where the focus goes back
 * to (it does so when the menu opens, not when it mounts) and moves the focus into the menu, as on every later
 * opening. The activated button went with the switch; the new one takes the focus first.
 */
function CreatedStatusMenu({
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
  const button = useRef<HTMLButtonElement>(null);
  const ref = useMergedRef(buttonRef, button);
  const replayed = useRef(false);
  // The item that has the focus while the menu is open. Mantine's focus trap moves the focus to `[data-autofocus]`
  // from two separate timers after each opening; a fast arrow key between the two was undone by the second
  // (DEF-20261114-01). So the mark follows the focus: the second timer finds the focus where it already is. Every
  // opening and closing starts again from the current status.
  const [focusedId, setFocusedId] = useState<string | null>(null);
  const autofocusId = focusedId ?? task.statusId;

  useLayoutEffect(() => {
    // Once: React's development double run of effects must not close the menu again.
    if (replayed.current) {
      return;
    }
    replayed.current = true;
    button.current?.focus({ preventScroll: true });
    button.current?.click();
  }, []);

  return (
    <Menu
      position="bottom-end"
      disabled={disabled || pending}
      onChange={(opened) => {
        setFocusedId(null);
        onOpenChange(opened);
      }}
      // The menu opens on the current status (the checked item) instead of Mantine's hidden focus placeholder, a
      // focusable non-item inside role="menu" that assistive technology cannot ignore (axe aria-required-children).
      withInitialFocusPlaceholder={false}
    >
      <Menu.Target>
        <Button ref={ref} {...statusButtonProps(t, task, disabled, pending)} />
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
                data-autofocus={status.id === autofocusId || undefined}
                onFocus={() => setFocusedId(status.id)}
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
