import { Button, Group, Modal, Stack, TextInput } from '@mantine/core';
import type { Editor } from '@tiptap/core';
import { type FormEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { checkHref } from '../url-policy';

/**
 * Adds, changes or removes the link at the selection (Mod+K or the toolbar). The address goes through the same rule
 * as the server (`url-policy.ts`, ADR-013 §3.7) before it reaches the document; with nothing selected the address
 * itself becomes the linked text.
 */
export function LinkDialog({ editor, opened, onClose }: { editor: Editor; opened: boolean; onClose: () => void }) {
  const { t } = useTranslation('wiki');
  return (
    <Modal opened={opened} onClose={onClose} title={t('editor.link.title')} closeButtonProps={{ 'aria-label': t('editor.link.cancel') }}>
      {opened ? <LinkForm editor={editor} onClose={onClose} /> : null}
    </Modal>
  );
}

function LinkForm({ editor, onClose }: { editor: Editor; onClose: () => void }) {
  const { t } = useTranslation('wiki');
  const current = (editor.getAttributes('link')['href'] as string | undefined) ?? '';
  const [href, setHref] = useState(current);
  const [error, setError] = useState<string | null>(null);

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const value = href.trim();
    const check = checkHref(value);
    if (!check.ok) {
      setError(t(check.violation === 'TOO_LONG' ? 'editor.link.tooLong' : 'editor.link.invalid'));
      return;
    }
    const chain = editor.chain().focus().extendMarkRange('link');
    if (editor.state.selection.empty && !editor.isActive('link')) {
      chain.insertContent({ type: 'text', text: value, marks: [{ type: 'link', attrs: { href: value } }] }).run();
    } else {
      chain.setLink({ href: value }).run();
    }
    onClose();
  };

  const remove = () => {
    editor.chain().focus().extendMarkRange('link').unsetLink().run();
    onClose();
  };

  return (
    <form onSubmit={submit} noValidate>
      <Stack gap="md">
        <TextInput
          label={t('editor.link.address')}
          description={t('editor.link.hint')}
          value={href}
          onChange={(event) => {
            setHref(event.currentTarget.value);
            setError(null);
          }}
          error={error}
          data-autofocus
        />
        <Group justify="flex-end" gap="sm">
          {current ? (
            <Button variant="default" color="red" onClick={remove}>
              {t('editor.link.remove')}
            </Button>
          ) : null}
          <Button variant="default" onClick={onClose}>
            {t('editor.link.cancel')}
          </Button>
          <Button type="submit">{t('editor.link.apply')}</Button>
        </Group>
      </Stack>
    </form>
  );
}
