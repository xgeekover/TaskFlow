import { Button, Checkbox, Group, Skeleton, Stack, Table, Text, VisuallyHidden } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useEffect, useMemo, useRef, useState } from 'react';
import { Controller, useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { fieldErrorMessage } from '@/api/error-messages';
import { ApiError, isApiError } from '@/api/errors';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { Section } from '@/components/Section';
import { type Project, projectKeys, refreshProject } from '@/features/projects/api';
import { canManageProject } from '@/features/projects/permissions';
import { useStatusName } from '@/features/tasks/status';
import { useTranslateMessage } from '@/i18n/messages';
import { type EditBase, sameValue } from '@/lib/edit-base';
import { notifySuccess } from '@/lib/notify';
import { useEditBase } from '@/lib/use-edit-base';

import {
  refreshWorkflow,
  useReplaceWorkflowTransitions,
  type WorkflowStatus,
  type WorkflowTransition,
  type WorkflowTransitionConfig,
  workflowTransitionsQuery,
} from './api';
import { parseTransitionKey, transitionKey } from './transitions';

// A type alias (not an interface), so it fits the edit base's `Record<string, unknown>` without an index signature.
type RulesValues = {
  enforceTransitions: boolean;
  /** Allowed changes as `from>to` keys, sorted, between active statuses only. */
  allowed: string[];
};

function rulesValues(config: WorkflowTransitionConfig, statuses: readonly WorkflowStatus[]): RulesValues {
  const active = new Set(statuses.map((status) => status.id));
  const allowed = config.transitions
    .filter((transition) => active.has(transition.fromStatusId) && active.has(transition.toStatusId))
    .map(transitionKey);
  return { enforceTransitions: config.enforceTransitions, allowed: [...new Set(allowed)].sort() };
}

/**
 * SCR-08 transition rules (FR-148, US-074): whether they are enforced and which (from → to) changes are allowed, replaced
 * as a whole with the project settings' `version` (D-041 C-01). They never apply to creating a task or to the moves of
 * a status being archived.
 */
export function TransitionRules({ project, statuses }: { project: Project; statuses: WorkflowStatus[] | undefined }) {
  const { t } = useTranslation('workflow');
  const { t: tCommon } = useTranslation();
  const config = useQuery(workflowTransitionsQuery(project.id));

  return (
    <Section id="workflow-transitions" title={t('transitions.title')} description={t('transitions.description')}>
      {config.isError ? (
        <ErrorAlert error={config.error} onRetry={() => void config.refetch()} />
      ) : config.isPending || !statuses ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1].map((index) => (
            <Skeleton key={index} height={36} aria-hidden="true" />
          ))}
        </Stack>
      ) : (
        <RulesForm project={project} statuses={statuses} config={config.data} />
      )}
    </Section>
  );
}

interface RulesFormProps {
  project: Project;
  statuses: readonly WorkflowStatus[];
  config: WorkflowTransitionConfig;
}

function RulesForm({ project, statuses, config }: RulesFormProps) {
  const { t } = useTranslation('workflow');
  const queryClient = useQueryClient();
  const statusName = useStatusName();
  const translate = useTranslateMessage();
  const replace = useReplaceWorkflowTransitions(project.id);
  const manage = canManageProject(project);
  const [formError, setFormError] = useState<unknown>(null);
  // 400 about the submitted changes, said above the table with the statuses they name.
  const [ruleErrors, setRuleErrors] = useState<string[] | null>(null);
  const ruleErrorsRef = useRef<HTMLDivElement>(null);
  const [conflict, setConflict] = useState<RulesValues | null>(null);
  const server = useMemo<EditBase<RulesValues>>(
    () => ({ version: config.version, values: rulesValues(config, statuses) }),
    [config, statuses],
  );
  const form = useForm<RulesValues>({ defaultValues: server.values });
  const baseRef = useEditBase(server, form.formState.isDirty, form.reset);
  const enforce = useWatch({ control: form.control, name: 'enforceTransitions' });
  const everyPair = useMemo(
    () =>
      statuses
        .flatMap((from) =>
          statuses
            .filter((to) => to.id !== from.id)
            .map((to) => transitionKey({ fromStatusId: from.id, toStatusId: to.id })),
        )
        .sort(),
    [statuses],
  );

  useEffect(() => {
    if (ruleErrors) {
      ruleErrorsRef.current?.focus();
    }
  }, [ruleErrors]);

  /** What the server said about each submitted change (`transitions[i]…`) or the list (`transitions`), or `null`. */
  const describeRuleErrors = (error: unknown, submitted: readonly WorkflowTransition[]): string[] | null => {
    if (!(error instanceof ApiError) || error.code !== 'VALIDATION_FAILED' || error.fieldErrors.length === 0) {
      return null;
    }
    const nameOf = (statusId: string) => {
      const status = statuses.find((item) => item.id === statusId);
      return status ? statusName(status) : statusId;
    };
    const messages: string[] = [];
    for (const fieldError of error.fieldErrors) {
      const reason = translate(fieldErrorMessage(fieldError.code)) ?? '';
      const index = /^transitions\[(\d+)\]/.exec(fieldError.field ?? '')?.[1];
      const transition = index === undefined ? undefined : submitted[Number(index)];
      if (transition) {
        messages.push(
          t('transitions.itemError', { from: nameOf(transition.fromStatusId), to: nameOf(transition.toStatusId), reason }),
        );
      } else if (fieldError.field === 'transitions') {
        messages.push(t('transitions.listError', { reason }));
      } else {
        // Something the table cannot show: the summary above the form says it.
        return null;
      }
    }
    return messages;
  };

  const save = (version: number, values: RulesValues) => {
    setFormError(null);
    setRuleErrors(null);
    // A status archived meanwhile took its rules along (D-015): its changes are no longer offered, nor sent.
    const active = new Set(statuses.map((status) => status.id));
    const transitions = values.allowed
      .map(parseTransitionKey)
      .filter(
        (transition): transition is WorkflowTransition =>
          transition !== null && active.has(transition.fromStatusId) && active.has(transition.toStatusId),
      );
    replace.mutate(
      { version, enforceTransitions: values.enforceTransitions, transitions },
      {
        onSuccess: (saved) => {
          const next = rulesValues(saved, statuses);
          baseRef.current = { version: saved.version, values: next };
          form.reset(next);
          setConflict(null);
          notifySuccess(t('transitions.saved'));
        },
        onError: (error) => {
          if (isApiError(error, 'VERSION_CONFLICT')) {
            // Another manager replaced the rules first: show theirs, then offer mine again (D-009).
            void queryClient
              .refetchQueries({ queryKey: projectKeys.transitions(project.id), exact: true })
              .catch(() => undefined)
              .then(() => setConflict(values));
            return;
          }
          setConflict(null);
          if (isApiError(error, 'INVALID_STATUS')) {
            // A status in the table was archived meanwhile.
            void refreshWorkflow(queryClient, project.id);
          }
          if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
            void refreshProject(queryClient, project.id);
          }
          const described = describeRuleErrors(error, transitions);
          if (described) {
            setRuleErrors(described);
          } else {
            setFormError(error);
          }
        },
      },
    );
  };

  const onSubmit = (event: FormEvent<HTMLFormElement>) => {
    void form.handleSubmit((values) => {
      const base = baseRef.current;
      if (sameValue(values.allowed, base.values.allowed) && values.enforceTransitions === base.values.enforceTransitions) {
        form.reset(values);
        return;
      }
      save(base.version, values);
    })(event);
  };

  const discard = () => {
    const values = rulesValues(config, statuses);
    baseRef.current = { version: config.version, values };
    form.reset(values);
    setConflict(null);
  };

  if (statuses.length < 2) {
    return <Text size="sm">{t('transitions.tooFewStatuses')}</Text>;
  }

  return (
    <>
      <form noValidate onSubmit={onSubmit}>
        <Stack gap="md">
          {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
          {manage ? null : <Text size="sm">{project.archived ? t('statuses.archivedHint') : t('statuses.readOnlyHint')}</Text>}
          <Controller
            control={form.control}
            name="enforceTransitions"
            render={({ field }) => (
              <Checkbox
                ref={field.ref}
                label={t('transitions.enforce')}
                description={t('transitions.enforceHint')}
                checked={field.value}
                onChange={(event) => field.onChange(event.currentTarget.checked)}
                onBlur={field.onBlur}
                disabled={!manage}
              />
            )}
          />
          <Text size="sm" fw={700}>
            {enforce ? t('transitions.enforcedNow') : t('transitions.notEnforcedNow')}
          </Text>
          {ruleErrors ? (
            <Stack ref={ruleErrorsRef} tabIndex={-1} role="alert" gap={2}>
              {ruleErrors.map((message) => (
                <Text key={message} size="sm" c="var(--mantine-color-error)">
                  {message}
                </Text>
              ))}
            </Stack>
          ) : null}
          <Controller
            control={form.control}
            name="allowed"
            render={({ field }) => {
              const allowed = new Set(field.value);
              const toggle = (key: string, on: boolean) => {
                const next = new Set(allowed);
                if (on) {
                  next.add(key);
                } else {
                  next.delete(key);
                }
                field.onChange([...next].sort());
              };
              return (
                <Stack gap="sm">
                  {manage ? (
                    <Group gap="sm">
                      <Button size="compact-sm" variant="default" onClick={() => field.onChange(everyPair)}>
                        {t('transitions.allowAll')}
                      </Button>
                      <Button size="compact-sm" variant="default" onClick={() => field.onChange([])}>
                        {t('transitions.allowNone')}
                      </Button>
                    </Group>
                  ) : null}
                  <Table.ScrollContainer minWidth={160 + statuses.length * 110}>
                    <Table withTableBorder withColumnBorders verticalSpacing="xs">
                      <Table.Caption>{t('transitions.tableCaption')}</Table.Caption>
                      <Table.Thead>
                        <Table.Tr>
                          <Table.Th scope="col">{t('transitions.corner')}</Table.Th>
                          {statuses.map((to) => (
                            <Table.Th key={to.id} scope="col">
                              {statusName(to)}
                            </Table.Th>
                          ))}
                        </Table.Tr>
                      </Table.Thead>
                      <Table.Tbody>
                        {statuses.map((from) => (
                          <Table.Tr key={from.id}>
                            <Table.Th scope="row" fw={500}>
                              {statusName(from)}
                            </Table.Th>
                            {statuses.map((to) => {
                              if (to.id === from.id) {
                                return (
                                  <Table.Td key={to.id}>
                                    <span aria-hidden="true">—</span>
                                    <VisuallyHidden>{t('transitions.same')}</VisuallyHidden>
                                  </Table.Td>
                                );
                              }
                              const key = transitionKey({ fromStatusId: from.id, toStatusId: to.id });
                              return (
                                <Table.Td key={to.id}>
                                  <Checkbox
                                    aria-label={t('transitions.cell', { from: statusName(from), to: statusName(to) })}
                                    checked={allowed.has(key)}
                                    onChange={(event) => toggle(key, event.currentTarget.checked)}
                                    disabled={!manage}
                                  />
                                </Table.Td>
                              );
                            })}
                          </Table.Tr>
                        ))}
                      </Table.Tbody>
                    </Table>
                  </Table.ScrollContainer>
                </Stack>
              );
            }}
          />
          {manage ? (
            <Group>
              {/* Never disabled, so focus can return here from the conflict dialog. */}
              <Button type="submit" loading={replace.isPending}>
                {t('transitions.save')}
              </Button>
            </Group>
          ) : null}
        </Stack>
      </form>
      <ConflictDialog
        opened={conflict !== null}
        reapplying={replace.isPending}
        onReapply={() => {
          if (conflict) {
            save(config.version, conflict);
          }
        }}
        onDiscard={discard}
        onClose={() => setConflict(null)}
      />
    </>
  );
}
