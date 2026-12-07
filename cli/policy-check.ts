// 에이전트용 검사 명령. 격자와 같은 run API를 호출하고 저장된 판정을 그대로 출력한다.
// 판정식을 따로 두지 않는다(P6.1).
//
// 종료 코드: 0 = 13 match + 3 unreachable, 1 = 어긋남만 있음,
// 2 = 검사 못 한 칸이 있거나(어긋남과 섞여도) 검사를 믿을 수 없음(통신·schema·시간 초과).
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { parseArgs } from 'node:util';
import { Ajv2020 } from 'ajv/dist/2020.js';

const FAULTS = ['none', 'hidden-leak', 'visible-leak', 'false-lock'];
const FIXTURE_REVISION = 1;
const REQUEST_TIMEOUT_MS = 10_000;
const POLL_MS = 500;

const read = (path: string) => JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8'));
const schema = read('../contracts/run.schema.json') as object;
// 칸 목록과 도달 불가로 인정할 칸만 읽는다. 기대 콘텐츠 비교는 검사기가 한다.
const oracle = read('../contracts/policy-oracle.json') as { cells: { cellId: string; reachable: boolean }[] };

export type Difference = { side: string; resource: string; expected: unknown; actual: unknown };
export type CellOutcome = { cellId: string; verdict: string; differences: Difference[]; reason?: string };
export type CheckResult = {
  exitCode: 0 | 1 | 2;
  runId: string;
  fault: string;
  cells: CellOutcome[];
  /** 같은 방문자로 격자를 열어 대조할 때만 쓴다. 출력하지 않는다. */
  cookies: Record<string, string>;
};
export type CheckOptions = { baseUrl: string; fault: string; json: boolean; timeoutMs: number };

type RunCell = {
  cellId: string;
  reachable: boolean;
  verdict: string | null;
  evidence?: { differences?: Difference[]; reason?: string } | null;
};
type Run = { runId: string; fault: string; status: string; buildSha: string; cells: RunCell[] };

const validate = new Ajv2020({ allErrors: true }).compile(schema);

/** 방문자 한 명의 cookie를 갖는 HTTP 호출. */
function visitor(baseUrl: string) {
  const origin = new URL(baseUrl).origin;
  const cookies: Record<string, string> = {};
  async function call(method: string, path: string, body?: unknown): Promise<unknown> {
    const response = await fetch(origin + path, {
      method,
      redirect: 'error',
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
      headers: {
        Cookie: Object.entries(cookies).map(([name, value]) => `${name}=${value}`).join('; '),
        // D29: 상태를 바꾸는 요청은 Origin이 앱과 같아야 한다.
        ...(method === 'GET' ? {} : { Origin: origin, 'X-XSRF-TOKEN': cookies['XSRF-TOKEN'] ?? '' }),
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    for (const line of response.headers.getSetCookie()) {
      const pair = line.split(';', 1)[0]!;
      const at = pair.indexOf('=');
      cookies[pair.slice(0, at)] = pair.slice(at + 1);
    }
    if (!response.ok) throw new Error(`${method} ${path}: HTTP ${response.status}`);
    const text = await response.text();
    return text ? JSON.parse(text) : undefined;
  }
  async function change(path: string, body?: unknown) {
    await call('GET', '/api/demo/csrf');
    return call('POST', path, body);
  }
  return { cookies, change, get: (path: string) => call('GET', path) };
}

/** 모양이 맞아도 집계가 불완전하거나 앞뒤가 안 맞으면 믿지 않는다. */
function verify(value: unknown, runId: string, fault: string): Run {
  if (!validate(value)) {
    const first = validate.errors![0]!;
    throw new Error(`run schema mismatch: ${first.instancePath || '/'} ${first.message}`);
  }
  const run = value as Run;
  if (run.runId !== runId || run.fault !== fault) throw new Error('run does not match the request');
  const ids = new Set(run.cells.map((it) => it.cellId));
  if (ids.size !== oracle.cells.length || oracle.cells.some((it) => !ids.has(it.cellId))) {
    throw new Error('run does not cover the 16 expected cells');
  }
  for (const expected of oracle.cells) {
    const cell = run.cells.find((it) => it.cellId === expected.cellId)!;
    const differences = cell.evidence?.differences ?? [];
    const consistent =
      cell.reachable === expected.reachable &&
      (cell.verdict === 'unreachable') === !expected.reachable &&
      cell.verdict !== null &&
      !(cell.verdict === 'match' && differences.length > 0) &&
      !(cell.verdict === 'mismatch' && differences.length === 0);
    if (!consistent) throw new Error(`inconsistent cell: ${cell.cellId}`);
  }
  return run;
}

function print(run: Run, result: CheckResult, json: boolean, out: (line: string) => void) {
  if (json) {
    const { cookies: _, ...printable } = result;
    out(JSON.stringify({ ...printable, buildSha: run.buildSha }, null, 2));
    return;
  }
  for (const cell of result.cells) {
    out(`${cell.cellId}  ${cell.verdict}${cell.reason ? `  ${cell.reason}` : ''}`);
    for (const it of cell.differences) {
      out(`  ${cell.cellId} resource=${it.resource} side=${it.side} expected=${it.expected} actual=${it.actual}`);
    }
  }
  const count = (verdict: string) => result.cells.filter((it) => it.verdict === verdict).length;
  out(
    `run=${result.runId} fault=${result.fault} build=${run.buildSha} match=${count('match')} ` +
      `mismatch=${count('mismatch')} uninspected=${count('uninspected')} unreachable=${count('unreachable')} ` +
      `exit=${result.exitCode}`,
  );
}

/** 검사를 믿을 수 없으면 던진다. 호출한 쪽에서는 exit 2다. */
export async function runCheck(options: CheckOptions, out: (line: string) => void): Promise<CheckResult> {
  const { baseUrl, fault, json, timeoutMs } = options;
  const me = visitor(baseUrl);
  await me.change('/api/demo/session');
  const created = (await me.change('/api/runs', {
    fault,
    fixtureRevision: FIXTURE_REVISION,
    idempotencyKey: crypto.randomUUID(),
  })) as { runId?: unknown };
  if (typeof created?.runId !== 'string') throw new Error('run was not created');

  const deadline = Date.now() + timeoutMs;
  let value: unknown;
  for (;;) {
    value = await me.get(`/api/runs/${encodeURIComponent(created.runId)}`);
    const status = (value as { status?: unknown })?.status;
    if (status !== 'queued' && status !== 'running') break;
    if (Date.now() >= deadline) throw new Error(`run ${created.runId} still ${status}; is the runner up?`);
    await new Promise((resolve) => setTimeout(resolve, POLL_MS));
  }
  const run = verify(value, created.runId, fault);
  const cells = run.cells.map((it) => ({
    cellId: it.cellId,
    verdict: it.verdict!,
    differences: it.evidence?.differences ?? [],
    ...(it.verdict === 'uninspected' && it.evidence?.reason ? { reason: it.evidence.reason.split('\n')[0]! } : {}),
  }));
  const any = (verdict: string) => cells.some((it) => it.verdict === verdict);
  const exitCode = any('uninspected') ? 2 : any('mismatch') ? 1 : 0;
  const result: CheckResult = { exitCode, runId: run.runId, fault, cells, cookies: me.cookies };
  print(run, result, json, out);
  return result;
}

const USAGE = `usage: policy-check --base-url <url> --fault <${FAULTS.join('|')}> [--json] [--timeout <seconds>]`;

async function main(): Promise<number> {
  try {
    const { values } = parseArgs({
      options: {
        'base-url': { type: 'string' },
        fault: { type: 'string' },
        json: { type: 'boolean', default: false },
        timeout: { type: 'string', default: '120' },
      },
    });
    const baseUrl = values['base-url'];
    const timeoutMs = Number(values.timeout) * 1000;
    if (!baseUrl || !FAULTS.includes(values.fault ?? '') || !(timeoutMs > 0)) throw new Error(USAGE);
    const result = await runCheck({ baseUrl, fault: values.fault!, json: values.json, timeoutMs }, console.log);
    return result.exitCode;
  } catch (error) {
    const cause = (error as Error & { cause?: { code?: string } }).cause?.code;
    console.error(`policy-check: ${(error as Error).message}${cause ? ` (${cause})` : ''}`);
    return 2;
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) process.exitCode = await main();
