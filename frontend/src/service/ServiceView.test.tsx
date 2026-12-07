import { createRoot, type Root } from 'react-dom/client';
import { flushSync } from 'react-dom';
import { afterEach, describe, expect, it } from 'vitest';
import { parseServiceContent } from './content';
import { ServiceView } from './ServiceView';
import '../tokens.css';
import '../service.css';

const locked = {
  account: { plan: 'Basic', status: 'expired' },
  notice: { kind: 'resubscribe' },
  free: { title: '무료 글', body: 'free body' },
  paid: { access: 'locked' },
  video: { access: 'locked' },
  download: { access: 'locked' },
  advert: 'ad text',
};
const granted = {
  ...locked,
  account: { plan: 'Ultimate', status: 'active' },
  notice: { kind: 'none' },
  paid: { access: 'granted', title: '유료 본문', body: 'paid body' },
  video: { access: 'granted', title: 'video title', src: '/v' },
  download: { access: 'granted', name: 'file name', href: '/d' },
  advert: null,
};

let root: Root | undefined;
afterEach(() => {
  root?.unmount();
  document.body.replaceChildren();
});

function render(value: unknown): HTMLElement {
  const host = document.body.appendChild(document.createElement('div'));
  root = createRoot(host);
  flushSync(() => root!.render(<ServiceView content={parseServiceContent(value)} />));
  return host;
}

const lockReasons = (host: HTMLElement) => [...host.querySelectorAll('.slot.locked b')].map((it) => it.textContent);

describe('P2.2 잠긴 자리에는 안내를 보여 준다', () => {
  it('P2.2 만료면 세 자리가 "다시 구독하면 열려요"이고 링크가 없다', () => {
    const host = render(locked);

    expect(lockReasons(host)).toEqual(Array(3).fill('다시 구독하면 열려요'));
    expect(host.querySelectorAll('a')).toHaveLength(0);
    expect(host.innerText).toContain('구독이 만료됐어요');
  });

  it('P2.2 결제 실패면 "결제 확인 후 열려요"와 결제 수단 안내가 보인다', () => {
    const host = render({ ...locked, notice: { kind: 'payment-method' } });

    expect(lockReasons(host)).toEqual(Array(3).fill('결제 확인 후 열려요'));
    expect(host.innerText).toContain('결제 수단을 확인해 주세요');
  });

  it('P2.2 안내가 없으면 잠긴 자리는 필요한 등급을 말한다', () => {
    const host = render({ ...locked, notice: { kind: 'none' } });

    expect(lockReasons(host)).toEqual(['Basic부터 열려요', 'Pro부터 열려요', 'Ultimate부터 열려요']);
    expect(host.innerText).toContain('구독 안내 없음');
  });

  it('P2.2 access가 locked면 응답에 본문이 섞여 와도 화면에 그리지 않는다', () => {
    const host = render({ ...locked, paid: { access: 'locked', body: 'leaked body' } });

    expect(host.textContent).not.toContain('leaked body');
  });
});

describe('D33 눌리지 않는 문구는 링크처럼 보이지 않는다', () => {
  it('D33 안내 줄의 보조 문구는 밑줄 요소가 아닌 span.hint이고 굵기가 400이다', () => {
    const host = render(locked);

    const hint = host.querySelector<HTMLElement>('.strip .hint')!;

    expect(hint.textContent).toBe('다시 구독');
    expect(hint.tagName).toBe('SPAN');
    expect(host.querySelector('u')).toBeNull();
    expect(getComputedStyle(hint)).toMatchObject({ fontWeight: '400', textDecorationLine: 'none' });
  });
});

describe('P2.1 허용된 콘텐츠를 보여 준다', () => {
  it('P2.1 granted면 본문·영상·자료 링크가 보이고 광고와 잠금이 없다', () => {
    const host = render(granted);

    expect(host.innerText).toContain('paid body');
    expect(host.innerText).toContain('video title');
    expect(host.innerText).toContain('file name');
    expect([...host.querySelectorAll('a')].map((it) => it.getAttribute('href'))).toEqual(['/v', '/d']);
    expect(host.querySelectorAll('.slot')).toHaveLength(4);
    expect(host.querySelector('.slot.locked, .strip.ad')).toBeNull();
  });

  it('P2.1 해지 예약이면 종료일을 한국어 날짜로 보여 준다', () => {
    const host = render({ ...granted, notice: { kind: 'ends-at', endsAt: '2026-12-18T00:00:00Z' } });

    expect(host.innerText).toContain('12월 18일에 구독이 끝나요');
  });

  it('P2.1 알 수 없는 응답 모양은 렌더하지 않고 실패한다', () => {
    expect(() => parseServiceContent({ ...locked, paid: { access: 'maybe' } })).toThrow('paid.access');
  });
});
