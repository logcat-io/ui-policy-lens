import { createRoot, type Root } from 'react-dom/client';
import { flushSync } from 'react-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { GridPage } from './GridPage';

let root: Root | undefined;
afterEach(() => {
  root?.unmount();
  document.body.replaceChildren();
  document.cookie = 'XSRF-TOKEN=; max-age=0';
  vi.unstubAllGlobals();
});

// 네트워크 경계만 대역이다. 상태 코드별 화면을 본다.
function serve(statuses: { session: number; run?: number }) {
  document.cookie = 'XSRF-TOKEN=t';
  vi.stubGlobal('fetch', async (path: string, init?: RequestInit) => {
    if (path === '/api/demo/csrf') return new Response('{}');
    if (path === '/api/demo/session' && !init?.method) return new Response('', { status: 401 });
    if (path === '/api/demo/session') return new Response('{}', { status: statuses.session });
    return new Response('{}', { status: statuses.run ?? 500 });
  });
}

function render() {
  const host = document.body.appendChild(document.createElement('div'));
  root = createRoot(host);
  flushSync(() => root!.render(<GridPage />));
  return host;
}

describe('D30 한도를 넘으면 한도 안내를 보인다', () => {
  it.each([
    ['방문자 생성 429', { session: 429 }],
    ['run 생성 429', { session: 200, run: 429 }],
  ])('D30 %s면 "지금 검사 요청이 많아"다', async (_, statuses) => {
    serve(statuses);

    const host = render();

    await expect.poll(() => host.querySelector('[role=alert] b')?.textContent).toBe('지금 검사 요청이 많아');
  });
});

describe('DESIGN 사라진 run의 안내', () => {
  it('DESIGN run이 404면 제목·본문·버튼이 서로 맞는다', async () => {
    history.replaceState(null, '', '/?fault=none&run=gone');
    document.cookie = 'XSRF-TOKEN=t';
    vi.stubGlobal('fetch', async (path: string) =>
      path === '/api/demo/session' ? new Response('{"accounts":[]}') : new Response('', { status: 404 }),
    );

    const host = render();

    await expect.poll(() => host.querySelector('[role=alert] b')?.textContent).toBe('지난 검사 결과가 지워졌어');
    expect(host.querySelector('[role=alert] p')!.textContent).toBe('새로 검사해 줘.');
    expect(host.querySelector('[role=alert] button')!.textContent).toBe('16칸 검사');
  });
});
