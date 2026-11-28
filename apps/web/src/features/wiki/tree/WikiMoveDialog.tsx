import { Button, Group, Modal, NativeSelect, Stack, Text } from '@mantine/core';
import { type FormEvent, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';

import type { WikiPageSummary } from '../api';
import { type MoveTarget, parentChoices, placeOf, siblingsOf, WIKI_DEPTH_MAX } from './tree-moves';

/** The `<option>` value of the root (a native select has no null). */
const ROOT = '';
/** The position "first" (`afterPageId` null). */
const FIRST = '';

interface WikiMoveDialogProps {
  /** The page to move; null while the dialog is closed. */
  page: WikiPageSummary | null;
  /** The live pages. */
  pages: readonly WikiPageSummary[];
  onCancel: () => void;
  onMove: (page: WikiPageSummary, target: MoveTarget) => void;
}

/**
 * "Move…" from a page's actions menu (FR-366): a new parent — any page outside the page's own subtree, or the root —
 * and a position among that parent's children (first, or after one of them). Native selects, so every part works by
 * keyboard (type-ahead included, for a tree of up to 2,000 pages) and with a screen reader. The parents a move would
 * take past the depth limit are listed but disabled, with the reason. The tree returns the focus (to the moved row).
 */
export function WikiMoveDialog({ page, pages, onCancel, onMove }: WikiMoveDialogProps) {
  const { t } = useTranslation('wiki');
  const { t: tCommon } = useTranslation();
  return (
    <Modal
      opened={page !== null}
      onClose={onCancel}
      returnFocus={false}
      title={t('moveDialog.title', { title: page?.title ?? '' })}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      {page ? <MoveForm key={page.id} page={page} pages={pages} onCancel={onCancel} onMove={onMove} /> : null}
    </Modal>
  );
}

interface ParentOption {
  value: string;
  label: string;
  disabled: boolean;
}

function MoveForm({ page, pages, onCancel, onMove }: Omit<WikiMoveDialogProps, 'page'> & { page: WikiPageSummary }) {
  const { t } = useTranslation('wiki');
  const [start] = useState(() => placeOf(pages, page.id));
  const [parentId, setParentId] = useState(start?.parentId ?? ROOT);
  const [afterPageId, setAfterPageId] = useState(start?.afterPageId ?? FIRST);

  // In tree order, each labelled by its path; one walk of the tree (`parentChoices`), also for 2,000 pages.
  const parentOptions = useMemo(
    (): ParentOption[] => [
      { value: ROOT, label: t('moveDialog.root'), disabled: false },
      ...parentChoices(pages, page.id).map(({ page: parent, path, tooDeep }) => {
        const label = path.join(' / ');
        return {
          value: parent.id,
          label: tooDeep ? t('moveDialog.tooDeep', { label, max: WIKI_DEPTH_MAX }) : label,
          disabled: tooDeep,
        };
      }),
    ],
    [pages, page.id, t],
  );

  const siblings = siblingsOf(pages, parentId === ROOT ? null : parentId).filter(
    (candidate) => candidate.id !== page.id,
  );
  const positionOptions = [
    { value: FIRST, label: t('moveDialog.first') },
    ...siblings.map((sibling) => ({ value: sibling.id, label: t('moveDialog.after', { title: sibling.title }) })),
  ];

  const submit = (event: FormEvent) => {
    event.preventDefault();
    onMove(page, { parentId: parentId === ROOT ? null : parentId, afterPageId: afterPageId === FIRST ? null : afterPageId });
  };

  return (
    <form onSubmit={submit} noValidate>
      <Stack gap="md">
        <NativeSelect
          label={t('moveDialog.parent')}
          data={parentOptions}
          value={parentId}
          data-autofocus
          onChange={(event) => {
            const next = event.currentTarget.value;
            setParentId(next);
            // Back under the page's own parent: its place there; under another: last.
            const nextSiblings = siblingsOf(pages, next === ROOT ? null : next).filter(
              (candidate) => candidate.id !== page.id,
            );
            setAfterPageId(
              next === (start?.parentId ?? ROOT) ? (start?.afterPageId ?? FIRST) : (nextSiblings.at(-1)?.id ?? FIRST),
            );
          }}
        />
        <NativeSelect
          label={t('moveDialog.position')}
          data={positionOptions}
          value={afterPageId}
          onChange={(event) => setAfterPageId(event.currentTarget.value)}
        />
        <Text size="sm" c="dimmed">
          {t('moveDialog.hint', { max: WIKI_DEPTH_MAX })}
        </Text>
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onCancel}>
            {t('moveDialog.cancel')}
          </Button>
          <Button type="submit">{t('moveDialog.confirm')}</Button>
        </Group>
      </Stack>
    </form>
  );
}
