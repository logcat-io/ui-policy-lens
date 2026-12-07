// 앱에서 대기 중인 run을 가져와 칸마다 새 browser context로 검사한다. 인바운드 포트가 없다.
import { createHash } from 'node:crypto';
import { appendFileSync, readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { chromium, type Browser, type BrowserContext, type Page } from 'playwright';
import { inspectCell, type CellEvidence } from './collect/collectCell.ts';
import type { OracleCell } from './compare/compare.ts';
import { parseOrigin, parseSessionCookie } from './sessionCookie.ts';

export type WorkerOptions = {
  /** 개발·테스트: 내부 API와 화면이 같은 origin이다. */
  baseUrl?: string;
  /** 배포: claim·bootstrap·record·finish는 내부 origin으로만 보낸다. */
  internalBaseUrl?: string;
  /** 배포: 화면은 방문자가 받는 공개 HTTPS origin에서만 본다. */
  serviceBaseUrl?: string;
  key: string;
  browser: Browser;
  /** run 하나의 제한 시간. 넘으면 남은 칸은 검사 못 함이다. */
  runTimeoutMs?: number;
  /** 캡처 실패 조건을 만드는 테스트용. */
  beforeCapture?: (cellId: string, page: Page) => Promise<void>;
};

type Claim = { runId: string; attemptId: string; fault: string; cells: { cellId: string; token: string }[] };

const RUN_TIMEOUT_MS = 60_000;
const oracleSource = readFileSync(new URL('../../contracts/policy-oracle.json', import.meta.url), 'utf8');
const oracle = JSON.parse(oracleSource) as { cells: OracleCell[] };
export const oracleRevision = createHash('sha256').update(oracleSource).digest('hex').slice(0, 12);

type Origins = { internal: string; service: string; split: boolean };

/** baseUrl 하나면 한 origin, 둘이면 분리 모드다. 섞어 쓰지 않는다. */
export function originsOf(options: WorkerOptions): Origins {
  const { baseUrl, internalBaseUrl, serviceBaseUrl } = options;
  if (internalBaseUrl !== undefined || serviceBaseUrl !== undefined) {
    if (baseUrl !== undefined || !internalBaseUrl || !serviceBaseUrl) {
      throw new Error('internalBaseUrl and serviceBaseUrl must be given together, without baseUrl');
    }
    const service = parseOrigin(serviceBaseUrl);
    if (!service.startsWith('https://')) throw new Error('serviceBaseUrl must be https');
    return { internal: parseOrigin(internalBaseUrl), service, split: true };
  }
  if (!baseUrl) throw new Error('baseUrl is required');
  return { internal: baseUrl, service: baseUrl, split: false };
}

function post(options: WorkerOptions, path: string, body?: unknown) {
  return fetch(`${originsOf(options).internal}/api/internal${path}`, {
    method: 'POST',
    // key가 다른 주소로 따라가지 않게 한다.
    redirect: 'error',
    headers: { 'X-Lens-Runner-Key': options.key, 'Content-Type': 'application/json' },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    signal: AbortSignal.timeout(10_000),
  });
}

/** 칸 하나의 세션 cookie를 이 context에만 받는다. key는 페이지 요청에 실리지 않는다. */
async function signIn(options: WorkerOptions, context: BrowserContext, token: string) {
  const origins = originsOf(options);
  if (origins.split) return installSession(options, origins, context, token);
  const response = await context.request.post(`${origins.internal}/api/internal/bootstrap`, {
    headers: { 'X-Lens-Runner-Key': options.key },
    data: { token },
    maxRedirects: 0,
  });
  if (!response.ok()) throw new Error(`bootstrap: ${response.status()}`);
}

/**
 * private bootstrap이 만든 실제 세션을 이 칸 context의 공개 HTTPS origin에만 설치한다.
 * 방문자 Cookie는 보내지 않고, 응답 본문·cookie 값은 로그에 남기지 않는다.
 */
async function installSession(options: WorkerOptions, origins: Origins, context: BrowserContext, token: string) {
  const response = await fetch(`${origins.internal}/api/internal/bootstrap`, {
    method: 'POST',
    redirect: 'error',
    headers: { 'X-Lens-Runner-Key': options.key, 'Content-Type': 'application/json' },
    body: JSON.stringify({ token }),
    signal: AbortSignal.timeout(10_000),
  });
  if (!response.ok) throw new Error(`bootstrap: ${response.status}`);
  const value = parseSessionCookie(response.headers.getSetCookie());
  await context.addCookies([{ name: 'JSESSIONID', value, url: `${origins.service}/`, secure: true, httpOnly: true, sameSite: 'Lax' }]);
}

function report(cell: OracleCell, evidence: CellEvidence) {
  return {
    verdict: evidence.verdict,
    evidence: {
      differences: evidence.differences,
      ...(evidence.verdict === 'uninspected' ? { reason: evidence.reason.slice(0, 500) } : {}),
      ...(evidence.observed ? { observed: evidence.observed } : {}),
      expected: cell.expected,
      expectedNotice: cell.notice,
      // 본문은 API 응답만 남긴다. 정적 파일은 주소와 상태만 있으면 된다.
      responses: evidence.responses.map(({ url, status, body }) => {
        const path = new URL(url).pathname;
        return path.startsWith('/api/') ? { url: path, status, body: body.slice(0, 20_000) } : { url: path, status };
      }),
    },
    screenshot: evidence.verdict === 'uninspected' ? null : (evidence.image?.toString('base64') ?? null),
  };
}

/** 시험 전용. 같은 프로세스의 monotonic 구간(ms)만 남기고 token·cookie는 쓰지 않는다. */
function workerTiming(entry: Record<string, string | number>) {
  const file = process.env.LENS_WORKER_TIMING_LOG;
  if (!file) return;
  const rounded = Object.fromEntries(Object.entries(entry).map(([key, value]) => [key, typeof value === 'number' ? Math.round(value) : value]));
  appendFileSync(file, `${JSON.stringify(rounded)}\n`);
}

/** 대기 run이 없으면 null, 있으면 검사하고 runId를 돌려준다. */
export async function processNextRun(options: WorkerOptions): Promise<string | null> {
  const response = await post(options, '/claim');
  if (response.status === 204) return null;
  if (!response.ok) throw new Error(`claim: ${response.status}`);
  const claim = (await response.json()) as Claim;

  const expected = oracle.cells.filter((it) => it.reachable).map((it) => it.cellId);
  const claimed = new Set(claim.cells.map((it) => it.cellId));
  // 서버가 준 칸 목록이 기대값 표와 다르면 아무 칸도 일치로 만들 수 없게 끝낸다.
  const sameCells = claimed.size === expected.length && expected.every((it) => claimed.has(it));
  const deadline = Date.now() + (options.runTimeoutMs ?? RUN_TIMEOUT_MS);

  for (const { cellId, token } of sameCells ? claim.cells : []) {
    if (Date.now() >= deadline) break;
    const cell = oracle.cells.find((it) => it.cellId === cellId)!;
    const cellStarted = performance.now();
    let bootstrapMs = 0;
    const evidence = await inspectCell(options.browser, {
      baseUrl: originsOf(options).service,
      cell,
      fault: claim.fault,
      signIn: async (context) => {
        const started = performance.now();
        await signIn(options, context, token);
        bootstrapMs = performance.now() - started;
      },
      keepImage: true,
      ...(options.beforeCapture ? { beforeCapture: (page: Page) => options.beforeCapture!(cellId, page) } : {}),
    });
    const inspectMs = performance.now() - cellStarted;
    const recordStarted = performance.now();
    const saved = await post(options, `/runs/${claim.runId}/cells/${cellId}`, {
      attemptId: claim.attemptId,
      ...report(cell, evidence),
    });
    workerTiming({ runId: claim.runId, cellId, bootstrapMs, inspectMs, recordMs: performance.now() - recordStarted });
    // 409는 서버가 이 attempt를 이미 닫은 것이다. 결과를 더 보내지 않는다.
    if (saved.status === 409) return claim.runId;
    if (!saved.ok) throw new Error(`record ${cellId}: ${saved.status}`);
  }

  const done = await post(options, `/runs/${claim.runId}/finish`, { attemptId: claim.attemptId, oracleRevision });
  if (!done.ok && done.status !== 409) throw new Error(`finish: ${done.status}`);
  return claim.runId;
}

/** 브라우저가 죽었으면 새로 띄운다. 죽은 브라우저로 모든 칸을 검사 못 함 처리하지 않는다. */
export async function ensureBrowser(current: Browser, launch: () => Promise<Browser>): Promise<Browser> {
  if (current.isConnected()) return current;
  console.error('runner: browser disconnected, relaunching');
  return launch();
}

async function main() {
  const key = process.env.LENS_RUNNER_KEY;
  if (!key) throw new Error('LENS_RUNNER_KEY is required');
  const deployed = process.env.LENS_INTERNAL_BASE_URL || process.env.LENS_SERVICE_BASE_URL;
  // 배포 모드에서는 LENS_BASE_URL로 되돌아가지 않는다.
  if (deployed && process.env.LENS_BASE_URL) throw new Error('LENS_BASE_URL must not be set with LENS_INTERNAL_BASE_URL/LENS_SERVICE_BASE_URL');
  const target: Pick<WorkerOptions, 'baseUrl' | 'internalBaseUrl' | 'serviceBaseUrl'> = deployed
    ? { internalBaseUrl: process.env.LENS_INTERNAL_BASE_URL!, serviceBaseUrl: process.env.LENS_SERVICE_BASE_URL! }
    : { baseUrl: process.env.LENS_BASE_URL ?? 'http://127.0.0.1:8080' };
  const baseUrl = deployed ? `${target.internalBaseUrl} -> ${target.serviceBaseUrl}` : target.baseUrl;
  const launch = () => chromium.launch({ channel: process.env.LENS_BROWSER_CHANNEL ?? (deployed ? 'chromium' : 'chrome'), headless: true });
  let browser = await launch();
  originsOf({ ...target, key, browser });
  // 두 loop가 동시에 죽은 브라우저를 보더라도 하나만 다시 띄운다.
  let pending: Promise<Browser> | undefined;
  const alive = () => {
    if (browser.isConnected()) return Promise.resolve(browser);
    pending ??= ensureBrowser(browser, launch).then((fresh) => (browser = fresh)).finally(() => { pending = undefined; });
    return pending;
  };
  const loop = async () => {
    for (;;) {
      try {
        const runId = await processNextRun({ ...target, key, browser: await alive() });
        if (runId) console.log(`run ${runId} inspected`);
        else await new Promise((resolve) => setTimeout(resolve, 500));
      } catch (error) {
        // 응답 본문·token은 로그에 남기지 않는다.
        console.error(`runner: ${(error as Error).message}`);
        await new Promise((resolve) => setTimeout(resolve, 3_000));
      }
    }
  };
  console.log(`runner polling ${baseUrl}`);
  // 전체 동시 실행 한도는 서버가 지킨다.
  await Promise.all([loop(), loop()]);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) await main();
