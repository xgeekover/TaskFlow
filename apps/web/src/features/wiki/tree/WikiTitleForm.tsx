import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, TextInput } from '@mantine/core';
import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import type { ErrorMessageOverrides } from '@/api/error-messages';
import { applyServerErrors } from '@/api/form-errors';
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
        <Button type="submit" size="compact-xs" loading={pending}>
          {t('form.save')}
        </Button>
        <Button type="button" size="compact-xs" variant="default" onClick={onCancel} disabled={pending}>
          {t('form.cancel')}
        </Button>
      </Group>
    </form>
  );
}
