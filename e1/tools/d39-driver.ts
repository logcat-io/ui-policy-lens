// D39 시험 구동기. 운영형 compose의 runner 컨테이너 안에서 공개 HTTPS(lens.test:8060)만 호출한다.
// 방문자 생성은 IP당 분당 5회 제한을 지키도록 간격을 둔다. 제한을 풀지 않는다.
import { appendFileSync } from 'node:fs';
import { parseArgs } from 'node:util';

const { values } = parseArgs({ options: { phase: { type: 'string' }, label: { type: 'string', default: '' }, out: { type: 'string', default: '/out/driver.jsonl' } } });
const origin = process.env.LENS_SERVICE_BASE_URL ?? 'https://lens.test:8060';
const out = values.out!;
const log = (entry: Record<string, unknown>) => appendFileSync(out, `${JSON.stringify(entry)}\n`);
const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

const creations: number[] = [];
/** 새 방문자 생성은 60초에 4번까지만(제한 5회 아래). */
async function paceCreation() {
  for (;;) {
    const now = Date.now();
    while (creations.length && now - creations[0]! > 60_000) creations.shift();
    if (creations.length < 4) break;
    await sleep(creations[0]! + 60_500 - now);
  }
  creations.push(Date.now());
}

class Visitor {
  private cookies = new Map<string, string>();
  private async call(method: string, path: string, body?: unknown) {
    const response = await fetch(origin + path, {
      method,
      redirect: 'error',
      headers: {
        Cookie: [...this.cookies].map(([name, value]) => `${name}=${value}`).join('; '),
        ...(method === 'GET' ? {} : { Origin: origin, 'X-XSRF-TOKEN': this.cookies.get('XSRF-TOKEN') ?? '', 'Content-Type': 'application/json' }),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    for (const line of response.headers.getSetCookie()) {
      const [pair] = line.split(';');
      const [name, ...rest] = pair!.split('=');
      this.cookies.set(name!, rest.join('='));
    }
    return response;
  }
  static async create(fault = 'none') {
    await paceCreation();
    const visitor = new Visitor();
    await visitor.call('GET', '/api/demo/csrf');
    const response = await visitor.call('POST', `/api/demo/session?fault=${fault}`);
    if (!response.ok) throw new Error(`session ${response.status}`);
    return visitor;
  }
  async startRun(fault = 'none') {
    const response = await this.call('POST', '/api/runs', { fault, fixtureRevision: 1, idempotencyKey: crypto.randomUUID() });
    return { status: response.status, runId: response.ok ? ((await response.json()) as { runId: string }).runId : null };
  }
  async wait(runId: string, timeoutMs = 180_000) {
    const started = Date.now();
    for (;;) {
      const run = (await (await this.call('GET', `/api/runs/${runId}`)).json()) as { status: string; cells: { verdict: string | null }[] };
      if (run.status === 'completed' || run.status === 'failed') {
        const count = (verdict: string) => run.cells.filter((cell) => cell.verdict === verdict).length;
        return { status: run.status, match: count('match'), mismatch: count('mismatch'), uninspected: count('uninspected'), unreachable: count('unreachable') };
      }
      if (Date.now() - started > timeoutMs) return { status: 'timeout', match: 0, mismatch: 0, uninspected: 0, unreachable: 0 };
      await sleep(500);
    }
  }
  async runAndWait(phase: string, label: string) {
    const started = performance.now();
    const { status, runId } = await this.startRun();
    if (!runId) {
      log({ phase, label, httpStatus: status });
      return;
    }
    const result = await this.wait(runId);
    log({ phase, label, runId, clientMs: Math.round(performance.now() - started), ...result });
  }
}

switch (values.phase) {
  case 'one': {
    await (await Visitor.create()).runAndWait('cold', values.label!);
    break;
  }
  case 'warm': {
    // owner 한 명의 누적 run은 20개까지라 두 명이 10개씩 맡는다.
    for (const owner of ['A', 'B']) {
      const visitor = await Visitor.create();
      for (let index = 1; index <= 10; index++) await visitor.runAndWait('warm', `${owner}${index}`);
    }
    break;
  }
  case 'pairs': {
    const [a, b] = [await Visitor.create(), await Visitor.create()];
    for (let index = 1; index <= 10; index++) await Promise.all([a.runAndWait('pair', `${index}A`), b.runAndWait('pair', `${index}B`)]);
    break;
  }
  case 'queue-fill': {
    // runner가 멈춘 상태에서 대기 6개를 채우고 7번째는 거부되는지 본다.
    const owners: Visitor[] = [];
    for (let index = 1; index <= 7; index++) owners.push(await Visitor.create());
    const results = [];
    for (const [index, owner] of owners.entries()) {
      const started = await owner.startRun();
      log({ phase: 'queue', label: `fill-${index + 1}`, httpStatus: started.status, runId: started.runId });
      results.push({ owner, runId: started.runId });
    }
    await writeWaiters(results);
    break;
  }
  default:
    throw new Error('usage: --phase one|warm|pairs|queue-fill');
}

async function writeWaiters(results: { owner: Visitor; runId: string | null }[]) {
  // runner를 다시 켠 뒤 모든 run이 끝나길 기다린다.
  for (const { owner, runId } of results) {
    if (!runId) continue;
    const done = await owner.wait(runId, 600_000);
    log({ phase: 'queue', label: 'done', runId, ...done });
  }
}
