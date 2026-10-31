import { type QueryClient, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { projectKeys } from '@/features/projects/keys';
import { taskKeys } from '@/features/tasks/keys';

export type CustomFieldDefinition = components['schemas']['CustomFieldDefinition'];
export type CustomFieldOption = components['schemas']['CustomFieldOption'];
export type CustomFieldType = components['schemas']['CustomFieldType'];
export type CustomFieldSettingsInput = components['schemas']['CustomFieldSettingsInput'];
export type CustomFieldValue = components['schemas']['CustomFieldValue'];
export type CustomFieldValueInput = components['schemas']['CustomFieldValueInput'];
export type CreateCustomFieldRequest = components['schemas']['CreateCustomFieldRequest'];
export type UpdateCustomFieldRequest = components['schemas']['UpdateCustomFieldRequest'];
export type CreateCustomFieldOptionRequest = components['schemas']['CreateCustomFieldOptionRequest'];
export type UpdateCustomFieldOptionRequest = components['schemas']['UpdateCustomFieldOptionRequest'];

/** Contract `CustomFieldType`, in its documented order (D-021). */
export const CUSTOM_FIELD_TYPES = [
  'TEXT',
  'NUMBER',
  'DATE',
  'DATETIME',
  'BOOLEAN',
  'SINGLE_SELECT',
  'MULTI_SELECT',
  'USER',
] as const satisfies readonly CustomFieldType[];

/** Only the select types have options (contract `createCustomField`, FR-165). */
export function hasOptions(fieldType: CustomFieldType): boolean {
  return fieldType === 'SINGLE_SELECT' || fieldType === 'MULTI_SELECT';
}

/**
 * The project's field definitions with their options, archived options included (contract `listCustomFields`): active
 * fields only for task forms, archived fields too for the settings screen. Ordered by the server — active first, then
 * `position`.
 */
export function customFieldsQuery(projectId: string, { includeArchived = false }: { includeArchived?: boolean } = {}) {
  return queryOptions({
    queryKey: projectKeys.customFieldList(projectId, includeArchived),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/projects/{projectId}/custom-fields', {
          params: { path: { projectId }, query: includeArchived ? { includeArchived } : {} },
          signal,
        }),
      ).items,
  });
}

/**
 * After a definition changed: every list of the project's definitions, and every task — archiving or restoring a field
 * hides or shows its values in task responses (D-021), and task forms must use the new definitions.
 */
export function refreshCustomFields(queryClient: QueryClient, projectId: string) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: projectKeys.customFields(projectId) }),
    queryClient.invalidateQueries({ queryKey: taskKeys.all }),
  ]);
}

export function useCreateCustomField(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateCustomFieldRequest) =>
      unwrap(await api.POST('/projects/{projectId}/custom-fields', { params: { path: { projectId } }, body })),
    onSuccess: () => refreshCustomFields(queryClient, projectId),
  });
}

export interface FieldUpdate {
  fieldId: string;
  /** `version` + what changes: name, `required`, `position` (0-based among active fields) or `settings`. */
  body: UpdateCustomFieldRequest;
}

export function useUpdateCustomField(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ fieldId, body }: FieldUpdate) =>
      unwrap(await api.PATCH('/custom-fields/{fieldId}', { params: { path: { fieldId } }, body })),
    onSuccess: () => refreshCustomFields(queryClient, projectId),
  });
}

/** Archive (`archive: true`) or restore a field with its `version`; values are kept either way (D-021). */
export function useSetCustomFieldArchived(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ fieldId, archive, version }: { fieldId: string; archive: boolean; version: number }) =>
      unwrap(
        archive
          ? await api.POST('/custom-fields/{fieldId}/archive', { params: { path: { fieldId } }, body: { version } })
          : await api.POST('/custom-fields/{fieldId}/restore', { params: { path: { fieldId } }, body: { version } }),
      ),
    onSuccess: () => refreshCustomFields(queryClient, projectId),
  });
}

export function useCreateCustomFieldOption(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ fieldId, body }: { fieldId: string; body: CreateCustomFieldOptionRequest }) =>
      unwrap(await api.POST('/custom-fields/{fieldId}/options', { params: { path: { fieldId } }, body })),
    onSuccess: () => refreshCustomFields(queryClient, projectId),
  });
}

/** Label, colour or `position` of an option, with the option's own `version` (the field's does not cover options). */
export function useUpdateCustomFieldOption(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ optionId, body }: { optionId: string; body: UpdateCustomFieldOptionRequest }) =>
      unwrap(await api.PATCH('/custom-field-options/{optionId}', { params: { path: { optionId } }, body })),
    onSuccess: () => refreshCustomFields(queryClient, projectId),
  });
}

/** An archived option cannot be chosen any more; values that hold it keep showing its label (D-021). */
export function useArchiveCustomFieldOption(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ optionId, version }: { optionId: string; version: number }) =>
      unwrap(
        await api.POST('/custom-field-options/{optionId}/archive', { params: { path: { optionId } }, body: { version } }),
      ),
    onSuccess: () => refreshCustomFields(queryClient, projectId),
  });
}
