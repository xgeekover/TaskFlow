/**
 * The types the server lets through (D-025, contract `Attachment.contentType` — judged from the bytes, stored without
 * parameters, D-073) → their name in `attachment:type.*`. Another type (a newer server) is shown as it is.
 */
const TYPE_NAMES = {
  'image/png': 'png',
  'image/jpeg': 'jpeg',
  'image/gif': 'gif',
  'image/webp': 'webp',
  'application/pdf': 'pdf',
  'text/plain': 'text',
  'text/csv': 'csv',
  'application/vnd.openxmlformats-officedocument.wordprocessingml.document': 'docx',
  'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': 'xlsx',
  'application/vnd.openxmlformats-officedocument.presentationml.presentation': 'pptx',
  'application/zip': 'zip',
} as const;

export type FileTypeName = (typeof TYPE_NAMES)[keyof typeof TYPE_NAMES];

export function fileTypeName(contentType: string): FileTypeName | null {
  return Object.prototype.hasOwnProperty.call(TYPE_NAMES, contentType)
    ? TYPE_NAMES[contentType as keyof typeof TYPE_NAMES]
    : null;
}
