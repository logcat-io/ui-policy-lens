import { describe, expect, it, vi } from 'vitest';
import type { Browser } from 'playwright';
import { ensureBrowser } from './worker.ts';

describe('검사기 브라우저 복구', () => {
  it('연결이 살아 있으면 그대로 쓴다', async () => {
    const alive = { isConnected: () => true } as Browser;
    const launch = vi.fn();
    expect(await ensureBrowser(alive, launch)).toBe(alive);
    expect(launch).not.toHaveBeenCalled();
  });

  it('브라우저가 죽었으면 새로 띄운다', async () => {
    const dead = { isConnected: () => false } as Browser;
    const fresh = { isConnected: () => true } as Browser;
    expect(await ensureBrowser(dead, async () => fresh)).toBe(fresh);
  });
});
