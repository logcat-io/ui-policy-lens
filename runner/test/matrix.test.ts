import { existsSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { chromium, type Browser } from 'playwright';
import { afterAll, beforeAll, describe, expect, inject, it } from 'vitest';
import oracle from '../../contracts/policy-oracle.json';
import { CANARIES } from '../src/collect/canaries';
import { CAPTURE_CONTEXT, inspectCell, signInAs } from '../src/collect/collectCell';

const baseUrl = inject('baseUrl');
const root = fileURLToPath(new URL('../..', import.meta.url));
const reachable = oracle.cells.filter((it) => it.reachable);
const NEEDLES = Object.values(CANARIES).flat();

// 조립서 D10·D18에서 옮긴 화면 안내. 광고는 oracle이 맡고 여기서는 잠금 문구와 상태 안내를 본다.
const NOTICE: Record<string, string> = {
  none: '구독 안내 없음',
  'payment-method': '결제 수단을 확인해 주세요',
  'ends-at': '구독이 끝나요',
  resubscribe: '구독이 만료됐어요',
};
function lockReasons(cell: (typeof reachable)[number]): string[] {
  const { expected, notice } = cell;
  return (['paid', 'video', 'download'] as const)
    .filter((resource) => !expected![resource])
    .map((resource) => {
      if (notice === 'payment-method') return '결제 확인 후 열려요';
      if (notice === 'resubscribe') return '다시 구독하면 열려요';
      return { paid: 'Basic', video: 'Pro', download: 'Ultimate' }[resource] + '부터 열려요';
    });
}

let browser: Browser;
beforeAll(async () => {
  browser = await chromium.launch({ channel: process.env.LENS_BROWSER_CHANNEL ?? 'chrome' });
});
afterAll(async () => {
  await browser?.close();
});

describe('P2.1 13조합의 화면과 응답이 권한 표와 같다', () => {
  it('P2.1 도달 가능 칸은 13개다', () => {
    expect(reachable).toHaveLength(13);
  });

  it.each(reachable)('P2.1 $cellId 화면·응답이 기대값과 일치한다', async (cell) => {
    const evidence = await inspectCell(browser, {
      baseUrl,
      cell,
      fault: 'none',
      screenshotPath: `${root}runner/evidence/${cell.cellId}.png`,
    });
    writeFileSync(`${root}runner/evidence/${cell.cellId}.json`, `${JSON.stringify(evidence, null, 2)}\n`);

    expect(evidence).toMatchObject({ verdict: 'match', differences: [] });
  });
});

describe('P2.2 13조합의 잠금 안내와 상태 안내, D28 4슬롯 캡처 레이아웃', () => {
  it.each(reachable)('P2.2 $cellId 안내가 맞고 640×320에서 잘리지 않는다', async (cell) => {
    const context = await browser.newContext(CAPTURE_CONTEXT);
    try {
      await signInAs(context, baseUrl, cell, 'none');
      const page = await context.newPage();
      await page.goto(`${baseUrl}/service?capture=1`);
      await page.locator('[data-ready=true]').waitFor();
      await page.evaluate(() => document.fonts.ready.then(() => undefined));

      expect(await page.locator('.slot.locked b').allInnerTexts()).toEqual(lockReasons(cell));
      expect(await page.getByTestId('notice').innerText()).toContain(NOTICE[cell.notice!]);
      const layout = await page.evaluate(() => {
        const clipped = [...document.querySelectorAll('.svc, .slot, .strip, .svc > header')].filter((element) => {
          const box = element.getBoundingClientRect();
          return (
            element.scrollHeight > element.clientHeight ||
            element.scrollWidth > element.clientWidth ||
            box.bottom > innerHeight ||
            box.right > innerWidth
          );
        });
        return { slots: document.querySelectorAll('.slot').length, clipped: clipped.map((it) => it.textContent) };
      });
      expect(layout).toEqual({ slots: 4, clipped: [] });
    } finally {
      await context.close();
    }
  });
});

describe('D28 캡처가 잘리면 검사 못 함이다', () => {
  it.each([
    ['문서 높이 321px', 'html{height:321px}'],
    ['문서 폭 641px', 'html{width:641px}'],
    ['슬롯 내부 잘림', '.slot{overflow:hidden;max-height:60px}'],
  ])('D28 %s이면 uninspected이고 캡처를 남기지 않는다', async (_, css) => {
    const cell = reachable.find((it) => it.cellId === 'ultimate-active')!;
    const screenshotPath = `${root}runner/evidence/clipped.png`;
    rmSync(screenshotPath, { force: true });

    const evidence = await inspectCell(browser, {
      baseUrl,
      cell,
      fault: 'none',
      screenshotPath,
      beforeCapture: async (page) => void (await page.addStyleTag({ content: css })),
    });

    expect(evidence).toMatchObject({ verdict: 'uninspected', reason: expect.stringContaining('clipped') });
    expect(evidence.screenshot).toBeUndefined();
    expect(existsSync(screenshotPath)).toBe(false);
  });

  it('D28 잘려도 이미 확인한 응답 누출 차이는 남긴다', async () => {
    const evidence = await inspectCell(browser, {
      baseUrl,
      cell: reachable.find((it) => it.cellId === 'basic-expired')!,
      fault: 'hidden-leak',
      beforeCapture: async (page) => void (await page.addStyleTag({ content: 'html{height:321px}' })),
    });

    expect(evidence.verdict).toBe('uninspected');
    expect(evidence.differences).toEqual([{ side: 'server', resource: 'paid', expected: false, actual: true }]);
  });

  it('D28 정상 캡처는 1280×640 PNG다', () => {
    for (const cell of reachable) {
      const png = readFileSync(`${root}runner/evidence/${cell.cellId}.png`);
      expect([png.readUInt32BE(16), png.readUInt32BE(20)], cell.cellId).toEqual([1280, 640]);
    }
  });
});

describe('P2.3 스크립트를 끄면 13조합 모두 잠긴 내용이 나오지 않는다', () => {
  it.each(reachable)('P2.3 $cellId 문서에 콘텐츠가 0건이다', async (cell) => {
    const context = await browser.newContext({ javaScriptEnabled: false });
    try {
      await signInAs(context, baseUrl, cell, 'none');
      const page = await context.newPage();
      const response = await page.goto(`${baseUrl}/service`);

      expect(response?.status()).toBe(200);
      const delivered = `${await response?.text()}\n${await page.locator('body').innerText()}`;
      expect(NEEDLES.filter((it) => delivered.includes(it))).toEqual([]);
    } finally {
      await context.close();
    }
  });
});
