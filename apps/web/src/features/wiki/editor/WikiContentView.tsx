import type { JSONContent } from '@tiptap/core';
import { EditorContent, useEditor } from '@tiptap/react';
import { useEffect } from 'react';

import { wikiExtensions } from './wiki-schema';
import './wiki-content.css';

/**
 * The stored document, read only (ADR-013 §3.7 "렌더링"): drawn by the same TipTap schema as the editor with
 * `editable: false` — never HTML strings. Links keep the attributes the schema fixes (`rel="noopener noreferrer
 * nofollow"`, a new tab); with the editor not editable a click follows them as plain anchors.
 */
export function WikiContentView({ doc, label }: { doc: JSONContent; label: string }) {
  const editor = useEditor({
    extensions: wikiExtensions(),
    content: doc,
    editable: false,
    injectCSS: false,
    shouldRerenderOnTransaction: false,
    editorProps: { attributes: { class: 'tf-wiki-content', role: 'document', 'aria-label': label } },
  });

  useEffect(() => {
    if (editor && !editor.isDestroyed) {
      editor.commands.setContent(doc, { emitUpdate: false });
    }
  }, [editor, doc]);

  return <EditorContent editor={editor} />;
}
