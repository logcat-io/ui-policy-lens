// 순수 대조. 서버의 `access`·`allowed` 값을 정답으로 쓰지 않는다.

export const RESOURCES = ['free', 'paid', 'video', 'download', 'advert'] as const;
export type Resource = (typeof RESOURCES)[number];
export type Presence = Record<Resource, boolean>;
export type Observation = { presence: Presence; notice: string };

export type OracleCell = {
  cellId: string;
  plan: string;
  status: string;
  reachable: boolean;
  expected?: Presence;
  notice?: string;
};

export type Difference = { side: 'screen' | 'server'; resource: Resource | 'notice'; expected: unknown; actual: unknown };
export type Verdict =
  | { verdict: 'match' | 'mismatch'; differences: Difference[] }
  | { verdict: 'uninspected'; reason: string; differences: Difference[] };

export function compareCell(
  cell: OracleCell,
  observed: { screen: Observation; server: Observation },
): Verdict {
  const { expected, notice } = cell;
  if (!expected || notice === undefined) {
    return { verdict: 'uninspected', reason: `no expectation for ${cell.cellId}`, differences: [] };
  }
  const differences: Difference[] = [];
  for (const side of ['screen', 'server'] as const) {
    for (const resource of RESOURCES) {
      const actual = observed[side].presence[resource];
      if (actual !== expected[resource]) differences.push({ side, resource, expected: expected[resource], actual });
    }
    if (observed[side].notice !== notice) {
      differences.push({ side, resource: 'notice', expected: notice, actual: observed[side].notice });
    }
  }
  return { verdict: differences.length === 0 ? 'match' : 'mismatch', differences };
}
