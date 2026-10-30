/** "Name (email)" for choosing a person: display names are not unique, emails are. */
export function memberOptionLabel(member: { displayName: string; email: string }): string {
  return `${member.displayName} (${member.email})`;
}
