/**
 * The reset link carries its token in the URL fragment, `…/password-reset/confirm#token=<token>` (D-044, ADR-005 §3.5):
 * browsers never send the fragment to a server, so it cannot end up in access logs or a `Referer` header.
 * A token in the query string is deliberately not read.
 */
export function readResetToken(hash: string): string | null {
  const token = new URLSearchParams(hash.replace(/^#/, '')).get('token');
  return token ? token : null;
}
