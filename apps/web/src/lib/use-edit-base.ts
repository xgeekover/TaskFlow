import { type RefObject, useEffect, useRef } from 'react';

import { type EditBase, followServer } from './edit-base';

/**
 * Keeps a form's edit base (the server version and values it started from) in step with newer server data:
 * not editing → the form shows the new values; editing → the user's input is never replaced (see `followServer`).
 * The base lives in a ref because only event handlers read it.
 *
 * @param server the latest server snapshot — memoize it, it is an effect dependency
 * @param reset the form's reset (React Hook Form `reset`)
 */
export function useEditBase<V extends Record<string, unknown>>(
  server: EditBase<V>,
  isDirty: boolean,
  reset: (values: V) => void,
): RefObject<EditBase<V>> {
  const baseRef = useRef(server);

  useEffect(() => {
    const update = followServer(baseRef.current, server, isDirty);
    if (update.kind === 'reset') {
      baseRef.current = update.base;
      reset(update.base.values);
    } else if (update.kind === 'rebase') {
      baseRef.current = update.base;
    }
  }, [server, isDirty, reset]);

  return baseRef;
}
