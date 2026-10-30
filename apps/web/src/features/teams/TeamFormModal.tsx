import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Modal, Stack, Textarea, TextInput } from '@mantine/core';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import type { ErrorMessageOverrides } from '@/api/error-messages';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';

import { teamFormSchema, type TeamFormValues } from './schemas';

const TEAM_FORM_FIELDS = ['name', 'description'] as const;

interface TeamFormModalProps {
  opened: boolean;
  /** Keys the form: another team (or a new one) is a fresh form, never the previous one's edits. */
  formKey: string;
  title: string;
  submitLabel: string;
  initial: TeamFormValues;
  pending: boolean;
  /** A failure that is not about one input (shown above the form). */
  error: unknown;
  errorOverrides?: ErrorMessageOverrides;
  onClose: () => void;
  /** `placeAtField` shows a server error next to its input and returns `true` when it did. */
  onSubmit: (values: TeamFormValues, placeAtField: (error: unknown) => boolean) => void;
}

/** Create or edit a team: name (required, ≤ 100) and description (≤ 1,000). The modal stays mounted (focus return). */
export function TeamFormModal({ opened, formKey, title, onClose, ...body }: TeamFormModalProps) {
  const { t } = useTranslation();
  return (
    <Modal opened={opened} onClose={onClose} title={title} closeButtonProps={{ 'aria-label': t('actions.close') }}>
      <TeamForm key={formKey} onClose={onClose} {...body} />
    </Modal>
  );
}

type TeamFormProps = Omit<TeamFormModalProps, 'opened' | 'formKey' | 'title'>;

function TeamForm({ submitLabel, initial, pending, error, errorOverrides, onClose, onSubmit }: TeamFormProps) {
  const { t } = useTranslation('team');
  const { t: tCommon } = useTranslation();
  const translate = useTranslateMessage();
  const form = useForm<TeamFormValues>({ resolver: zodResolver(teamFormSchema), defaultValues: initial });
  const { errors } = form.formState;

  const submit = form.handleSubmit((values) =>
    onSubmit(values, (serverError) => applyServerErrors(serverError, form.setError, TEAM_FORM_FIELDS)),
  );

  return (
    <form noValidate onSubmit={(event) => void submit(event)}>
      <Stack gap="md">
        {error ? <ErrorAlert error={error} overrides={errorOverrides} focusOnShow /> : null}
        <TextInput
          label={t('form.name')}
          required
          data-autofocus
          error={translate(errors.name?.message)}
          {...form.register('name')}
        />
        <Textarea
          label={t('form.description')}
          description={t('form.descriptionHint', LIMITS)}
          autosize
          minRows={2}
          maxRows={6}
          error={translate(errors.description?.message)}
          {...form.register('description')}
        />
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onClose}>
            {tCommon('actions.cancel')}
          </Button>
          <Button type="submit" loading={pending}>
            {submitLabel}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
