import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Stack, Textarea } from '@mantine/core';
import { useEffect } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import type { ErrorMessageOverrides } from '@/api/error-messages';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useTranslateMessage } from '@/i18n/messages';

import { type CommentFormValues, commentFormSchema } from './schemas';

/** What the caller can do with the form after it hears the server's answer. */
export interface CommentFormControls {
  /** Shows a server error about the text under the text box; `true` when it did. */
  placeAtField: (error: unknown) => boolean;
  /** Empties the form (after a new comment was posted). */
  reset: () => void;
}

interface CommentFormProps {
  /** The text box's id (unique on the page). */
  id: string;
  label: string;
  description?: string;
  submitLabel: string;
  defaultBody?: string;
  pending: boolean;
  /** A refusal about the whole submission (not the text), shown above the text box and focused. */
  error: unknown;
  errorOverrides?: ErrorMessageOverrides;
  /** Moves the focus into the text box when the form appears (reply, edit). */
  focusOnMount?: boolean;
  onCancel?: () => void;
  onSubmit: (body: string, form: CommentFormControls) => void;
}

/**
 * The text of a comment, a reply or an edit (React Hook Form + Zod): plain text — what is typed is sent as it is and
 * shown as text, never as HTML (D-024). Input errors stay under the box with the text kept (requirements §7.1).
 */
export function CommentForm({
  id,
  label,
  description,
  submitLabel,
  defaultBody = '',
  pending,
  error,
  errorOverrides,
  focusOnMount = false,
  onCancel,
  onSubmit,
}: CommentFormProps) {
  const { t } = useTranslation('comment');
  const translate = useTranslateMessage();
  const form = useForm<CommentFormValues>({
    resolver: zodResolver(commentFormSchema),
    defaultValues: { body: defaultBody },
  });
  const { setFocus } = form;

  useEffect(() => {
    if (focusOnMount) {
      setFocus('body');
    }
  }, [focusOnMount, setFocus]);

  const submit = form.handleSubmit(({ body }) =>
    onSubmit(body, {
      placeAtField: (serverError) => applyServerErrors(serverError, form.setError, ['body']),
      reset: () => form.reset({ body: '' }),
    }),
  );

  return (
    <form noValidate onSubmit={(event) => void submit(event)}>
      <Stack gap="xs">
        {error ? <ErrorAlert error={error} overrides={errorOverrides} focusOnShow /> : null}
        <Textarea
          id={id}
          label={label}
          description={description}
          autosize
          minRows={2}
          maxRows={12}
          {...form.register('body')}
          error={translate(form.formState.errors.body?.message)}
        />
        <Group gap="sm">
          <Button type="submit" loading={pending}>
            {submitLabel}
          </Button>
          {onCancel ? (
            <Button variant="default" onClick={onCancel} disabled={pending}>
              {t('form.cancel')}
            </Button>
          ) : null}
        </Group>
      </Stack>
    </form>
  );
}
