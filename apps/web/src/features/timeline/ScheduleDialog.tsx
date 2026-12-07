import { zodResolver } from '@hookform/resolvers/zod';
import { Anchor, Button, Group, Modal, SimpleGrid, Stack, Text, TextInput } from '@mantine/core';
import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';
import { z } from 'zod';

import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import type { TaskSummary } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';
import { useTranslateMessage } from '@/i18n/messages';
import { checkSchedule, optionalDateSchema } from '@/lib/form-values';
import { LIMITS } from '@/lib/limits';

import { toDay } from './day';
import { useDayFormat } from './day-format';

/** Each date empty or a real date the API accepts (1000-01-01 … 9999-12-31 — D-063), the start not after the due. */
const scheduleSchema = z
  .object({ startDate: optionalDateSchema, dueDate: optionalDateSchema })
  .superRefine((values, context) => checkSchedule(values.startDate, values.dueDate, context));

type ScheduleValues = z.infer<typeof scheduleSchema>;

const SCHEDULE_FIELDS = ['startDate', 'dueDate'] as const;

export interface ScheduleDates {
  startDate: string | null;
  dueDate: string | null;
}

interface ScheduleDialogProps {
  /** The task as it was when the dialog opened; its `version` is what a save sends (D-009). */
  task: TaskSummary;
  saving: boolean;
  onClose: () => void;
  /**
   * Sends the new dates. `showInDialog` puts a refused answer next to the inputs (422 `INVALID_SCHEDULE`, 400 field
   * errors) or above them — the dialog stays open so the dates can be corrected.
   */
  onSave: (dates: ScheduleDates, showInDialog: (error: unknown) => void) => void;
}

/**
 * The keyboard way to change a schedule (FR-104, K-4) — and the only one on touch screens: two native date inputs
 * (as in the task form, `YYYY-MM-DD`, so no time zone is involved) limited to the range the API accepts. The caller
 * renders it with `key={task.id}` and returns the focus to the task's bar itself, because a save can move the bar to
 * another row (`returnFocus={false}`).
 */
export function ScheduleDialog({ task, saving, onClose, onSave }: ScheduleDialogProps) {
  const { t } = useTranslation('timeline');
  const { t: tCommon } = useTranslation();
  const translate = useTranslateMessage();
  const [formError, setFormError] = useState<unknown>(null);
  const form = useForm<ScheduleValues>({
    resolver: zodResolver(scheduleSchema),
    defaultValues: { startDate: task.startDate ?? '', dueDate: task.dueDate ?? '' },
  });
  const { errors } = form.formState;

  const submit = form.handleSubmit((values) => {
    setFormError(null);
    const dates = { startDate: values.startDate || null, dueDate: values.dueDate || null };
    if (dates.startDate === task.startDate && dates.dueDate === task.dueDate) {
      // Nothing changed: nothing to send.
      onClose();
      return;
    }
    onSave(dates, (error) => {
      const shown = applyServerErrors(error, form.setError, SCHEDULE_FIELDS, { codes: { INVALID_SCHEDULE: 'dueDate' } });
      if (!shown) {
        setFormError(error);
      }
    });
  });

  return (
    <Modal
      opened
      onClose={onClose}
      returnFocus={false}
      title={t('dialog.title', { title: task.title })}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <form noValidate onSubmit={(event) => void submit(event)}>
        <Stack gap="md">
          {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
          <Text size="sm">{t('dialog.hint')}</Text>
          <SimpleGrid cols={{ base: 1, xs: 2 }} spacing="md">
            <TextInput
              type="date"
              label={t('dialog.startDate')}
              min={LIMITS.dateMin}
              max={LIMITS.dateMax}
              data-autofocus
              error={translate(errors.startDate?.message)}
              {...form.register('startDate')}
            />
            <TextInput
              type="date"
              label={t('dialog.dueDate')}
              min={LIMITS.dateMin}
              max={LIMITS.dateMax}
              error={translate(errors.dueDate?.message)}
              {...form.register('dueDate')}
            />
          </SimpleGrid>
          <Group justify="space-between" gap="sm">
            <Anchor component={Link} to={taskPath(task.id)} size="sm">
              {t('dialog.openTask')}
            </Anchor>
            <Group gap="sm">
              <Button variant="default" onClick={onClose} disabled={saving}>
                {tCommon('actions.cancel')}
              </Button>
              <Button type="submit" loading={saving}>
                {tCommon('actions.save')}
              </Button>
            </Group>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}

interface SummaryDialogProps {
  task: TaskSummary;
  onClose: () => void;
}

/**
 * What Enter, Space or a click on a summary bar opens instead of the schedule dialog (D-132, ADR-009 §3.7): a summary's
 * dates are its children's range (D-129), so they are only explained here — with its progress and a link to the task —
 * never changed (the server would answer 422 `SCHEDULE_DERIVED`). Read-only, so viewers get it too. The caller returns
 * the focus to the bar (`returnFocus={false}`), as for the schedule dialog.
 */
export function SummaryDialog({ task, onClose }: SummaryDialogProps) {
  const { t } = useTranslation('timeline');
  const { t: tCommon } = useTranslation();
  const format = useDayFormat();
  const { startDate, dueDate, progress } = task;
  const period =
    startDate && dueDate
      ? t('range.both', { start: format(toDay(startDate)), due: format(toDay(dueDate)) })
      : startDate
        ? t('range.startOnly', { date: format(toDay(startDate)) })
        : dueDate
          ? t('range.dueOnly', { date: format(toDay(dueDate)) })
          : t('range.none');

  return (
    <Modal
      opened
      onClose={onClose}
      returnFocus={false}
      title={t('summaryDialog.title', { title: task.title })}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <Stack gap="md">
        <Text size="sm">{t('summaryDialog.derived')}</Text>
        <SimpleGrid cols={{ base: 1, xs: 2 }} spacing="md">
          <Stack gap={2}>
            <Text size="sm" fw={600}>
              {t('summaryDialog.period')}
            </Text>
            <Text size="sm">{period}</Text>
          </Stack>
          <Stack gap={2}>
            <Text size="sm" fw={600}>
              {t('summaryDialog.progress')}
            </Text>
            <Text size="sm">
              {/* "—" when there is nothing to count (D-129); "all cancelled" only when the server said so ({0, 0}). */}
              {!progress
                ? t('summaryDialog.progressNone')
                : progress.total > 0
                  ? t('summaryDialog.progressValue', progress)
                  : t('summaryDialog.progressAllCancelled')}
            </Text>
          </Stack>
        </SimpleGrid>
        <Group justify="space-between" gap="sm">
          <Anchor component={Link} to={taskPath(task.id)} size="sm">
            {t('dialog.openTask')}
          </Anchor>
          <Button variant="default" onClick={onClose} data-autofocus>
            {tCommon('actions.close')}
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}
