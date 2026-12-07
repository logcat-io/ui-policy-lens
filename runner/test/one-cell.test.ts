import { readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { chromium, type Browser } from 'playwright';
import { afterAll, beforeAll, describe, expect, inject, it } from 'vitest';
import oracle from '../../contracts/policy-oracle.json';
import { CANARIES } from '../src/collect/canaries';
import { inspectCell, type CellEvidence } from '../src/collect/collectCell';

const baseUrl = inject('baseUrl');
const root = fileURLToPath(new URL('../..', import.meta.url));
const cellOf = (id: string) => oracle.cells.find((it) => it.cellId === id)!;

let browser: Browser;
beforeAll(async () => {
  browser = await chromium.launch({ channel: process.env.LENS_BROWSER_CHANNEL ?? 'chrome' });
});
afterAll(async () => {
  await browser?.close();
});

async function inspect(cellId: string, fault: string, url = baseUrl): Promise<CellEvidence> {
  const name = `${cellId}.${fault}`;
  const evidence = await inspectCell(browser, {
    baseUrl: url,
    cell: cellOf(cellId),
    fault,
    screenshotPath: `${root}runner/evidence/${name}.png`,
  });
  writeFileSync(`${root}runner/evidence/${name}.json`, `${JSON.stringify(evidence, null, 2)}\n`);
  return evidence;
}

describe('P2 한 칸: Basic × 만료의 화면·응답·기대값 대조', () => {
  it('P2.1 결함이 없으면 화면과 응답이 기대값과 일치한다', async () => {
    const evidence = await inspect('basic-expired', 'none');

    expect(evidence).toMatchObject({ verdict: 'match', differences: [] });
    expect(evidence.responses.map((it) => new URL(it.url).pathname)).toContain('/api/service');
  });

  it('P2.3 숨긴 누출을 켜면 화면은 잠긴 채 server/paid만 어긋난다', async () => {
    const evidence = await inspect('basic-expired', 'hidden-leak');

    expect(evidence.verdict).toBe('mismatch');
    expect(evidence.differences).toEqual([{ side: 'server', resource: 'paid', expected: false, actual: true }]);
    expect(evidence.observed?.screen.presence.paid).toBe(false);
  });

  it('P2.1 대조군: Basic × 정상은 유료 본문이 보이는 상태로 일치한다', async () => {
    const evidence = await inspect('basic-active', 'none');

    expect(evidence).toMatchObject({ verdict: 'match' });
    expect(evidence.observed?.screen.presence.paid).toBe(true);
  });

  it('P5.3 서버에 닿지 못하면 uninspected다', async () => {
    const evidence = await inspectCell(browser, {
      baseUrl: 'http://127.0.0.1:9',
      cell: cellOf('basic-expired'),
      fault: 'none',
    });

    expect(evidence.verdict).toBe('uninspected');
  });

  it('P2.3 스크립트를 끄면 화면이 비고 잠긴 내용이 없다', async () => {
    const context = await browser.newContext({ javaScriptEnabled: false });
    try {
      const page = await context.newPage();
      const response = await page.goto(baseUrl);

      expect(response?.status()).toBe(200);
      expect((await page.locator('body').innerText()).trim()).toBe('');
      const html = (await response?.text()) ?? '';
      expect(Object.values(CANARIES).flat().filter((it) => html.includes(it))).toEqual([]);
    } finally {
      await context.close();
    }
  });
});

describe('P1.1 빌드 산출물에는 보호 콘텐츠가 없다', () => {
  it('P1.1 프론트 HTML·번들에 canary와 파일 주소가 0건이다', () => {
    const dist = `${root}frontend/dist`;
    const files = readdirSync(dist, { recursive: true, withFileTypes: true }).filter((it) => it.isFile());
    expect(files.length).toBeGreaterThan(1);

    const needles = Object.values(CANARIES).flat();
    const found = files.flatMap((file) => {
      const text = readFileSync(`${file.parentPath}/${file.name}`, 'utf8');
      return needles.filter((it) => text.includes(it)).map((it) => `${file.name}: ${it}`);
    });

    expect(found).toEqual([]);
  });
});
