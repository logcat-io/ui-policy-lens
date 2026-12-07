// T5: 실제 production build 화면에서 CSP 위반·콘솔 오류·차단된 요청이 0인지 본다. 로컬 CA를 신뢰하는 runner 컨테이너에서 실행한다.
import { chromium } from 'playwright';

const origin = process.env.LENS_SERVICE_BASE_URL ?? 'https://lens.test:8060';
const browser = await chromium.launch({ channel: 'chromium' });
const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
const page = await context.newPage();
const problems: string[] = [];
page.on('console', (message) => {
  // 첫 방문의 세션 조회가 401인 것은 정상 흐름이다(방문자가 아직 없다).
  if (/status of 401/.test(message.text())) return;
  if (message.type() === 'error' || /content security policy|refused to/i.test(message.text())) problems.push(`console ${message.type()}: ${message.text().slice(0, 200)}`);
});
page.on('pageerror', (error) => problems.push(`pageerror: ${error.message.slice(0, 200)}`));
page.on('requestfailed', (request) => request.failure()?.errorText === 'net::ERR_ABORTED' || problems.push(`requestfailed: ${new URL(request.url()).pathname} ${request.failure()?.errorText}`));
await page.addInitScript(() => document.addEventListener('securitypolicyviolation', (event) => console.error(`CSP violation: ${event.violatedDirective} ${event.blockedURI}`)));

await page.goto(`${origin}/?fault=hidden-leak`);
await page.getByText('검사 끝').waitFor({ timeout: 90_000 });
const images = await page.locator('img.shot').evaluateAll((all) => all.map((it) => (it as HTMLImageElement).naturalWidth));
const fonts = await page.evaluate(() => document.fonts.size);
await page.goto(`${origin}/service`);
await page.waitForTimeout(1500);
console.log(JSON.stringify({ grid: 'loaded', loadedImages: images.filter((width) => width > 0).length, totalImages: images.length, fontFaces: fonts, problems }));
await browser.close();
process.exitCode = problems.length ? 1 : 0;
