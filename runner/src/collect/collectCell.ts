import type { Browser, BrowserContext, Page, Response } from 'playwright';
import { compareCell, RESOURCES, type Difference, type Observation, type OracleCell, type Presence, type Verdict } from '../compare/compare.ts';
import { CANARIES, SCREEN_NOTICES } from './canaries.ts';
import { guardOrigin } from './originGuard.ts';

export type ResponseEvidence = { url: string; status: number; body: string };
export type CellEvidence = Verdict & {
  cellId: string;
  observed?: { screen: Observation; server: Observation };
  responses: ResponseEvidence[];
  screenshot?: string;
  image?: Buffer;
};

const TIMEOUT_MS = 15_000;

/** D28 캡처 계약: 640×320 CSS px, DPR 2, light, viewport 전체. */
export const CAPTURE_CONTEXT = {
  viewport: { width: 640, height: 320 },
  deviceScaleFactor: 2,
  colorScheme: 'light',
  serviceWorkers: 'block',
} as const;

/** 640×320 밖으로 나가거나 안에서 잘린 곳의 이름. 비어 있어야 캡처를 믿을 수 있다. */
function clippedParts(page: Page): Promise<string[]> {
  return page.evaluate(() => {
    const root = document.documentElement;
    const rootBox = root.getBoundingClientRect();
    const parts = [...document.querySelectorAll('.svc, .svc > header, .strip, .slot')]
      .filter((element) => {
        const box = element.getBoundingClientRect();
        return (
          element.scrollHeight > element.clientHeight ||
          element.scrollWidth > element.clientWidth ||
          box.bottom > 320 ||
          box.right > 640
        );
      })
      .map((element) => element.getAttribute('data-testid') ?? element.className ?? element.tagName);
    const tooBig =
      Math.max(root.scrollWidth, rootBox.width) > 640 || Math.max(root.scrollHeight, rootBox.height) > 320;
    return tooBig ? ['document', ...parts] : parts;
  });
}

/** 방문자를 만들고 시험 계정으로 로그인한다. cookie는 context가 갖는 실제 세션이다. */
export async function signInAs(context: BrowserContext, baseUrl: string, cell: OracleCell, fault: string) {
  const post = async (path: string) => {
    await context.request.get(`${baseUrl}/api/demo/csrf`, { maxRedirects: 0 });
    const token = (await context.cookies()).find((it) => it.name === 'XSRF-TOKEN')?.value;
    if (!token) throw new Error('missing csrf cookie');
    const response = await context.request.post(`${baseUrl}${path}`, { headers: { 'X-XSRF-TOKEN': token, Origin: new URL(baseUrl).origin }, maxRedirects: 0 });
    if (!response.ok()) throw new Error(`POST ${path}: ${response.status()}`);
    return response;
  };
  const session = (await (await post(`/api/demo/session?fault=${encodeURIComponent(fault)}`)).json()) as {
    accounts: { accountId: string; plan: string; status: string }[];
  };
  const account = session.accounts.find((it) => it.plan === cell.plan && it.status === cell.status);
  if (!account) throw new Error(`no test account for ${cell.cellId}`);
  await post(`/api/demo/accounts/${account.accountId}/sign-in`);
}

function presence(has: (needle: string) => boolean): Presence {
  return Object.fromEntries(RESOURCES.map((it) => [it, CANARIES[it].some(has)])) as Presence;
}

/** 보이는 글자와, 보이는 링크·영상이 가리키는 주소만 읽는다. data-* 속성은 보지 않는다. */
async function observeScreen(page: Page): Promise<Observation> {
  const visibleText = await page.locator('body').innerText();
  const addresses: string[] = [];
  for (const element of await page.locator('a[href], video[src], source[src]').all()) {
    if (await element.isVisible()) {
      addresses.push((await element.getAttribute('href')) ?? (await element.getAttribute('src')) ?? '');
    }
  }
  const seen = [visibleText, ...addresses].join('\n');
  return {
    presence: presence((needle) => seen.includes(needle)),
    notice: SCREEN_NOTICES.find((it) => visibleText.includes(it.text))?.notice ?? 'none',
  };
}

/** 이 화면을 그리면서 브라우저가 받은 모든 응답 원문을 본다. */
function observeServer(responses: ResponseEvidence[]): Observation {
  const service = responses.filter((it) => new URL(it.url).pathname === '/api/service');
  const [only] = service;
  if (service.length !== 1 || !only || only.status !== 200) {
    throw new Error(`expected one 200 /api/service response, got ${service.map((it) => it.status).join(',') || 'none'}`);
  }
  const notice = (JSON.parse(only.body) as { notice?: { kind?: unknown } }).notice?.kind;
  if (typeof notice !== 'string') throw new Error('service response has no notice.kind');
  return { presence: presence((needle) => responses.some((it) => it.body.includes(needle))), notice };
}

/** 수집에 실패한 칸은 일치로 처리하지 않고 uninspected로 돌려준다(P5.3). */
export async function inspectCell(
  browser: Browser,
  options: {
    baseUrl: string;
    cell: OracleCell;
    fault: string;
    screenshotPath?: string;
    /** 지정하면 시험 계정 로그인 대신 이 방식으로 세션을 받는다. */
    signIn?: (context: BrowserContext) => Promise<void>;
    keepImage?: boolean;
    /** 캡처 실패 조건을 만드는 테스트용. */
    beforeCapture?: (page: Page) => Promise<void>;
  },
): Promise<CellEvidence> {
  const { baseUrl, cell, fault, screenshotPath, beforeCapture, signIn, keepImage } = options;
  let differences: Difference[] = [];
  const context = await browser.newContext(CAPTURE_CONTEXT);
  context.setDefaultTimeout(TIMEOUT_MS);
  const responses: ResponseEvidence[] = [];
  let blocked: string[] = [];
  try {
    blocked = await guardOrigin(context, baseUrl);
    await (signIn ? signIn(context) : signInAs(context, baseUrl, cell, fault));
    const page = await context.newPage();
    const bodies: Promise<void>[] = [];
    page.on('response', (response: Response) => {
      const read = response.text().then((body) => {
        responses.push({ url: response.url(), status: response.status(), body });
      });
      // 아래 allSettled에서 실패를 확인한다.
      read.catch(() => {});
      bodies.push(read);
    });
    await page.goto(`${baseUrl}/service?capture=1`, { waitUntil: 'networkidle' });
    await page.locator('[data-ready=true]').waitFor();
    await page.evaluate(() => document.fonts.ready.then(() => undefined));
    const failed = (await Promise.allSettled(bodies)).filter((it) => it.status === 'rejected');
    if (failed.length > 0) throw new Error(`could not read ${failed.length} response bodies`);

    const observed = { screen: await observeScreen(page), server: observeServer(responses) };
    const compared = compareCell(cell, observed);
    // 캡처가 실패해도 이미 확인한 차이는 잃지 않는다.
    differences = compared.differences;
    await beforeCapture?.(page);
    const clipped = await clippedParts(page);
    if (clipped.length > 0) throw new Error(`capture clipped: ${clipped.join(', ')}`);
    const image =
      screenshotPath || keepImage
        ? await page.screenshot({
            ...(screenshotPath ? { path: screenshotPath } : {}),
            type: 'png',
            fullPage: false,
            scale: 'device',
          })
        : undefined;
    if (blocked.length > 0) throw new Error(blocked[0]);
    return {
      cellId: cell.cellId,
      ...compared,
      observed,
      responses,
      ...(screenshotPath ? { screenshot: screenshotPath } : {}),
      ...(keepImage && image ? { image } : {}),
    };
  } catch (error) {
    // 막은 요청 때문에 생긴 시간 초과·이동 실패는 막았다는 이유로 보고한다.
    return { cellId: cell.cellId, verdict: 'uninspected', reason: blocked[0] ?? String(error), differences, responses };
  } finally {
    await context.close();
  }
}
