// 검사기의 브라우저는 서비스 origin 안에서만 움직인다. 다른 origin 요청, 모든 redirect, WebSocket은 막는다.
import type { BrowserContext } from 'playwright';

/** 막은 이유가 담기는 목록을 돌려준다. 하나라도 있으면 그 칸은 검사하지 못한 것이다. */
export async function guardOrigin(context: BrowserContext, baseUrl: string): Promise<string[]> {
  const allowed = new URL(baseUrl).origin;
  const blocked: string[] = [];
  // 주소의 query는 남기지 않는다.
  const block = (what: string, url: string) => blocked.push(`blocked ${what}: ${new URL(url).origin}`);

  await context.route('**/*', async (route) => {
    const url = route.request().url();
    try {
      if (new URL(url).origin !== allowed) {
        block('request', url);
        return await route.abort('blockedbyclient');
      }
      // 브라우저가 따라가는 redirect는 route를 다시 지나지 않는다. 직접 받아서 3xx를 끊는다.
      const response = await route.fetch({ maxRedirects: 0 });
      if (response.status() >= 300 && response.status() < 400) {
        block('redirect from', url);
        return await route.abort('blockedbyclient');
      }
      await route.fulfill({ response });
    } catch {
      // 연결 실패나 닫히는 중인 context. 브라우저에는 실패한 요청으로 보인다.
      await route.abort().catch(() => {});
    }
  });
  // 서비스는 WebSocket을 쓰지 않는다. connectToServer를 부르지 않으면 서버에 연결하지 않는다.
  await context.routeWebSocket(/.*/, async (socket) => {
    block('websocket', socket.url());
    await socket.close();
  });
  return blocked;
}
