import { writeFileSync } from 'node:fs';
import { createServer, request } from 'node:http';
import { fileURLToPath } from 'node:url';
import { chromium, type Browser, type BrowserContext, type Page } from 'playwright';
import { afterAll, beforeAll, describe, expect, inject, it } from 'vitest';
import oracle from '../../contracts/policy-oracle.json';
import { CANARIES } from '../src/collect/canaries';
import { signInAs } from '../src/collect/collectCell';

const baseUrl = inject('baseUrl');
const root = fileURLToPath(new URL('../..', import.meta.url));
const ultimate = oracle.cells.find((it) => it.cellId === 'ultimate-active')!;
const PROTECTED: string[] = [...CANARIES.paid, ...CANARIES.video, ...CANARIES.download];

type Show = { persisted: boolean; path: string; leaked: string[] };
type Result = { status: string; navigation: string; bfcacheRestored: boolean; shows: Show[]; leakedAfterChange: string[] };
const results: Result[] = [];

let browser: Browser;
beforeAll(async () => {
  // Playwright는 기본으로 bfcache를 끈다. 실제 브라우저처럼 켜 둔다.
  browser = await chromium.launch({
    channel: process.env.LENS_BROWSER_CHANNEL ?? 'chrome',
    ignoreDefaultArgs: ['--disable-back-forward-cache'],
  });
});
afterAll(async () => {
  writeFileSync(
    `${root}runner/evidence/transition.json`,
    `${JSON.stringify({ browser: browser?.version(), results }, null, 2)}\n`,
  );
  await browser?.close();
});

const found = (text: string) => PROTECTED.filter((it) => text.includes(it));

async function changeStatus(context: BrowserContext, status: string, url = baseUrl) {
  const session = (await (await context.request.get(`${url}/api/demo/session`)).json()) as {
    currentAccountId: string;
    accounts: { accountId: string; revision: number }[];
  };
  const account = session.accounts.find((it) => it.accountId === session.currentAccountId)!;
  const token = (await context.cookies()).find((it) => it.name === 'XSRF-TOKEN')!.value;
  const response = await context.request.patch(`${url}/api/demo/accounts/${account.accountId}/subscription`, {
    headers: { 'X-XSRF-TOKEN': token, Origin: new URL(url).origin },
    data: { status, revision: account.revision },
  });
  expect(response.status()).toBe(200);
}

/** 유료 내용이 보이는 Ultimate 화면을 연다. pageshow 순간의 DOM을 앱보다 먼저 기록한다. */
async function openUltimate(context: BrowserContext, url = baseUrl): Promise<Page> {
  await signInAs(context, url, ultimate, 'none');
  const page = await context.newPage();
  await page.addInitScript((needles) => {
    addEventListener(
      'pageshow',
      (event) => {
        const shows = JSON.parse(sessionStorage.getItem('shows') ?? '[]');
        const html = document.body?.innerHTML ?? '';
        shows.push({ persisted: event.persisted, path: location.pathname, leaked: needles.filter((it) => html.includes(it)) });
        sessionStorage.setItem('shows', JSON.stringify(shows));
      },
      true,
    );
  }, PROTECTED);
  await page.goto(`${url}/service`);
  await page.locator('[data-ready=true]').waitFor();
  expect(found(await page.locator('.svc').innerHTML())).toEqual(PROTECTED);
  return page;
}

const navigations: Record<string, { leave?: (page: Page) => Promise<unknown>; come: (page: Page) => Promise<unknown> }> = {
  reload: { come: (page) => page.reload() },
  'same-url': { come: (page) => page.goto(`${baseUrl}/service`) },
  back: {
    leave: (page) => page.goto(`${baseUrl}/api/demo/csrf`),
    // bfcache 복원에는 load 이벤트가 없다.
    come: (page) => page.goBack({ waitUntil: 'commit' }),
  },
};

describe.each(['expired', 'past_due'])('P3 Ultimate → %s', (status) => {
  it.each(Object.keys(navigations))('P3.1 P3.2 %s 뒤에 이전 유료 내용이 화면과 응답에 없다', async (navigation) => {
    const context = await browser.newContext();
    try {
      const page = await openUltimate(context);
      const { leave, come } = navigations[navigation]!;
      await leave?.(page);
      await changeStatus(context, status);

      const bodies: Promise<string>[] = [];
      page.on('response', (response) => bodies.push(response.text().catch(() => '')));
      await page.evaluate(() => sessionStorage.removeItem('shows'));
      const fresh = page.waitForResponse((it) => new URL(it.url()).pathname === '/api/service');
      await come(page);
      expect((await fresh).status()).toBe(200);
      await page.locator('[data-ready=true]').waitFor();
      await expect.poll(() => page.locator('.slot.locked').count()).toBe(3);

      const shows = JSON.parse(await page.evaluate(() => sessionStorage.getItem('shows') ?? '[]')) as Show[];
      const delivered = (await Promise.all(bodies)).join('\n') + (await page.content());
      const result: Result = {
        status,
        navigation,
        bfcacheRestored: shows.some((it) => it.persisted),
        shows,
        leakedAfterChange: found(delivered),
      };
      results.push(result);

      expect(result.leakedAfterChange).toEqual([]);
      expect(shows.length).toBeGreaterThan(0);
      expect(shows.flatMap((it) => it.leaked)).toEqual([]);
    } finally {
      await context.close();
    }
  });
});

describe('P3.2 bfcache 복원 경로 (제품 설정)', () => {
  // 복원이 일어나지 않은 실행은 통과로 세지 않고 skip으로 남긴다.
  it('P3.2 뒤로 가기가 실제 bfcache 복원이었고 복원 첫 화면에 이전 내용이 없다', ({ skip }) => {
    const restored = results.filter((it) => it.navigation === 'back' && it.bfcacheRestored);
    if (restored.length === 0) skip('이번 실행에서는 bfcache 복원이 일어나지 않았다');

    expect(restored.flatMap((it) => it.shows.flatMap((show) => show.leaked))).toEqual([]);
  });
});

/** Cache-Control만 벗기는 테스트 전용 프록시. Host를 그대로 넘겨 Origin 검사는 유지된다. */
async function withoutNoStore() {
  const target = new URL(baseUrl);
  const proxy = createServer((incoming, outgoing) => {
    const upstream = request(
      { host: target.hostname, port: target.port, method: incoming.method, path: incoming.url, headers: incoming.headers },
      (response) => {
        const { 'cache-control': _, pragma: __, expires: ___, ...headers } = response.headers;
        outgoing.writeHead(response.statusCode!, headers);
        response.pipe(outgoing);
      },
    );
    incoming.pipe(upstream);
  });
  await new Promise<void>((resolve) => proxy.listen(0, '127.0.0.1', resolve));
  const { port } = proxy.address() as { port: number };
  return { url: `http://127.0.0.1:${port}`, close: () => proxy.close() };
}

describe('P3.2 bfcache 복원 경로 (no-store를 벗겨 복원을 강제한 조건)', () => {
  // 헤더가 막아 주지 못해도 pagehide의 삭제만으로 이전 내용이 안 보여야 한다.
  it.each(['expired', 'past_due'])('P3.2 %s로 바꾼 뒤 복원된 페이지에 이전 내용이 없다', async (status) => {
    const proxy = await withoutNoStore();
    const context = await browser.newContext();
    try {
      const page = await openUltimate(context, proxy.url);
      await page.goto(`${proxy.url}/api/demo/csrf`);
      await changeStatus(context, status, proxy.url);

      await page.goBack({ waitUntil: 'commit' });
      await page.locator('[data-ready=true]').waitFor();
      await expect.poll(() => page.locator('.slot.locked').count()).toBe(3);

      const shows = JSON.parse(await page.evaluate(() => sessionStorage.getItem('shows') ?? '[]')) as Show[];
      const restored = shows.filter((it) => it.persisted);
      results.push({
        status,
        navigation: 'back (no-store stripped)',
        bfcacheRestored: restored.length > 0,
        shows,
        leakedAfterChange: found(await page.content()),
      });
      expect(restored.length).toBeGreaterThan(0);
      expect(restored.flatMap((it) => it.leaked)).toEqual([]);
      expect(found(await page.content())).toEqual([]);
    } finally {
      await context.close();
      proxy.close();
    }
  });
});
