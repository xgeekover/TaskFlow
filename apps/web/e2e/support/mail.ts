/**
 * Mail the API sent to Mailpit (compose — SMTP 1025, API 8025; D-003), read with Node's own `fetch` rather than
 * Playwright's request API so that a message — a password reset mail holds a live token — never lands in a trace or
 * report. Callers must not log what these return; assert on redacted values instead.
 *
 * The Mailpit is the one the E2E API sends to (e2e-services.ts, D-137): locally `E2E_MAILPIT_URL` or
 * http://localhost:8025, with `E2E_SERVICES=sandbox` the sandbox's own (`http://<E2E_SANDBOX_HOST>:<Mailpit port>`).
 */
import { e2eServices } from './start-api';

const MAILPIT_URL = e2eServices().mailpitUrl;

export interface MailSummary {
  ID: string;
  Subject: string;
}

export interface Mail extends MailSummary {
  Text: string;
}

async function mailpit<T>(path: string): Promise<T> {
  let response: Response;
  try {
    response = await fetch(`${MAILPIT_URL}${path}`);
  } catch (error) {
    throw new Error(
      `Mailpit is not reachable at ${MAILPIT_URL} (${String(error)}). Start it with ${e2eServices().startHint}.`,
    );
  }
  if (!response.ok) {
    throw new Error(`Mailpit ${path.split('?')[0]}: HTTP ${response.status}`);
  }
  return (await response.json()) as T;
}

/** Messages addressed to `address`, newest first. */
export async function mailTo(address: string): Promise<MailSummary[]> {
  const query = encodeURIComponent(`to:"${address}"`);
  return (await mailpit<{ messages: MailSummary[] }>(`/api/v1/search?query=${query}`)).messages;
}

export async function readMail(id: string): Promise<Mail> {
  return mailpit<Mail>(`/api/v1/message/${encodeURIComponent(id)}`);
}

/** The URL with any `token=` value replaced — safe to show in an assertion message. */
export function redactToken(url: string): string {
  return url.replace(/([?#&]token=)[^&#\s]*/g, '$1<token>');
}
