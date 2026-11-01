import { notifications } from '@mantine/notifications';

/**
 * Toasts. Mantine renders each notification with `role="alert"`, so screen readers announce it (NFR-087); the text
 * carries the meaning, the colour is decoration only (NFR-084).
 */
export function notifySuccess(message: string): void {
  notifications.show({ message, color: 'teal', withBorder: true });
}

export function notifyError(message: string): void {
  notifications.show({ message, color: 'red', withBorder: true, autoClose: 10_000 });
}

/** Neither a success nor a failure — something the user did themselves, e.g. cancelling an upload. */
export function notifyInfo(message: string): void {
  notifications.show({ message, color: 'gray', withBorder: true });
}
