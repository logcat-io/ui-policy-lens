import { mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { chromium, type Browser, type BrowserContext, type Page } from 'playwright';
import { afterAll, beforeAll, describe, expect, inject, it } from 'vitest';
import { processNextRun, type WorkerOptions } from '../src/worker';

const baseUrl = inject('baseUrl');
const runnerKey = inject('runnerKey');
const root = fileURLToPath(new URL('../..', import.meta.url));

let browser: Browser;
let options: WorkerOptions;
beforeAll(async () => {
  browser = await chromium.launch({ channel: process.env.LENS_BROWSER_CHANNEL ?? 'chrome' });
  options = { baseUrl, key: runnerKey, browser };
  mkdirSync(`${root}runner/evidence`, { recursive: true });
});
afterAll(async () => {
  await browser?.close();
});

type Cell = {
  cellId: string;
  verdict: string | null;
  screenshot: string | null;
  subjectId: string | null;
  evidence: { differences: unknown[]; reason?: string; responses?: { url: string; body?: string }[] } | null;
};
type Run = { runId: string; status: string; oracleRevision: string | null; cells: Cell[] };

/** 방문자 브라우저. 화면 조작은 실제 격자 페이지로 한다. */
async function visit(context: BrowserContext, fault: string): Promise<Page> {
  const page = await context.newPage();
  await page.goto(`${baseUrl}/?fault=${fault}`);
  await page.waitForURL(/run=/);
  return page;
}
const runIdOf = (page: Page) => new URL(page.url()).searchParams.get('run')!;
const readRun = async (context: BrowserContext, path: string) =>
  (await context.request.get(`${baseUrl}/api/runs/${path}`)).json() as Promise<Run>;
const verdicts = (run: Run) =>
  run.cells.reduce<Record<string, number>>((all, it) => ({ ...all, [it.verdict!]: (all[it.verdict!] ?? 0) + 1 }), {});
const finished = (page: Page) => page.getByText('검사 끝').waitFor({ timeout: 60_000 });

async function withVisitor<T>(use: (context: BrowserContext) => Promise<T>) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  try {
    return await use(context);
  } finally {
    await context.close();
  }
}

describe('P4 실제 run으로 채운 16칸 격자', () => {
  it('P4.1 P4.3 결함 끔: 13칸이 같은 run의 캡처와 일치, 3칸은 도달 불가다', async () => {
    await withVisitor(async (context) => {
      const page = await visit(context, 'none');
      expect(await processNextRun(options)).toBe(runIdOf(page));
      await finished(page);

      const run = await readRun(context, runIdOf(page));
      expect(verdicts(run)).toEqual({ match: 13, unreachable: 3 });
      expect(run.status).toBe('completed');
      expect(run.oracleRevision).toMatch(/^[0-9a-f]{12}$/);
      const sources = await page.locator('img.shot').evaluateAll((all) =>
        all.filter((it) => it.closest('.matrix')).map((it) => (it as HTMLImageElement).getAttribute('src')!),
      );
      expect(sources).toHaveLength(13);
      expect(sources.every((it) => it.includes(run.runId))).toBe(true);
      await expect
        .poll(() => page.locator('.matrix img.shot').evaluateAll((all) => all.map((it) => (it as HTMLImageElement).naturalWidth)))
        .toEqual(Array(13).fill(1280));
      expect(new Set(run.cells.map((it) => it.subjectId).filter(Boolean)).size).toBe(13);
    });
  });

  it('P5.2 응답 누출: basic-expired만 어긋남이고 상세에서 server/paid가 보이며 Esc로 같은 칸에 돌아온다', async () => {
    await withVisitor(async (context) => {
      const page = await visit(context, 'hidden-leak');
      await processNextRun(options);
      await finished(page);

      const run = await readRun(context, runIdOf(page));
      expect(run.cells.filter((it) => it.verdict === 'mismatch').map((it) => it.cellId)).toEqual(['basic-expired']);
      expect(verdicts(run)).toEqual({ match: 12, mismatch: 1, unreachable: 3 });

      await page.locator('#basic-expired').focus();
      await page.keyboard.press('Enter');
      await page.locator('.tri').waitFor();
      expect(await page.locator('h1').innerText()).toBe('화면은 잠겼는데 응답에 유료 본문이 있어');
      expect(await page.locator('.tri td.off').allInnerTexts()).toEqual(['●보냄 · 다름']);
      expect(await page.locator('pre .ln.flag').innerText()).toContain('"paid"');

      await page.keyboard.press('Escape');
      await page.locator('a#basic-expired').waitFor();
      await expect.poll(() => page.evaluate(() => document.activeElement?.id)).toBe('basic-expired');
      expect(runIdOf(page)).toBe(run.runId);
    });
  });

  it('P5.3 한 칸의 캡처를 일부러 깨면 검사 못 함이고 일치 수에 들어가지 않는다', async () => {
    await withVisitor(async (context) => {
      const page = await visit(context, 'none');
      await processNextRun({
        ...options,
        beforeCapture: async (cellId, target) => {
          if (cellId === 'pro-active') await target.addStyleTag({ content: 'html{height:321px}' });
        },
      });
      await finished(page);

      const run = await readRun(context, runIdOf(page));
      expect(verdicts(run)).toEqual({ match: 12, uninspected: 1, unreachable: 3 });
      expect(run.cells.find((it) => it.cellId === 'pro-active')!.screenshot).toBeNull();
      expect(await page.locator('.counts').innerText()).toMatch(/검사 못 함 1\s*일치 12/);
      expect(await page.locator('#pro-active').innerText()).toContain('캡처가 잘렸어');
    });
  });

  it('P5.3 run 제한 시간이 지나면 남은 칸은 검사 못 함이다', async () => {
    await withVisitor(async (context) => {
      const page = await visit(context, 'none');
      await processNextRun({ ...options, runTimeoutMs: 0 });
      await finished(page);

      expect(verdicts(await readRun(context, runIdOf(page)))).toEqual({ uninspected: 13, unreachable: 3 });
    });
  });

  it('ADR-003 방문자 2명의 run을 동시에 돌려도 서로의 run·칸·캡처는 404이고 계정이 겹치지 않는다', async () => {
    await withVisitor((a) =>
      withVisitor(async (b) => {
        const pageA = await visit(a, 'hidden-leak');
        const pageB = await visit(b, 'none');
        await Promise.all([processNextRun(options), processNextRun(options)]);
        await Promise.all([finished(pageA), finished(pageB)]);

        const runA = await readRun(a, runIdOf(pageA));
        const runB = await readRun(b, runIdOf(pageB));
        expect(verdicts(runA)).toEqual({ match: 12, mismatch: 1, unreachable: 3 });
        expect(verdicts(runB)).toEqual({ match: 13, unreachable: 3 });
        for (const suffix of ['', '/cells/basic-expired', '/cells/basic-expired/screenshot']) {
          expect((await b.request.get(`${baseUrl}/api/runs/${runA.runId}${suffix}`)).status(), suffix).toBe(404);
          expect((await a.request.get(`${baseUrl}/api/runs/${runB.runId}${suffix}`)).status(), suffix).toBe(404);
        }
        const subjects = [...runA.cells, ...runB.cells].map((it) => it.subjectId).filter(Boolean);
        expect(new Set(subjects).size).toBe(26);
      }),
    );
  });

  it('ADR-003 저장된 증거에는 cookie·token이 없다', async () => {
    await withVisitor(async (context) => {
      const page = await visit(context, 'none');
      await processNextRun(options);
      await finished(page);

      const detail = await (await context.request.get(`${baseUrl}/api/runs/${runIdOf(page)}/cells/ultimate-active`)).text();
      writeFileSync(`${root}runner/evidence/run-cell.json`, detail);
      expect(detail).toContain('/api/service');
      expect(detail).not.toMatch(/JSESSIONID|XSRF-TOKEN|Set-Cookie|X-Lens-Runner-Key/i);
      expect(detail).not.toContain(runnerKey);
    });
  });
});
