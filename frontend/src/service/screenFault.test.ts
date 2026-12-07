import { describe, expect, it } from 'vitest';
import type { ServiceContent } from './content';
import { applyScreenFault } from './screenFault';

const granted: ServiceContent = {
  account: { plan: 'Basic', status: 'active' },
  notice: { kind: 'none' },
  free: { title: 'f', body: 'f' },
  paid: { access: 'granted', title: 'p', body: 'p' },
  video: { access: 'locked' },
  download: { access: 'locked' },
  advert: null,
};

describe('P5.1 false-lock 화면 어댑터', () => {
  it('P5.1 lock-paid면 화면의 유료 본문만 잠근다', () => {
    expect(applyScreenFault(granted, 'lock-paid')).toEqual({ ...granted, paid: { access: 'locked' } });
  });

  it('P5.1 header가 없거나 모르는 값이면 응답 그대로다', () => {
    expect(applyScreenFault(granted, null)).toBe(granted);
    expect(applyScreenFault(granted, 'unlock-all')).toBe(granted);
  });
});
