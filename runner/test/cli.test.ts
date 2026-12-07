import { execFile } from 'node:child_process';
import { writeFileSync } from 'node:fs';
import { createServer, type Server } from 'node:http';
import { fileURLToPath } from 'node:url';
import { chromium, type Browser } from 'playwright';
import { afterAll, beforeAll, describe, expect, inject, it } from 'vitest';
import { runCheck, type CheckResult } from '../../cli/policy-check';
import { processNextRun, type WorkerOptions } from '../src/worker';

const baseUrl = inject('baseUrl');
const root = fileURLToPath(new URL('../..', import.meta.url));

let browser: Browser;
let worker: WorkerOptions;
beforeAll(async () => {
  browser = await chromium.launch({ channel: process.env.LENS_BROWSER_CHANNEL ?? 'chrome' });
  worker = { baseUrl, key: inject('runnerKey'), browser };
});
afterAll(async () => {
  await browser?.close();
});

/** CLI를 실행하면서 대기 run을 검사기가 처리한다. */
async function check(fault: string, options: Partial<WorkerOptions> = {}): Promise<CheckResult & { output: string }> {
  let output = '';
  const result = runCheck({ baseUrl, fault, json: false, timeoutMs: 60_000 }, (line) => void (output += `${line}\n`));
  let done = false;
  void result.finally(() => (done = true));
  while (!done && !(await processNextRun({ ...worker, ...options }))) {
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  return { ...(await result), output };
}

const TARGETS = [
  { fault: 'hidden-leak', cellId: 'basic-expired', sides: ['server/paid'], detail: ['●보냄 · 다름'] },
  { fault: 'visible-leak', cellId: 'basic-expired', sides: ['screen/paid', 'server/paid'], detail: ['●보임 · 다름', '●보냄 · 다름'] },
  { fault: 'false-lock', cellId: 'basic-active', sides: ['screen/paid'], detail: ['—잠금 · 다름'] },
];

/** CLI의 방문자 cookie로 같은 run의 격자를 연다. */
async function gridOf(result: CheckResult) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  await context.addCookies(Object.entries(result.cookies).map(([name, value]) => ({ name, value, url: baseUrl })));
  const page = await context.newPage();
  await page.goto(`${baseUrl}/?fault=${result.fault}&run=${result.runId}`);
  await page.getByText('검사 끝').waitFor();
  const verdicts = await page.locator('.matrix .cell').evaluateAll((cells) =>
    Object.fromEntries(
      cells.map((cell) => {
        const badge = cell.querySelector('.badge')!.className.match(/v-(\w+)/)![1]!;
        return [cell.id, badge];
      }),
    ),
  );
  return { context, page, verdicts };
}

const byCell = (result: CheckResult) => Object.fromEntries(result.cells.map((it) => [it.cellId, it.verdict]));

describe('P5.1 P6.1 결함 3종은 해당 칸만 어긋남이고 CLI와 격자의 판정이 같다', () => {
  it.each(TARGETS)('P5.1 $fault는 $cellId만 어긋남이고 상세가 $sides를 보인다', async ({ fault, cellId, sides, detail }) => {
    const result = await check(fault);

    expect(result.exitCode, result.output).toBe(1);
    const mismatched = result.cells.filter((it) => it.verdict === 'mismatch');
    expect(mismatched.map((it) => it.cellId)).toEqual([cellId]);
    expect(mismatched[0]!.differences.map((it) => `${it.side}/${it.resource}`)).toEqual(sides);
    for (const side of sides) {
      const [where, resource] = side.split('/');
      expect(result.output).toContain(`${cellId} resource=${resource} side=${where}`);
    }

    const { context, page, verdicts } = await gridOf(result);
    try {
      expect(verdicts).toEqual(byCell(result));
      const shot = await context.request.get(`${baseUrl}/api/runs/${result.runId}/cells/${cellId}/screenshot`);
      writeFileSync(`${root}runner/evidence/${cellId}--${fault}.png`, await shot.body());
      await page.screenshot({ path: `${root}runner/evidence/grid-${fault}.png`, fullPage: true });
      await page.locator(`a#${cellId}`).click();
      await page.locator('.tri').waitFor();
      expect(await page.locator('.tri td.off').allInnerTexts()).toEqual(detail);
      await page.evaluate(() => document.fonts.ready.then(() => undefined));
      await page.screenshot({ path: `${root}runner/evidence/detail-${fault}.png`, fullPage: true });
    } finally {
      await context.close();
    }
  });
});

describe('P6.2 종료 코드', () => {
  it('P6.2 결함 끔은 13 match + 3 unreachable이고 exit 0이다', async () => {
    const result = await check('none');

    expect(result.exitCode, result.output).toBe(0);
    expect(result.cells.filter((it) => it.verdict === 'match')).toHaveLength(13);
    expect(result.cells.filter((it) => it.verdict === 'unreachable')).toHaveLength(3);
    expect(result.output.split('\n').filter((line) => /^[a-z]+-[a-z_]+\s+(match|unreachable)$/.test(line))).toHaveLength(16);
  });

  it('P6.2 D38 검사 못 한 칸이 있으면 exit 2이고 칸과 이유를 출력한다', async () => {
    const result = await check('none', {
      beforeCapture: async (cellId, page) => {
        if (cellId === 'pro-active') await page.addStyleTag({ content: 'html{height:321px}' });
      },
    });

    expect(result.exitCode).toBe(2);
    expect(result.output).toMatch(/pro-active\s+uninspected.*capture clipped/);
    expect(result.output).toMatch(/exit=2$/m);
    const { context, verdicts } = await gridOf(result);
    try {
      expect(verdicts).toEqual(byCell(result));
    } finally {
      await context.close();
    }
  });

  it('P6.2 D38 어긋남과 검사 못 함이 섞이면 exit 2이고 둘 다 출력한다', async () => {
    const result = await check('hidden-leak', {
      beforeCapture: async (cellId, page) => {
        if (cellId === 'pro-active') await page.addStyleTag({ content: 'html{height:321px}' });
      },
    });

    expect(result.exitCode, result.output).toBe(2);
    expect(byCell(result)).toMatchObject({ 'basic-expired': 'mismatch', 'pro-active': 'uninspected' });
    expect(result.output).toContain('basic-expired resource=paid side=server');
  });

  const cli = (args: string[]) =>
    new Promise<{ code: number | string; stdout: string; stderr: string }>((resolve) => {
      execFile('node', [`${root}cli/policy-check.ts`, ...args], (error, stdout, stderr) =>
        resolve({ code: error?.code ?? 0, stdout, stderr }),
      );
    });

  it('P6.2 서버가 없으면 명령이 exit 2이고 연결 거부를 알린다', async () => {
    // 열었다가 닫은 포트라 아무도 듣지 않는다.
    const { url, server } = await fake({});
    await new Promise((resolve) => server.close(resolve));

    const result = await cli(['--base-url', url, '--fault', 'none']);

    expect(result.code).toBe(2);
    expect(result.stderr).toContain('ECONNREFUSED');
  });

  it('P6.2 알 수 없는 결함이나 빠진 인자는 exit 2다', async () => {
    expect((await cli(['--base-url', baseUrl, '--fault', 'break-all'])).code).toBe(2);
    expect((await cli(['--fault', 'none'])).code).toBe(2);
  });

  async function fake(run: unknown): Promise<{ url: string; server: Server }> {
    const server = createServer((request, response) => {
      response.setHeader('Set-Cookie', 'XSRF-TOKEN=t; Path=/');
      response.setHeader('Content-Type', 'application/json');
      if (request.method === 'POST') response.statusCode = request.url === '/api/runs' ? 202 : 200;
      response.end(JSON.stringify(request.url === '/api/runs' ? { runId: 'r1' } : request.url === '/api/runs/r1' ? run : {}));
    });
    await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
    return { url: `http://127.0.0.1:${(server.address() as { port: number }).port}`, server };
  }

  const cellIds = ['active', 'past_due', 'cancel_scheduled', 'expired'].flatMap((status) =>
    ['Free', 'Basic', 'Pro', 'Ultimate'].map((plan) => ({ plan, status, cellId: `${plan.toLowerCase()}-${status}` })),
  );
  const fakeRun = (over: (cellId: string) => object = () => ({})) => ({
    schemaVersion: 1,
    runId: 'r1',
    fault: 'none',
    status: 'completed',
    fixtureRevision: 1,
    buildSha: 'x',
    createdAt: 'now',
    cells: cellIds.map((it) => {
      const reachable = it.plan !== 'Free' || it.status === 'active';
      return {
        ...it,
        reachable,
        verdict: reachable ? 'match' : 'unreachable',
        screenshot: reachable ? '/s' : null,
        ...over(it.cellId),
      };
    }),
  });

  it.each([
    ['대조군: 올바른 run', fakeRun(), 0],
    [
      '어긋남만 있는 run',
      fakeRun((id) =>
        id === 'pro-active'
          ? { verdict: 'mismatch', evidence: { differences: [{ side: 'server', resource: 'paid', expected: false, actual: true }] } }
          : {},
      ),
      1,
    ],
    ['검사 못 한 칸만 있는 run', fakeRun((id) => (id === 'pro-active' ? { verdict: 'uninspected', screenshot: null } : {})), 2],
    ['schemaVersion 2', { ...fakeRun(), schemaVersion: 2 }, 2],
    ['칸 15개', { ...fakeRun(), cells: fakeRun().cells.slice(1) }, 2],
    ['중복 cellId', fakeRun((id) => (id === 'pro-active' ? { cellId: 'basic-active' } : {})), 2],
    ['도달 가능 칸이 unreachable', fakeRun((id) => (id === 'pro-active' ? { verdict: 'unreachable' } : {})), 2],
    ['도달 불가 칸이 match', fakeRun((id) => (id === 'free-expired' ? { verdict: 'match', screenshot: '/s' } : {})), 2],
    ['캡처 없는 match', fakeRun((id) => (id === 'pro-active' ? { screenshot: null } : {})), 2],
    ['다른 결함의 run', { ...fakeRun(), fault: 'hidden-leak' }, 2],
  ])('P6.2 %s → 기대한 종료 코드', async (_, run, expected) => {
    const { url, server } = await fake(run);
    try {
      const result = await cli(['--base-url', url, '--fault', 'none', '--json']);
      expect(result.code, result.stderr).toBe(expected);
      // 판정이 나온 run은 --json의 exitCode도 같다.
      if (result.stdout) expect((JSON.parse(result.stdout) as { exitCode: number }).exitCode).toBe(expected);
    } finally {
      server.close();
    }
  });
});
