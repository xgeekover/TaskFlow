import { describe, expect, it, vi } from 'vitest';

import {
  CHUNK_RELOAD_GUARD_MS,
  CHUNK_RELOAD_STORAGE_KEY,
  type ChunkReloadEnvironment,
  installChunkReloadHandler,
} from '@/app/chunk-reload';

function setup(overrides: Partial<ChunkReloadEnvironment> = {}) {
  const target = new EventTarget() as unknown as ChunkReloadEnvironment['target'];
  const store = new Map<string, string>();
  let clock = 1_000_000;
  const reload = vi.fn();
  const environment: ChunkReloadEnvironment = {
    target,
    getStorage: () => ({
      getItem: (key: string) => store.get(key) ?? null,
      setItem: (key: string, value: string) => {
        store.set(key, value);
      },
    }),
    reload,
    now: () => clock,
    ...overrides,
  };
  const uninstall = installChunkReloadHandler(environment);
  const firePreloadError = () => {
    const event = new Event('vite:preloadError', { cancelable: true });
    (target as unknown as EventTarget).dispatchEvent(event);
    return event;
  };
  const advance = (ms: number) => {
    clock += ms;
  };
  return { firePreloadError, advance, reload, store, uninstall };
}

describe('chunk reload after a deployment', () => {
  it('reloads once and swallows the first preload error', () => {
    const { firePreloadError, reload, store } = setup();

    const event = firePreloadError();

    expect(reload).toHaveBeenCalledTimes(1);
    expect(event.defaultPrevented).toBe(true);
    expect(store.get(CHUNK_RELOAD_STORAGE_KEY)).toBe('1000000');
  });

  it('does not reload again within the guard window, letting the error reach the error screen', () => {
    const { firePreloadError, advance, reload } = setup();
    firePreloadError();
    advance(CHUNK_RELOAD_GUARD_MS - 1);

    const second = firePreloadError();

    expect(reload).toHaveBeenCalledTimes(1);
    expect(second.defaultPrevented).toBe(false);
  });

  it('reloads again for a later deployment once the guard window has passed', () => {
    const { firePreloadError, advance, reload } = setup();
    firePreloadError();
    advance(CHUNK_RELOAD_GUARD_MS);

    firePreloadError();

    expect(reload).toHaveBeenCalledTimes(2);
  });

  it('never reloads when session storage is unavailable (no loop protection possible)', () => {
    const { firePreloadError, reload } = setup({
      getStorage: () => {
        throw new DOMException('Access denied', 'SecurityError');
      },
    });

    const event = firePreloadError();

    expect(reload).not.toHaveBeenCalled();
    expect(event.defaultPrevented).toBe(false);
  });

  it('stops listening after uninstall', () => {
    const { firePreloadError, reload, uninstall } = setup();
    uninstall();

    firePreloadError();

    expect(reload).not.toHaveBeenCalled();
  });
});
