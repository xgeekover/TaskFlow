import type { CustomFieldDefinition, CustomFieldValue } from './api';

/** How the screen writes dates, numbers and yes/no in the current language (see `useFormatters`). */
export interface ValueFormat {
  date: (isoDate: string) => string;
  dateTime: (isoTimestamp: string) => string;
  number: (value: number, decimalPlaces: number | null) => string;
  yes: string;
  no: string;
}

/**
 * A stored custom field value as text for a table cell (FR-086): dates and times in my language and time zone (a DATE
 * is never shifted — ADR-007 §3.6), numbers with the field's display decimals, options by their label — archived
 * options included, since a task keeps the option it has (D-062) — and people by their name. An option the definition
 * no longer lists shows nothing rather than an ID.
 */
export function customFieldValueText(
  value: CustomFieldValue,
  definition: Pick<CustomFieldDefinition, 'options' | 'settings'>,
  format: ValueFormat,
): string {
  const label = (optionId: string) => definition.options.find((option) => option.id === optionId)?.label;
  switch (value.fieldType) {
    case 'TEXT':
      return value.value;
    case 'NUMBER':
      return format.number(value.value, definition.settings.decimalPlaces);
    case 'DATE':
      return format.date(value.value);
    case 'DATETIME':
      return format.dateTime(value.value);
    case 'BOOLEAN':
      return value.value ? format.yes : format.no;
    case 'SINGLE_SELECT':
      return label(value.value) ?? '';
    case 'MULTI_SELECT':
      return value.value.flatMap((optionId) => label(optionId) ?? []).join(', ');
    case 'USER':
      return value.user.displayName;
  }
}
