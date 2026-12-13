import { zodResolver } from '@hookform/resolvers/zod';
import { ActionIcon, Group, TextInput } from '@mantine/core';
import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import type { ErrorMessageOverrides } from '@/api/error-messages';
import { applyServerErrors } from '@/api/form-errors';
import { CheckIcon, CloseIcon } from '@/components/icons';
import { useErrorText } from '@/components/use-error-text';
import { useTranslateMessage } from '@/i18n/messages';

import { wikiTitleFormSchema, type WikiTitleFormValues } from '../schemas';

interface WikiTitleFormProps {
  /** The input's accessible name ("new page title", "new title for X"). */
  label: string;
  initialTitle: string;
  /** Saves the stripped title. Resolve when done; a rejection is shown under the input and the input stays. */
  onSubmit: (title: string) => Promise<unknown>;
  onCancel: () => void;
  errorOverrides?: ErrorMessageOverrides;
}

/**
 * The inline title input of the wiki tree, for a new page and for a rename (RHF + Zod — the server's title rules,
 * FR-350). Enter saves, Esc cancels; the two small buttons do the same for a pointer. It takes the focus when it
 * appears, with the current title selected.
 *
 * The two buttons are icons (a tick and a cross) with their names in `aria-label`, not text: the form sits inside a
 * treeitem named "new page title" or by the page's title, and visible words in it that the treeitem's name does not
 * contain fail axe `label-content-name-mismatch` (serious — found by the E2E-15 "+" draft check, 2026-12-13).
 */
export function WikiTitleForm({ label, initialTitle, onSubmit, onCancel, errorOverrides }: WikiTitleFormProps) {
  const { t } = useTranslation('wiki');
  const translate = useTranslateMessage();
  const errorText = useErrorText();
  const [pending, setPending] = useState(false);
  const [submitError, setSubmitError] = useState<unknown>(null);
  const form = useForm<WikiTitleFormValues>({
    resolver: zodResolver(wikiTitleFormSchema),
    defaultValues: { title: initialTitle },
  });

  useEffect(() => {
    form.setFocus('title', { shouldSelect: true });
  }, [form]);

  const submit = form.handleSubmit(({ title }) => {
    if (pending) {
      return;
    }
    setPending(true);
    setSubmitError(null);
    onSubmit(title)
      .catch((error: unknown) => {
        if (!applyServerErrors(error, form.setError, ['title'])) {
          setSubmitError(error);
          form.setFocus('title');
        }
      })
      .finally(() => setPending(false));
  });

  const fieldError = translate(form.formState.errors.title?.message);
  const error = fieldError ?? (submitError ? errorText(submitError, errorOverrides).message : undefined);

  return (
    <form
      noValidate
      className="tf-wiki-tree-form"
      onSubmit={(event) => {
        event.stopPropagation();
        void submit(event);
      }}
    >
      <TextInput
        size="xs"
        aria-label={label}
        placeholder={t('form.hint')}
        autoComplete="off"
        error={error}
        // Read-only rather than disabled while saving, so the input keeps the focus.
        readOnly={pending}
        onKeyDown={(event) => {
          if (event.key === 'Escape') {
            event.preventDefault();
            event.stopPropagation();
            onCancel();
          }
        }}
        {...form.register('title')}
        style={{ flex: 1 }}
      />
      <Group gap={4} wrap="nowrap">
        <ActionIcon type="submit" size={24} aria-label={t('form.save')} loading={pending}>
          <CheckIcon size={14} />
        </ActionIcon>
        <ActionIcon
          type="button"
          size={24}
          variant="default"
          aria-label={t('form.cancel')}
          onClick={onCancel}
          disabled={pending}
        >
          <CloseIcon size={14} />
        </ActionIcon>
      </Group>
    </form>
  );
}
