import {
  Badge,
  Button,
  Code,
  ColorSwatch,
  Group,
  Skeleton,
  Stack,
  Table,
  Text,
  Title,
  VisuallyHidden,
} from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { ArchiveIcon } from '@/components/icons';
import { Section } from '@/components/Section';
import { useErrorText } from '@/components/use-error-text';
import { type Project, projectKeys, refreshProject } from '@/features/projects/api';
import { canManageProject } from '@/features/projects/permissions';
import { LIMITS } from '@/lib/limits';
import { notifyError, notifySuccess } from '@/lib/notify';

import {
  type CustomFieldDefinition,
  type CustomFieldOption,
  customFieldsQuery,
  hasOptions,
  refreshCustomFields,
  useArchiveCustomFieldOption,
  useSetCustomFieldArchived,
  useUpdateCustomField,
  useUpdateCustomFieldOption,
} from './api';
import { type FieldChanges, FieldFormModal } from './FieldFormModal';
import { type OptionChanges, OptionFormModal } from './OptionFormModal';

/** A confirmation that stays mounted while it closes (focus return); `open` is what shows it. */
interface Pending<T> {
  value: T;
  open: boolean;
}

/** An edit dialog session: every opening starts from a fresh form. */
interface Editing<T> {
  target: T | null;
  key: number;
  open: boolean;
}

function ArchivedMark({ label }: { label: string }) {
  return (
    <Badge variant="default" tt="none" leftSection={<ArchiveIcon size={12} />}>
      {label}
    </Badge>
  );
}

/**
 * SCR-13 custom field settings (FR-162~167): the project's fields, archived ones included, with their options. A
 * manager of a project that is not archived adds, edits, orders, archives and restores fields and manages options;
 * everyone else sees the same table read-only (AC-173). Key and type never change after creation (D-021).
 */
export function FieldSettings({ project }: { project: Project }) {
  const { t } = useTranslation('customField');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const fields = useQuery(customFieldsQuery(project.id, { includeArchived: true }));
  const update = useUpdateCustomField(project.id);
  const setArchived = useSetCustomFieldArchived(project.id);
  const manage = canManageProject(project);
  const items = useMemo(() => fields.data ?? [], [fields.data]);
  const active = items.filter((field) => !field.archived);
  const archived = items.filter((field) => field.archived);
  const limitReached = active.length >= LIMITS.activeCustomFieldsMax;
  const [editing, setEditing] = useState<Editing<CustomFieldDefinition> | null>(null);
  const [conflict, setConflict] = useState<{ fieldId: string; changes: FieldChanges } | null>(null);
  const [archiving, setArchiving] = useState<Pending<{ field: CustomFieldDefinition; version: number }> | null>(null);
  const [optionsFieldId, setOptionsFieldId] = useState<string | null>(null);
  const optionsField = items.find((field) => field.id === optionsFieldId) ?? null;
  // After a move or a restore the table re-renders; the button that was used (or its row's) gets the focus back.
  const focusAfter = useRef<string | null>(null);
  const busy = update.isPending || setArchived.isPending;

  useEffect(() => {
    if (focusAfter.current && !busy) {
      const element = document.getElementById(focusAfter.current);
      focusAfter.current = null;
      element?.focus();
    }
  }, [items, busy]);

  const refused = (error: unknown) => {
    focusAfter.current = null;
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, project.id);
    }
    void refreshCustomFields(queryClient, project.id);
    notifyError(errorText(error, { LIMIT_EXCEEDED: 'customField:form.limitExceeded' }).message);
  };

  const move = (field: CustomFieldDefinition, index: number, direction: 'up' | 'down') => {
    if (busy) {
      return;
    }
    const position = direction === 'up' ? index - 1 : index + 1;
    const atEdge = direction === 'up' ? position === 0 : position === active.length - 1;
    const opposite = direction === 'up' ? 'down' : 'up';
    focusAfter.current = `field-${field.id}-${atEdge ? opposite : direction}`;
    update.mutate(
      { fieldId: field.id, body: { version: field.version, position } },
      {
        onSuccess: (saved) => notifySuccess(t('settings.moved', { name: saved.name, position: position + 1 })),
        onError: refused,
      },
    );
  };

  const restore = (field: CustomFieldDefinition) => {
    if (busy) {
      return;
    }
    // The restored field moves up among the active ones; its row's edit button takes the focus.
    focusAfter.current = `field-${field.id}-edit`;
    setArchived.mutate(
      { fieldId: field.id, archive: false, version: field.version },
      { onSuccess: (saved) => notifySuccess(t('settings.restored', { name: saved.name })), onError: refused },
    );
  };

  const confirmArchive = async ({ field, version }: { field: CustomFieldDefinition; version: number }) => {
    try {
      await setArchived.mutateAsync({ fieldId: field.id, archive: true, version });
    } catch (error) {
      if (isApiError(error, 'VERSION_CONFLICT')) {
        const latest = error.currentVersion ?? version;
        setArchiving((current) => (current ? { ...current, value: { ...current.value, version: latest } } : null));
      }
      if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
        await refreshProject(queryClient, project.id).catch(() => undefined);
      }
      await refreshCustomFields(queryClient, project.id).catch(() => undefined);
      throw error;
    }
    setArchiving((current) => (current ? { ...current, open: false } : null));
    focusAfter.current = `field-${field.id}-restore`;
    notifySuccess(t('settings.archived', { name: field.name }));
  };

  const reapply = (pending: { fieldId: string; changes: FieldChanges }) => {
    const latest = items.find((field) => field.id === pending.fieldId);
    if (!latest) {
      setConflict(null);
      return;
    }
    update.mutate(
      { fieldId: latest.id, body: { version: latest.version, ...pending.changes } },
      {
        onSuccess: (saved) => {
          setConflict(null);
          notifySuccess(t('form.saved', { name: saved.name }));
        },
        onError: (error) => {
          if (isApiError(error, 'VERSION_CONFLICT')) {
            void queryClient.refetchQueries({ queryKey: projectKeys.customFields(project.id) });
            return;
          }
          setConflict(null);
          refused(error);
        },
      },
    );
  };

  const typeLabel = (field: CustomFieldDefinition) => t(`type.${field.fieldType}`);

  return (
    <Stack gap="lg">
      <Section
        id="custom-fields"
        title={t('settings.title')}
        description={t('settings.description', LIMITS)}
        actions={
          manage ? (
            <Stack gap={4} align="flex-start">
              <Button
                disabled={limitReached || !fields.isSuccess}
                onClick={() => setEditing({ target: null, key: Date.now(), open: true })}
              >
                {t('settings.add')}
              </Button>
              {limitReached ? <Text size="sm">{t('settings.limitReached', LIMITS)}</Text> : null}
            </Stack>
          ) : null
        }
      >
        {project.archived ? (
          <Text size="sm">{t('settings.archivedProjectHint')}</Text>
        ) : manage ? null : (
          <Text size="sm">{t('settings.readOnlyHint')}</Text>
        )}
        {fields.isPending ? (
          <Stack gap="xs" role="status">
            <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
            {[0, 1, 2].map((index) => (
              <Skeleton key={index} height={36} aria-hidden="true" />
            ))}
          </Stack>
        ) : fields.isError ? (
          <ErrorAlert error={fields.error} onRetry={() => void fields.refetch()} />
        ) : items.length === 0 ? (
          <Stack gap={4}>
            <Title order={3} size="h5">
              {t('settings.emptyTitle')}
            </Title>
            {manage ? <Text size="sm">{t('settings.emptyDescription')}</Text> : null}
          </Stack>
        ) : (
          <>
            <Text size="sm">{t('settings.total', { active: active.length, archived: archived.length })}</Text>
            <Table.ScrollContainer minWidth={manage ? 820 : 600}>
              <Table striped verticalSpacing="xs">
                <Table.Caption>{t('settings.tableCaption')}</Table.Caption>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th scope="col">{t('settings.columnName')}</Table.Th>
                    <Table.Th scope="col">{t('settings.columnKey')}</Table.Th>
                    <Table.Th scope="col">{t('settings.columnType')}</Table.Th>
                    <Table.Th scope="col">{t('settings.columnRequired')}</Table.Th>
                    <Table.Th scope="col">{t('settings.columnState')}</Table.Th>
                    {manage ? <Table.Th scope="col">{t('settings.columnOrder')}</Table.Th> : null}
                    <Table.Th scope="col">{t('settings.columnActions')}</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {[...active, ...archived].map((field) => {
                    const index = active.indexOf(field);
                    return (
                      <Table.Tr key={field.id}>
                        <Table.Th scope="row" fw={500}>
                          {field.name}
                        </Table.Th>
                        <Table.Td>
                          <Code>{field.fieldKey}</Code>
                        </Table.Td>
                        <Table.Td>{typeLabel(field)}</Table.Td>
                        <Table.Td>{field.required ? t('settings.required') : t('settings.optional')}</Table.Td>
                        <Table.Td>
                          {field.archived ? <ArchivedMark label={t('settings.stateArchived')} /> : t('settings.stateActive')}
                        </Table.Td>
                        {manage ? (
                          <Table.Td>
                            {field.archived ? null : (
                              <Group gap={4} wrap="nowrap">
                                <Button
                                  id={`field-${field.id}-up`}
                                  size="compact-sm"
                                  variant="default"
                                  aria-label={t('settings.moveUpFor', { name: field.name })}
                                  disabled={index === 0}
                                  onClick={() => move(field, index, 'up')}
                                >
                                  {t('settings.moveUp')}
                                </Button>
                                <Button
                                  id={`field-${field.id}-down`}
                                  size="compact-sm"
                                  variant="default"
                                  aria-label={t('settings.moveDownFor', { name: field.name })}
                                  disabled={index === active.length - 1}
                                  onClick={() => move(field, index, 'down')}
                                >
                                  {t('settings.moveDown')}
                                </Button>
                              </Group>
                            )}
                          </Table.Td>
                        ) : null}
                        <Table.Td>
                          <Group gap={4} wrap="wrap">
                            {manage && !field.archived ? (
                              <Button
                                id={`field-${field.id}-edit`}
                                size="compact-sm"
                                variant="default"
                                aria-label={t('settings.editFor', { name: field.name })}
                                onClick={() => setEditing({ target: field, key: Date.now(), open: true })}
                              >
                                {t('settings.edit')}
                              </Button>
                            ) : null}
                            {hasOptions(field.fieldType) ? (
                              <Button
                                id={`field-${field.id}-options`}
                                size="compact-sm"
                                variant="default"
                                aria-label={t('settings.optionsFor', { name: field.name })}
                                aria-expanded={optionsFieldId === field.id}
                                aria-controls={optionsFieldId === field.id ? 'field-options' : undefined}
                                onClick={() => setOptionsFieldId(optionsFieldId === field.id ? null : field.id)}
                              >
                                {t('settings.options')}
                              </Button>
                            ) : null}
                            {manage && !field.archived ? (
                              <Button
                                size="compact-sm"
                                variant="default"
                                aria-label={t('settings.archiveFor', { name: field.name })}
                                onClick={() => setArchiving({ value: { field, version: field.version }, open: true })}
                              >
                                {t('settings.archive')}
                              </Button>
                            ) : null}
                            {manage && field.archived ? (
                              <Button
                                id={`field-${field.id}-restore`}
                                size="compact-sm"
                                variant="default"
                                aria-label={t('settings.restoreFor', { name: field.name })}
                                disabled={limitReached}
                                onClick={() => restore(field)}
                              >
                                {t('settings.restore')}
                              </Button>
                            ) : null}
                          </Group>
                        </Table.Td>
                      </Table.Tr>
                    );
                  })}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
          </>
        )}
      </Section>

      {optionsField ? (
        <FieldOptions
          key={optionsField.id}
          project={project}
          field={optionsField}
          onClose={() => {
            const opener = `field-${optionsField.id}-options`;
            setOptionsFieldId(null);
            document.getElementById(opener)?.focus();
          }}
        />
      ) : null}

      {manage ? (
        <FieldFormModal
          opened={editing?.open ?? false}
          onClose={() => setEditing((current) => (current ? { ...current, open: false } : null))}
          project={project}
          field={editing?.target ?? null}
          sessionKey={editing?.key ?? 0}
          onConflict={(fieldId, changes) => {
            setEditing((current) => (current ? { ...current, open: false } : null));
            void queryClient
              .refetchQueries({ queryKey: projectKeys.customFields(project.id) })
              .catch(() => undefined)
              .then(() => setConflict({ fieldId, changes }));
          }}
          onSaved={(saved, created) => {
            setEditing((current) => (current ? { ...current, open: false } : null));
            notifySuccess(created ? t('form.created', { name: saved.name }) : t('form.saved', { name: saved.name }));
          }}
        />
      ) : null}
      <ConflictDialog
        opened={conflict !== null}
        reapplying={update.isPending}
        onReapply={() => {
          if (conflict) {
            reapply(conflict);
          }
        }}
        onDiscard={() => setConflict(null)}
        onClose={() => setConflict(null)}
      />
      <ConfirmDialog
        opened={archiving?.open ?? false}
        targetKey={archiving?.value.field.id ?? 'none'}
        title={t('settings.archiveTitle')}
        confirmLabel={t('settings.archiveSubmit')}
        danger
        onClose={() => setArchiving((current) => (current ? { ...current, open: false } : null))}
        onConfirm={() => (archiving ? confirmArchive(archiving.value) : Promise.resolve())}
        // The row stays (now archived) but its archive button goes; the restore button takes the focus.
        focusAfterSuccess={() =>
          archiving ? document.getElementById(`field-${archiving.value.field.id}-restore`) : null
        }
      >
        {archiving ? (
          <Stack gap="xs">
            <Text fw={700}>{t('settings.archiveConfirm', { name: archiving.value.field.name })}</Text>
            <Text size="sm">{t('settings.archiveConsequences')}</Text>
          </Stack>
        ) : null}
      </ConfirmDialog>
    </Stack>
  );
}

interface FieldOptionsProps {
  project: Project;
  field: CustomFieldDefinition;
  onClose: () => void;
}

/**
 * The options of one select field (FR-165, AC-165): add, edit (label, colour), order and archive. An archived option
 * cannot be chosen again, but values that hold it keep its label (D-021); there is no restore for options. Options of
 * an archived field cannot change (409 `CUSTOM_FIELD_ARCHIVED` — the field is restored first).
 */
function FieldOptions({ project, field, onClose }: FieldOptionsProps) {
  const { t } = useTranslation('customField');
  const { t: tWorkflow } = useTranslation('workflow');
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const update = useUpdateCustomFieldOption(project.id);
  const archive = useArchiveCustomFieldOption(project.id);
  const editable = canManageProject(project) && !field.archived;
  const active = field.options.filter((option) => !option.archived);
  const archived = field.options.filter((option) => option.archived);
  const limitReached = active.length >= LIMITS.activeOptionsPerFieldMax;
  const [editing, setEditing] = useState<Editing<CustomFieldOption> | null>(null);
  const [conflict, setConflict] = useState<{ optionId: string; changes: OptionChanges } | null>(null);
  const [archiving, setArchiving] = useState<Pending<{ option: CustomFieldOption; version: number }> | null>(null);
  const focusAfter = useRef<string | null>(null);

  useEffect(() => {
    // The section opens below the table: the focus moves to its heading (NFR-083).
    document.getElementById('field-options-heading')?.focus();
  }, []);

  useEffect(() => {
    if (focusAfter.current && !update.isPending) {
      const element = document.getElementById(focusAfter.current);
      focusAfter.current = null;
      element?.focus();
    }
  }, [field, update.isPending]);

  const refused = (error: unknown) => {
    focusAfter.current = null;
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, project.id);
    }
    void refreshCustomFields(queryClient, project.id);
    notifyError(errorText(error).message);
  };

  const move = (option: CustomFieldOption, index: number, direction: 'up' | 'down') => {
    if (update.isPending) {
      return;
    }
    const position = direction === 'up' ? index - 1 : index + 1;
    const atEdge = direction === 'up' ? position === 0 : position === active.length - 1;
    const opposite = direction === 'up' ? 'down' : 'up';
    focusAfter.current = `option-${option.id}-${atEdge ? opposite : direction}`;
    update.mutate(
      { optionId: option.id, body: { version: option.version, position } },
      {
        onSuccess: (saved) => notifySuccess(t('options.moved', { label: saved.label, position: position + 1 })),
        onError: refused,
      },
    );
  };

  const confirmArchive = async ({ option, version }: { option: CustomFieldOption; version: number }) => {
    try {
      await archive.mutateAsync({ optionId: option.id, version });
    } catch (error) {
      if (isApiError(error, 'VERSION_CONFLICT')) {
        const latest = error.currentVersion ?? version;
        setArchiving((current) => (current ? { ...current, value: { ...current.value, version: latest } } : null));
      }
      await refreshCustomFields(queryClient, project.id).catch(() => undefined);
      throw error;
    }
    setArchiving((current) => (current ? { ...current, open: false } : null));
    notifySuccess(t('options.archived', { label: option.label }));
  };

  const reapply = (pending: { optionId: string; changes: OptionChanges }) => {
    const latest = field.options.find((option) => option.id === pending.optionId);
    if (!latest) {
      setConflict(null);
      return;
    }
    update.mutate(
      { optionId: latest.id, body: { version: latest.version, ...pending.changes } },
      {
        onSuccess: (saved) => {
          setConflict(null);
          notifySuccess(t('options.saved', { label: saved.label }));
        },
        onError: (error) => {
          if (isApiError(error, 'VERSION_CONFLICT')) {
            void queryClient.refetchQueries({ queryKey: projectKeys.customFields(project.id) });
            return;
          }
          setConflict(null);
          refused(error);
        },
      },
    );
  };

  return (
    <Section
      id="field-options"
      title={t('options.title', { name: field.name })}
      description={t('options.description')}
      actions={
        <Group gap="sm">
          {editable ? (
            <Button
              disabled={limitReached}
              onClick={() => setEditing({ target: null, key: Date.now(), open: true })}
            >
              {t('options.add')}
            </Button>
          ) : null}
          <Button variant="default" onClick={onClose}>
            {t('options.close')}
          </Button>
        </Group>
      }
    >
      {field.archived ? <Text size="sm">{t('options.archivedFieldHint')}</Text> : null}
      {limitReached && editable ? <Text size="sm">{t('options.limitReached', LIMITS)}</Text> : null}
      {field.options.length === 0 ? (
        <Text size="sm">{t('options.empty')}</Text>
      ) : (
        <Table.ScrollContainer minWidth={editable ? 680 : 420}>
          <Table striped verticalSpacing="xs">
            <Table.Caption>{t('options.tableCaption', { name: field.name })}</Table.Caption>
            <Table.Thead>
              <Table.Tr>
                <Table.Th scope="col">{t('options.columnLabel')}</Table.Th>
                <Table.Th scope="col">{t('options.columnColor')}</Table.Th>
                <Table.Th scope="col">{t('options.columnState')}</Table.Th>
                {editable ? <Table.Th scope="col">{t('options.columnOrder')}</Table.Th> : null}
                {editable ? <Table.Th scope="col">{t('options.columnActions')}</Table.Th> : null}
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {[...active, ...archived].map((option) => {
                const index = active.indexOf(option);
                return (
                  <Table.Tr key={option.id}>
                    <Table.Th scope="row" fw={500}>
                      {option.label}
                    </Table.Th>
                    <Table.Td>
                      {option.color ? (
                        <Group gap={6} wrap="nowrap">
                          <ColorSwatch color={option.color} size={14} aria-hidden="true" />
                          <Text size="sm">{option.color}</Text>
                        </Group>
                      ) : (
                        <Text size="sm">{tWorkflow('statuses.colorDefault')}</Text>
                      )}
                    </Table.Td>
                    <Table.Td>
                      {option.archived ? <ArchivedMark label={t('options.stateArchived')} /> : t('options.stateActive')}
                    </Table.Td>
                    {editable ? (
                      <Table.Td>
                        {option.archived ? null : (
                          <Group gap={4} wrap="nowrap">
                            <Button
                              id={`option-${option.id}-up`}
                              size="compact-sm"
                              variant="default"
                              aria-label={t('options.moveUpFor', { label: option.label })}
                              disabled={index === 0}
                              onClick={() => move(option, index, 'up')}
                            >
                              {t('settings.moveUp')}
                            </Button>
                            <Button
                              id={`option-${option.id}-down`}
                              size="compact-sm"
                              variant="default"
                              aria-label={t('options.moveDownFor', { label: option.label })}
                              disabled={index === active.length - 1}
                              onClick={() => move(option, index, 'down')}
                            >
                              {t('settings.moveDown')}
                            </Button>
                          </Group>
                        )}
                      </Table.Td>
                    ) : null}
                    {editable ? (
                      <Table.Td>
                        <Group gap={4} wrap="wrap">
                          <Button
                            size="compact-sm"
                            variant="default"
                            aria-label={t('options.editFor', { label: option.label })}
                            onClick={() => setEditing({ target: option, key: Date.now(), open: true })}
                          >
                            {t('settings.edit')}
                          </Button>
                          {option.archived ? null : (
                            <Button
                              size="compact-sm"
                              variant="default"
                              aria-label={t('options.archiveFor', { label: option.label })}
                              onClick={() => setArchiving({ value: { option, version: option.version }, open: true })}
                            >
                              {t('settings.archive')}
                            </Button>
                          )}
                        </Group>
                      </Table.Td>
                    ) : null}
                  </Table.Tr>
                );
              })}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      )}
      {editable ? (
        <OptionFormModal
          opened={editing?.open ?? false}
          onClose={() => setEditing((current) => (current ? { ...current, open: false } : null))}
          project={project}
          field={field}
          option={editing?.target ?? null}
          sessionKey={editing?.key ?? 0}
          onConflict={(optionId, changes) => {
            setEditing((current) => (current ? { ...current, open: false } : null));
            void queryClient
              .refetchQueries({ queryKey: projectKeys.customFields(project.id) })
              .catch(() => undefined)
              .then(() => setConflict({ optionId, changes }));
          }}
          onSaved={(saved, created) => {
            setEditing((current) => (current ? { ...current, open: false } : null));
            notifySuccess(created ? t('options.created', { label: saved.label }) : t('options.saved', { label: saved.label }));
          }}
        />
      ) : null}
      <ConflictDialog
        opened={conflict !== null}
        reapplying={update.isPending}
        onReapply={() => {
          if (conflict) {
            reapply(conflict);
          }
        }}
        onDiscard={() => setConflict(null)}
        onClose={() => setConflict(null)}
      />
      <ConfirmDialog
        opened={archiving?.open ?? false}
        targetKey={archiving?.value.option.id ?? 'none'}
        title={t('options.archiveTitle')}
        confirmLabel={t('options.archiveSubmit')}
        danger
        onClose={() => setArchiving((current) => (current ? { ...current, open: false } : null))}
        onConfirm={() => (archiving ? confirmArchive(archiving.value) : Promise.resolve())}
        focusAfterSuccess={() => document.getElementById('field-options-heading')}
      >
        {archiving ? (
          <Stack gap="xs">
            <Text fw={700}>{t('options.archiveConfirm', { label: archiving.value.option.label })}</Text>
            <Text size="sm">{t('options.archiveConsequences')}</Text>
          </Stack>
        ) : null}
      </ConfirmDialog>
    </Section>
  );
}
