export const CHUNK_RELOAD_STORAGE_KEY = 'taskflow.chunkReloadAt';

/** A second chunk failure within this window means reloading did not help: stop and show the error screen. */
export const CHUNK_RELOAD_GUARD_MS = 60_000;

export interface ChunkReloadEnvironment {
  target: Pick<Window, 'addEventListener' | 'removeEventListener'>;
  /** Accessing `sessionStorage` itself can throw (blocked storage), so it is resolved lazily. */
  getStorage: () => Pick<Storage, 'getItem' | 'setItem'>;
  reload: () => void;
  now: () => number;
}

function browserEnvironment(): ChunkReloadEnvironment {
  return {
    target: window,
    getStorage: () => window.sessionStorage,
    reload: () => window.location.reload(),
    now: () => Date.now(),
  };
}

/** Records this reload attempt; `false` when a recent attempt exists or the guard cannot be stored. */
function claimReload({ getStorage, now }: ChunkReloadEnvironment): boolean {
  try {
    const storage = getStorage();
    const lastAttempt = Number(storage.getItem(CHUNK_RELOAD_STORAGE_KEY));
    const current = now();
    if (lastAttempt > 0 && current - lastAttempt < CHUNK_RELOAD_GUARD_MS) {
      return false;
    }
    storage.setItem(CHUNK_RELOAD_STORAGE_KEY, String(current));
    return true;
  } catch {
    // Without storage there is no loop protection, so never reload automatically.
    return false;
  }
}

/**
 * After a deployment, an open tab may request chunk files that no longer exist.
 * Vite reports that as `vite:preloadError`; reload once so the new `index.html`
 * (and its new chunk names) is used. If the failure repeats, the error propagates
 * to the router's error screen instead of reloading in a loop.
 *
 * @returns a function that removes the listener
 */
export function installChunkReloadHandler(environment: ChunkReloadEnvironment = browserEnvironment()): () => void {
  const onPreloadError = (event: Event) => {
    if (claimReload(environment)) {
      event.preventDefault();
      environment.reload();
    }
  };

  environment.target.addEventListener('vite:preloadError', onPreloadError);
  return () => environment.target.removeEventListener('vite:preloadError', onPreloadError);
}
