import { screen } from '@testing-library/react';

/**
 * A password input by its label. Password inputs have no ARIA role, and the show/hide button next to each one has an
 * accessible name too, so the query is limited to `<input>` and to the exact label (Mantine appends " *" when required).
 */
export function passwordInput(label: string): HTMLInputElement {
  const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return screen.getByLabelText(new RegExp(`^${escaped}\\s*\\*?$`), { selector: 'input' });
}

export function textbox(name: string): HTMLInputElement {
  return screen.getByRole('textbox', { name });
}
