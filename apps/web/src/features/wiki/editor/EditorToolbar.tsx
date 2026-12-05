import { Button, Divider, Group } from '@mantine/core';
import type { Editor } from '@tiptap/core';
import { useEditorState } from '@tiptap/react';
import { type KeyboardEvent, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import type enWiki from '@/i18n/en/wiki.json';

import { ariaKeyShortcut, isApplePlatform, type Shortcut, shortcutLabel } from './shortcuts';
import {
  canAddColumn,
  canAddRow,
  canSplitCell,
  type CellSpan,
  cellAtSelection,
  tableAtSelection,
  tableGrid,
} from './table-limits';

type ToolbarKey = Exclude<keyof (typeof enWiki)['editor']['toolbar'], 'label'>;

interface ToolbarItem {
  key: ToolbarKey;
  /**
   * Short visible text. Letters and digits (`B`, `H1`, `+R`) are a text label, so the accessible name starts with
   * them (WCAG 2.5.3 label in name); a text without letters or digits (`¶`, `⊞`) is an icon, hidden from assistive
   * technology, and the name is the translated `editor.toolbar.<key>` alone.
   */
  text: string;
  /** TipTap's own key binding, said by `aria-keyshortcuts` and the tooltip in the platform's words. */
  shortcut?: Shortcut;
  run: (editor: Editor) => void;
  active?: (editor: Editor) => boolean;
  enabled?: (editor: Editor) => boolean;
  group: number;
}

const inTable = (editor: Editor) => editor.isActive('table');

/** FR-355: no row or column that would take the table over its grid limits (`table-limits.ts`). */
const rowFits = (editor: Editor) => {
  const table = tableAtSelection(editor);
  return table !== null && canAddRow(tableGrid(table));
};
const columnFits = (editor: Editor) => {
  const table = tableAtSelection(editor);
  return table !== null && canAddColumn(tableGrid(table));
};
/** Nor a split that would take it over 10,000 cells (N3). */
const splitFits = (editor: Editor) => {
  const table = tableAtSelection(editor);
  const cell = cellAtSelection(editor);
  return table !== null && cell !== null && canSplitCell(tableGrid(table), cell.attrs as CellSpan);
};

const ITEMS: ToolbarItem[] = [
  { key: 'bold', text: 'B', shortcut: 'Mod+B', group: 0, run: (e) => e.chain().focus().toggleBold().run(), active: (e) => e.isActive('bold') },
  { key: 'italic', text: 'I', shortcut: 'Mod+I', group: 0, run: (e) => e.chain().focus().toggleItalic().run(), active: (e) => e.isActive('italic') },
  { key: 'underline', text: 'U', shortcut: 'Mod+U', group: 0, run: (e) => e.chain().focus().toggleUnderline().run(), active: (e) => e.isActive('underline') },
  { key: 'strike', text: 'S', shortcut: 'Mod+Shift+S', group: 0, run: (e) => e.chain().focus().toggleStrike().run(), active: (e) => e.isActive('strike') },
  { key: 'code', text: '</>', shortcut: 'Mod+E', group: 0, run: (e) => e.chain().focus().toggleCode().run(), active: (e) => e.isActive('code') },
  { key: 'paragraph', text: '¶', shortcut: 'Mod+Alt+0', group: 1, run: (e) => e.chain().focus().setParagraph().run(), active: (e) => e.isActive('paragraph') },
  { key: 'heading1', text: 'H1', shortcut: 'Mod+Alt+1', group: 1, run: (e) => e.chain().focus().toggleHeading({ level: 1 }).run(), active: (e) => e.isActive('heading', { level: 1 }) },
  { key: 'heading2', text: 'H2', shortcut: 'Mod+Alt+2', group: 1, run: (e) => e.chain().focus().toggleHeading({ level: 2 }).run(), active: (e) => e.isActive('heading', { level: 2 }) },
  { key: 'heading3', text: 'H3', shortcut: 'Mod+Alt+3', group: 1, run: (e) => e.chain().focus().toggleHeading({ level: 3 }).run(), active: (e) => e.isActive('heading', { level: 3 }) },
  { key: 'bulletList', text: '•', shortcut: 'Mod+Shift+8', group: 2, run: (e) => e.chain().focus().toggleBulletList().run(), active: (e) => e.isActive('bulletList') },
  { key: 'orderedList', text: '1.', shortcut: 'Mod+Shift+7', group: 2, run: (e) => e.chain().focus().toggleOrderedList().run(), active: (e) => e.isActive('orderedList') },
  { key: 'blockquote', text: '❝', shortcut: 'Mod+Shift+B', group: 2, run: (e) => e.chain().focus().toggleBlockquote().run(), active: (e) => e.isActive('blockquote') },
  { key: 'codeBlock', text: '{ }', shortcut: 'Mod+Alt+C', group: 2, run: (e) => e.chain().focus().toggleCodeBlock().run(), active: (e) => e.isActive('codeBlock') },
  { key: 'horizontalRule', text: '―', group: 2, run: (e) => e.chain().focus().setHorizontalRule().run() },
  { key: 'link', text: '🔗', shortcut: 'Mod+K', group: 3, run: () => undefined, active: (e) => e.isActive('link') },
  { key: 'upload', text: '📎', group: 3, run: () => undefined },
  { key: 'insertTable', text: '⊞', group: 4, run: (e) => e.chain().focus().insertTable({ rows: 3, cols: 3, withHeaderRow: true }).run(), enabled: (e) => !inTable(e) },
  { key: 'addRowAfter', text: '+R', group: 4, run: (e) => e.chain().focus().addRowAfter().run(), enabled: rowFits },
  { key: 'addColumnAfter', text: '+C', group: 4, run: (e) => e.chain().focus().addColumnAfter().run(), enabled: columnFits },
  { key: 'deleteRow', text: '−R', group: 4, run: (e) => e.chain().focus().deleteRow().run(), enabled: inTable },
  { key: 'deleteColumn', text: '−C', group: 4, run: (e) => e.chain().focus().deleteColumn().run(), enabled: inTable },
  { key: 'mergeCells', text: '⇔', group: 4, run: (e) => e.chain().focus().mergeCells().run(), enabled: (e) => e.can().mergeCells() },
  { key: 'splitCell', text: '⇹', group: 4, run: (e) => e.chain().focus().splitCell().run(), enabled: (e) => e.can().splitCell() && splitFits(e) },
  { key: 'toggleHeaderRow', text: 'TH', group: 4, run: (e) => e.chain().focus().toggleHeaderRow().run(), enabled: inTable },
  { key: 'deleteTable', text: '⊠', group: 4, run: (e) => e.chain().focus().deleteTable().run(), enabled: inTable },
  { key: 'undo', text: '↶', shortcut: 'Mod+Z', group: 5, run: (e) => e.chain().focus().undo().run(), enabled: (e) => e.can().undo() },
  { key: 'redo', text: '↷', shortcut: 'Mod+Shift+Z', group: 5, run: (e) => e.chain().focus().redo().run(), enabled: (e) => e.can().redo() },
];

const TEXT_LABEL = /[\p{L}\p{N}]/u;

/**
 * The editor's toolbar (ADR-013 §3.10, WAI-ARIA APG toolbar): one tab stop, Left/Right move between the buttons,
 * Home/End go to the first/last; every button has an accessible name that contains its visible text, says its key
 * binding (`aria-keyshortcuts`, and the tooltip as Ctrl/⌘), and the formatting ones say whether they are on
 * (`aria-pressed`). An unavailable button stays focusable (`aria-disabled`) and looks disabled (`data-disabled`).
 * Buttons keep the editor's selection (no focus on mouse down). "Upload files" opens the file chooser; what is chosen
 * goes in at the cursor (card W12).
 */
export function EditorToolbar({ editor, onLink, onUpload }: { editor: Editor; onLink: () => void; onUpload: () => void }) {
  const { t } = useTranslation('wiki');
  const apple = isApplePlatform();
  const [focusIndex, setFocusIndex] = useState(0);
  const buttons = useRef<(HTMLButtonElement | null)[]>([]);
  const state = useEditorState({
    editor,
    selector: ({ editor: current }) =>
      ITEMS.map((item) => ({
        active: item.active ? item.active(current) : null,
        enabled: item.enabled ? item.enabled(current) : true,
      })),
  });

  const move = (event: KeyboardEvent<HTMLDivElement>) => {
    const last = ITEMS.length - 1;
    const next =
      event.key === 'ArrowRight' ? (focusIndex === last ? 0 : focusIndex + 1)
      : event.key === 'ArrowLeft' ? (focusIndex === 0 ? last : focusIndex - 1)
      : event.key === 'Home' ? 0
      : event.key === 'End' ? last
      : null;
    if (next === null) {
      return;
    }
    event.preventDefault();
    setFocusIndex(next);
    buttons.current[next]?.focus();
  };

  return (
    <Group role="toolbar" aria-label={t('editor.toolbar.label')} gap={4} wrap="wrap" onKeyDown={move}>
      {ITEMS.map((item, index) => {
        const itemState = state[index];
        const enabled = itemState?.enabled ?? true;
        const label = t(`editor.toolbar.${item.key}`);
        const textLabel = TEXT_LABEL.test(item.text);
        return [
          index > 0 && ITEMS[index - 1]?.group !== item.group ? (
            <Divider key={`divider-${item.key}`} orientation="vertical" />
          ) : null,
          <Button
            key={item.key}
            ref={(element) => {
              buttons.current[index] = element;
            }}
            size="compact-sm"
            variant={itemState?.active ? 'filled' : 'subtle'}
            aria-label={textLabel ? `${item.text} ${label}` : label}
            aria-keyshortcuts={item.shortcut ? ariaKeyShortcut(item.shortcut, apple) : undefined}
            title={item.shortcut ? `${label} (${shortcutLabel(item.shortcut, apple)})` : label}
            aria-pressed={itemState?.active === null || itemState === undefined ? undefined : itemState.active}
            aria-disabled={!enabled}
            data-disabled={enabled ? undefined : true}
            tabIndex={index === focusIndex ? 0 : -1}
            onFocus={() => setFocusIndex(index)}
            onMouseDown={(event) => event.preventDefault()}
            onClick={() => {
              if (!enabled) {
                return;
              }
              if (item.key === 'link') {
                onLink();
              } else if (item.key === 'upload') {
                onUpload();
              } else {
                item.run(editor);
              }
            }}
          >
            {textLabel ? item.text : <span aria-hidden="true">{item.text}</span>}
          </Button>,
        ];
      })}
    </Group>
  );
}
