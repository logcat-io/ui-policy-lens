import { createRoot, type Root } from 'react-dom/client';
import { flushSync } from 'react-dom';
import { afterEach, describe, expect, it } from 'vitest';
import { Band } from './Band';
import { FaultSwitch } from './FaultSwitch';
import { Counts, Matrix, Meta } from './GridView';
import { CellDetail } from './CellDetail';
import { parseRun, type Run } from './run';

const PLANS = ['Free', 'Basic', 'Pro', 'Ultimate'];
const STATUSES = ['active', 'past_due', 'cancel_scheduled', 'expired'];
const presence = { free: true, paid: false, video: false, download: false, advert: true };

function evidence(over: Record<string, unknown> = {}) {
  return {
    differences: [],
    observed: { screen: { presence, notice: 'resubscribe' }, server: { presence, notice: 'resubscribe' } },
    expected: presence,
    expectedNotice: 'resubscribe',
    ...over,
  };
}
const leak = { side: 'server', resource: 'paid', expected: false, actual: true };

function runWith(special: Record<string, Record<string, unknown>> = {}): Run {
  const cells = STATUSES.flatMap((status) =>
    PLANS.map((plan) => {
      const cellId = `${plan.toLowerCase()}-${status}`;
      const reachable = plan !== 'Free' || status === 'active';
      return {
        cellId,
        plan,
        status,
        reachable,
        reason: reachable ? null : 'Free에는 이 구독 상태가 없어',
        verdict: reachable ? 'match' : 'unreachable',
        capturedAt: reachable ? '2026-12-04T00:00:00Z' : null,
        screenshot: reachable ? `/api/runs/r1/cells/${cellId}/screenshot` : null,
        evidence: reachable ? evidence() : null,
        ...special[cellId],
      };
    }),
  );
  return parseRun({
    schemaVersion: 1,
    runId: 'r1',
    fault: 'hidden-leak',
    status: 'completed',
    fixtureRevision: 1,
    buildSha: 'abc123def456',
    createdAt: '2026-12-04T00:00:00Z',
    cells,
  });
}

let root: Root | undefined;
afterEach(() => {
  root?.unmount();
  document.body.replaceChildren();
});
function render(node: React.ReactNode): HTMLElement {
  const host = document.body.appendChild(document.createElement('div'));
  root = createRoot(host);
  flushSync(() => root!.render(node));
  return host;
}
const cell = (host: HTMLElement, id: string) => host.querySelector<HTMLElement>(`#${id}`)!;

const mixed = () =>
  runWith({
    'basic-expired': { verdict: 'mismatch', evidence: evidence({ differences: [leak] }) },
    'pro-active': { verdict: 'uninspected', screenshot: null, evidence: { differences: [], reason: 'Error: capture clipped: document' } },
  });

describe('P4 16칸 격자', () => {
  it('P4.1 16칸이 모두 나오고 도달 가능한 칸은 그 run의 캡처를 보여 준다', () => {
    const host = render(<Matrix run={runWith()} onRerun={() => {}} />);

    expect(host.querySelectorAll('.cell')).toHaveLength(16);
    const shots = [...host.querySelectorAll('img.shot')].map((it) => it.getAttribute('src'));
    expect(shots).toHaveLength(13);
    expect(shots.every((it) => it!.startsWith('/api/runs/r1/cells/'))).toBe(true);
  });

  it('P4.2 Free의 3칸은 도달 불가와 이유를 보이고 포커스를 받지 않는다', () => {
    const host = render(<Matrix run={runWith()} onRerun={() => {}} />);

    for (const id of ['free-past_due', 'free-cancel_scheduled', 'free-expired']) {
      const target = cell(host, id);
      expect(target.innerText, id).toContain('Free에는 이 구독 상태가 없어');
      expect(target.tagName).toBe('DIV');
      expect(target.tabIndex).toBe(-1);
    }
    expect(cell(host, 'basic-active').tagName).toBe('A');
  });

  it('P4.3 검사 중에는 이전 캡처를 보이지 않고 판정도 없다', () => {
    const host = render(<Matrix run={{ ...runWith(), status: 'running' }} onRerun={() => {}} />);

    expect(host.querySelectorAll('img.shot, a.cell')).toHaveLength(0);
    expect(cell(host, 'basic-active').innerText).toContain('검사 중');
    expect(host.innerText).not.toContain('일치');
  });

  it('P5.3 검사 못 함 칸은 캡처 없이 이유를 보이고 일치 수에서 빠진다', () => {
    const run = mixed();
    const host = render(
      <>
        <Counts run={run} />
        <Matrix run={run} onRerun={() => {}} />
      </>,
    );

    expect(host.querySelector('.counts')!.textContent).toBe('어긋남 1검사 못 함 1일치 11도달 불가 3');
    expect(cell(host, 'pro-active').innerText).toContain('캡처가 잘렸어');
    expect(cell(host, 'pro-active').querySelector('img')).toBeNull();
  });

  it('P5.2 어긋난 칸은 관찰값으로 만든 요약을 보인다', () => {
    const host = render(<Matrix run={mixed()} onRerun={() => {}} />);

    expect(cell(host, 'basic-expired').innerText).toContain('응답에만 있음: 유료 본문');
    expect(cell(host, 'basic-expired').getAttribute('href')).toBe('/cell?fault=hidden-leak&run=r1&cell=basic-expired');
  });
});

describe('P5.2 칸 상세는 어느 층이 다른지 보인다', () => {
  const body = '{"paid":{"access":"locked","body":"<img src=x onerror=alert(1)>"},"free":{"title":"t"}}';
  const detail = () => {
    const run = runWith({
      'basic-expired': {
        verdict: 'mismatch',
        evidence: evidence({
          differences: [leak],
          observed: {
            screen: { presence, notice: 'resubscribe' },
            server: { presence: { ...presence, paid: true }, notice: 'resubscribe' },
          },
          responses: [{ url: '/api/service', status: 200, body }],
        }),
      },
    });
    return <CellDetail run={run} cell={run.cells.find((it) => it.cellId === 'basic-expired')!} />;
  };

  it('P5.2 유료 본문 행의 응답 칸만 "다름"이고 화면·권한 표는 칠하지 않는다', () => {
    const host = render(detail());

    const off = [...host.querySelectorAll('.tri td.off')];
    expect(off).toHaveLength(1);
    const row = off[0]!.closest('tr')!;
    expect(row.querySelector('th')!.textContent).toBe('유료 본문');
    expect([...row.querySelectorAll('td')].map((it) => it.textContent)).toEqual(['—잠금', '●보냄 · 다름', '—불허']);
    expect(host.querySelector('h1')!.textContent).toBe('화면은 잠겼는데 응답에 유료 본문이 있어');
  });

  it('P5.2 응답 원문은 글자로만 그리고 새는 자리만 표시한다', () => {
    const host = render(detail());

    expect(host.querySelector('pre img')).toBeNull();
    expect(host.querySelector('pre')!.textContent).toContain('<img src=x');
    const flagged = [...host.querySelectorAll('pre .ln.flag')].map((it) => it.textContent).join('');
    expect(flagged).toContain('"paid"');
    expect(flagged).not.toContain('"free"');
  });

  it('P5.3 검사 못 한 칸의 상세는 화면·응답을 "모름"으로 보인다', () => {
    const run = mixed();
    const host = render(<CellDetail run={run} cell={run.cells.find((it) => it.cellId === 'pro-active')!} />);

    expect(host.querySelector('h1')!.textContent).toBe('이 칸은 검사하지 못했어');
    expect(host.querySelectorAll('.tri td.off')).toHaveLength(0);
    expect(host.querySelector('.tri tbody')!.textContent).toContain('?모름');
    expect(host.querySelector('img.shot')).toBeNull();
  });
});

describe('DESIGN 띠 문구는 상태마다 사실을 말한다', () => {
  const failed = { verdict: 'uninspected', screenshot: null, evidence: { differences: [], reason: 'Timeout' } };
  const reachableIds = () => runWith().cells.filter((it) => it.reachable).map((it) => it.cellId);
  const allFailed = () => runWith(Object.fromEntries(reachableIds().map((id) => [id, failed])));

  const read = (run: Run) => {
    const host = render(<Band run={run} />);
    return {
      line: host.querySelector('.band-bar span')!.textContent,
      title: host.querySelector('.band-body h2')!.textContent,
      body: host.querySelector('.band-body p')?.textContent,
    };
  };

  it('DESIGN 결함을 켰는데 어긋남 0이면 검사가 찾지 못했다고 말한다', () => {
    expect(read(runWith())).toEqual({
      line: '결함을 켰는데 어긋난 칸이 없어.',
      title: '켠 결함을 검사가 찾지 못했어',
      body: '결함이 적용되지 않았거나 검사가 놓쳤을 수 있어. 다시 검사해 줘.',
    });
  });

  it('DESIGN 결함 끔에 어긋남 0이면 결함을 켜 보라고 한다', () => {
    expect(read({ ...runWith(), fault: 'none' })).toEqual({
      line: '어긋난 칸이 없어. 위에서 결함을 켜 봐.',
      title: '지금은 화면·응답·권한 표가 같아',
      body: '결함을 켜면 화면이나 응답이 권한 표와 다른 칸을 볼 수 있어.',
    });
  });

  it('DESIGN 13칸이 전부 실패하면 13칸이라고 말한다', () => {
    expect(read(allFailed())).toEqual({
      line: '검사 못 한 칸이 있어. 어긋남이 없다고 말할 수 없어.',
      title: '13칸을 모두 검사하지 못했어',
      body: '다시 검사해 줘.',
    });
  });

  it('DESIGN 일부만 실패하면 일부라고 말한다', () => {
    expect(read(runWith({ 'pro-active': failed })).title).toBe('일부 칸을 검사하지 못했어');
  });

  it('DESIGN 어긋남과 검사 못 함이 같이 있으면 한 줄에 둘 다 적는다', () => {
    const run = runWith({
      'basic-expired': { verdict: 'mismatch', evidence: evidence({ differences: [leak] }) },
      'pro-active': failed,
      'pro-expired': failed,
    });

    expect(read(run).line).toBe('Basic · 만료: 응답에만 있음: 유료 본문 · 검사 못 함 2칸');
  });
});

describe('P5.1 결함 전환은 네 값을 고를 수 있다', () => {
  it('P5.1 네 radio가 모두 활성이고 "준비 중"이 없다', () => {
    const host = render(<FaultSwitch value="none" busy={false} onChange={() => {}} />);

    expect([...host.querySelectorAll('input')].map((it) => [it.value, it.disabled])).toEqual([
      ['none', false],
      ['hidden-leak', false],
      ['visible-leak', false],
      ['false-lock', false],
    ]);
    expect(host.textContent).not.toContain('준비 중');
  });

  it('D26 검사 중에는 전환할 수 없다', () => {
    const host = render(<FaultSwitch value="none" busy onChange={() => {}} />);

    expect(host.querySelector('fieldset')!.disabled).toBe(true);
  });
});

describe('P4.3 격자 하단은 어느 빌드·fixture의 run인지 적는다', () => {
  it('P4.3 buildSha와 fixtureRevision이 보인다', () => {
    const host = render(<Meta run={runWith()} />);

    expect(host.textContent).toContain('build abc123def456');
    expect(host.textContent).toContain('fixture 1');
  });
});
