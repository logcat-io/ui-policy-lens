import { describe, expect, it } from 'vitest';
import oracle from '../../../contracts/policy-oracle.json';
import { compareCell, type Observation } from './compare';

const cell = oracle.cells.find((it) => it.cellId === 'basic-expired')!;
const locked: Observation = {
  presence: { free: true, paid: false, video: false, download: false, advert: true },
  notice: 'resubscribe',
};

describe('P4.1 기대값 표', () => {
  it('P4.1 cellId 16개가 유일하고 도달 불가는 Free의 3칸이다', () => {
    expect(new Set(oracle.cells.map((it) => it.cellId)).size).toBe(16);
    expect(oracle.cells.filter((it) => !it.reachable).map((it) => it.cellId)).toEqual([
      'free-past_due',
      'free-cancel_scheduled',
      'free-expired',
    ]);
  });
});

describe('P5.1 화면과 응답을 각각 권한 표와 비교한다', () => {
  it('P5.1 응답에만 유료 본문이 있으면 server/paid 차이 1건이다', () => {
    const leaked = { ...locked, presence: { ...locked.presence, paid: true } };

    expect(compareCell(cell, { screen: locked, server: leaked })).toEqual({
      verdict: 'mismatch',
      differences: [{ side: 'server', resource: 'paid', expected: false, actual: true }],
    });
  });

  it('P5.3 기대값이 없는 칸은 일치가 아니라 uninspected다', () => {
    const unreachable = oracle.cells.find((it) => !it.reachable)!;

    expect(compareCell(unreachable, { screen: locked, server: locked }).verdict).toBe('uninspected');
  });
});
