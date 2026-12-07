import { createRoot, type Root } from 'react-dom/client';
import { flushSync } from 'react-dom';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { useServiceContent, type LoadResult } from './useServiceContent';

// 네트워크 경계만 대역으로 바꿔 응답 도착 순서를 직접 정한다.
let pending: ((value: LoadResult<string>) => void)[] = [];
const load = () => new Promise<LoadResult<string>>((resolve) => pending.push(resolve));
const paid = (body: string): LoadResult<string> => ({ kind: 'ready', content: body });

function Probe() {
  const { view, reload } = useServiceContent(load);
  return <button onClick={reload}>{view.kind === 'ready' ? view.content : view.kind}</button>;
}

let root: Root;
let host: HTMLElement;
beforeEach(() => {
  pending = [];
  host = document.body.appendChild(document.createElement('div'));
  root = createRoot(host);
  flushSync(() => root.render(<Probe />));
});
afterEach(() => {
  root.unmount();
  document.body.replaceChildren();
});

const settle = () => new Promise((resolve) => setTimeout(resolve, 0));
const started = (count: number) => expect.poll(() => pending.length).toBe(count);
async function answer(index: number, value: LoadResult<string>) {
  pending[index]!(value);
  await settle();
}

describe('P3.2 이전에 받은 내용이 다시 나타나지 않는다', () => {
  it('P3.2 pagehide가 끝나기 전에 화면에서 내용이 지워진다', async () => {
    await started(1);
    await answer(0, paid('old paid'));
    await expect.poll(() => host.textContent).toBe('old paid');

    window.dispatchEvent(new PageTransitionEvent('pagehide'));

    expect(host.textContent).toBe('loading');
  });

  it('P3.2 pagehide 뒤에 도착한 응답은 그리지 않는다', async () => {
    await started(1);
    window.dispatchEvent(new PageTransitionEvent('pagehide'));

    await answer(0, paid('old paid'));

    expect(host.textContent).toBe('loading');
  });

  it('P3.2 새 요청 뒤에 늦게 도착한 이전 응답은 새 응답을 덮지 않는다', async () => {
    await started(1);
    host.querySelector('button')!.click();
    await started(2);

    await answer(1, paid('new locked'));
    await answer(0, paid('old paid'));

    expect(host.textContent).toBe('new locked');
  });
});

describe('P3.1 복원·이동 뒤에는 새로 조회한다', () => {
  it.each([
    ['persisted pageshow', () => new PageTransitionEvent('pageshow', { persisted: true })],
    ['popstate', () => new PopStateEvent('popstate')],
  ])('P3.1 %s면 이전 내용을 지우고 다시 조회한다', async (_, event) => {
    await started(1);
    await answer(0, paid('old paid'));

    flushSync(() => void window.dispatchEvent(event()));

    await started(2);
    expect(host.textContent).toBe('loading');
  });

  it('P3.1 조회가 실패하면 error가 되고 이전 내용이 남지 않는다', async () => {
    await started(1);
    await answer(0, { kind: 'error' });

    expect(host.textContent).toBe('error');
  });
});
