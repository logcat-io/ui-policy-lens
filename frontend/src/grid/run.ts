// run JSON은 읽을 때 검사한다. 판정은 서버에 저장된 값을 그대로 보여 주고 화면에서 다시 계산하지 않는다.

export const RESOURCES = ['free', 'paid', 'video', 'download', 'advert'] as const;
export type Resource = (typeof RESOURCES)[number];
export type Verdict = 'match' | 'mismatch' | 'unreachable' | 'uninspected';
export type Difference = { side: 'screen' | 'server'; resource: Resource | 'notice'; expected: unknown; actual: unknown };
export type Presence = Record<Resource, boolean>;
export type ResponseEvidence = { url: string; status: number; body?: string };

export type Cell = {
  cellId: string;
  plan: string;
  status: string;
  reachable: boolean;
  reason: string | null;
  verdict: Verdict | null;
  capturedAt: string | null;
  screenshot: string | null;
  differences: Difference[];
  failure: string | null;
  screen: Presence | null;
  server: Presence | null;
  expected: Presence | null;
  responses: ResponseEvidence[];
};

export type Run = {
  runId: string;
  fault: string;
  status: 'queued' | 'running' | 'completed' | 'failed';
  createdAt: string;
  buildSha: string;
  fixtureRevision: number;
  cells: Cell[];
};

type Json = Record<string, unknown>;

function record(value: unknown, path: string): Json {
  if (typeof value !== 'object' || value === null) throw new Error(`invalid run: ${path}`);
  return value as Json;
}
function text(value: unknown, path: string): string {
  if (typeof value !== 'string') throw new Error(`invalid run: ${path}`);
  return value;
}
const optional = (value: unknown, path: string) => (value === null || value === undefined ? null : text(value, path));
function oneOf<T extends string>(value: unknown, allowed: readonly T[], path: string): T {
  if (!allowed.includes(value as T)) throw new Error(`invalid run: ${path}`);
  return value as T;
}
function list(value: unknown, path: string): unknown[] {
  if (!Array.isArray(value)) throw new Error(`invalid run: ${path}`);
  return value;
}

function presence(value: unknown, path: string): Presence | null {
  if (value === undefined || value === null) return null;
  const data = record(value, path);
  return Object.fromEntries(
    RESOURCES.map((key) => {
      if (typeof data[key] !== 'boolean') throw new Error(`invalid run: ${path}.${key}`);
      return [key, data[key]];
    }),
  ) as Presence;
}

function difference(value: unknown): Difference {
  const data = record(value, 'difference');
  return {
    side: oneOf(data.side, ['screen', 'server'] as const, 'difference.side'),
    resource: oneOf(data.resource, [...RESOURCES, 'notice'] as const, 'difference.resource'),
    expected: data.expected,
    actual: data.actual,
  };
}

function cell(value: unknown): Cell {
  const data = record(value, 'cell');
  const evidence = data.evidence ? record(data.evidence, 'evidence') : {};
  const observed = evidence.observed ? record(evidence.observed, 'observed') : {};
  const side = (name: 'screen' | 'server') =>
    observed[name] ? presence(record(observed[name], name).presence, name) : null;
  return {
    cellId: text(data.cellId, 'cellId'),
    plan: text(data.plan, 'plan'),
    status: text(data.status, 'status'),
    reachable: data.reachable === true,
    reason: optional(data.reason, 'reason'),
    verdict:
      data.verdict === null || data.verdict === undefined
        ? null
        : oneOf(data.verdict, ['match', 'mismatch', 'unreachable', 'uninspected'] as const, 'verdict'),
    capturedAt: optional(data.capturedAt, 'capturedAt'),
    screenshot: optional(data.screenshot, 'screenshot'),
    differences: list(evidence.differences ?? [], 'differences').map(difference),
    failure: optional(evidence.reason, 'evidence.reason'),
    screen: side('screen'),
    server: side('server'),
    expected: presence(evidence.expected, 'expected'),
    responses: list(evidence.responses ?? [], 'responses').map((it) => {
      const response = record(it, 'response');
      const body = optional(response.body, 'response.body');
      return {
        url: text(response.url, 'response.url'),
        status: Number(response.status),
        ...(body === null ? {} : { body }),
      };
    }),
  };
}

export function parseRun(value: unknown): Run {
  const data = record(value, 'run');
  if (data.schemaVersion !== 1) throw new Error('invalid run: schemaVersion');
  if (typeof data.fixtureRevision !== 'number') throw new Error('invalid run: fixtureRevision');
  return {
    runId: text(data.runId, 'runId'),
    fault: text(data.fault, 'fault'),
    status: oneOf(data.status, ['queued', 'running', 'completed', 'failed'] as const, 'status'),
    createdAt: text(data.createdAt, 'createdAt'),
    buildSha: text(data.buildSha, 'buildSha'),
    fixtureRevision: data.fixtureRevision,
    cells: list(data.cells, 'cells').map(cell),
  };
}

export const isPending = (run: Run) => run.status === 'queued' || run.status === 'running';
