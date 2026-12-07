import { useEffect, useState } from 'react';
import { changeStatus, readSession, signIn, startDemo, type DemoSession } from './demo';
import { parseServiceContent, type ServiceContent } from './service/content';
import { accountLabel, accountOrder, statusLabel, STATUSES } from './service/labels';
import { applyScreenFault } from './service/screenFault';
import { ServiceView } from './service/ServiceView';
import { useServiceContent, type LoadResult } from './service/useServiceContent';

type Page = { session: DemoSession | null; content: ServiceContent | null };

async function fetchContent(signal: AbortSignal): Promise<ServiceContent | null> {
  const response = await fetch('/api/service', { cache: 'no-store', signal });
  if (response.status === 401 || response.status === 403) return null;
  if (!response.ok) throw new Error(`/api/service: ${response.status}`);
  return applyScreenFault(parseServiceContent(await response.json()), response.headers.get('X-Lens-Screen-Fault'));
}

/** 검사기가 찍는 화면(640×320). 선택·제어 UI 없이 서비스 조회 한 번만 한다. */
async function loadCapture(signal: AbortSignal): Promise<LoadResult<ServiceContent>> {
  const content = await fetchContent(signal);
  return content ? { kind: 'ready', content } : { kind: 'signed-out' };
}

async function loadPage(signal: AbortSignal): Promise<LoadResult<Page>> {
  const session = await readSession(signal);
  const content = session?.currentAccountId ? await fetchContent(signal) : null;
  return { kind: 'ready', content: { session, content } };
}

export function CaptureApp() {
  const { view } = useServiceContent(loadCapture);
  return (
    <main className="svcpage">
      {view.kind === 'ready' ? <ServiceView content={view.content} /> : view.kind === 'error' ? <p role="alert">불러오지 못했어요</p> : null}
    </main>
  );
}

export function App() {
  useEffect(() => void (document.title = '주간 설계실'), []);
  const { view, reload } = useServiceContent(loadPage);
  const [problem, setProblem] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const act = async (action: () => Promise<string | void>) => {
    setBusy(true);
    setProblem(null);
    try {
      setProblem((await action()) ?? null);
    } catch {
      setProblem('요청이 실패했어요. 다시 눌러 주세요.');
    } finally {
      setBusy(false);
      reload();
    }
  };

  if (view.kind === 'loading') return <main className="svcpage"><p>불러오는 중</p></main>;
  if (view.kind !== 'ready') {
    return (
      <main className="svcpage">
        <p role="alert">불러오지 못했어요.</p>
        <button onClick={reload}>다시 불러오기</button>
      </main>
    );
  }

  const { session, content } = view.content;
  const current = session?.accounts.find((it) => it.accountId === session.currentAccountId);
  return (
    <main className="svcpage">
      <h1>예시 서비스</h1>
      {problem && <p role="alert">{problem}</p>}
      {!session && (
        <div className="pick">
          <button disabled={busy} onClick={() => act(startDemo)}>
            데모 시작
          </button>
        </div>
      )}
      {session && (
        <nav className="pick" aria-label="시험 계정">
          {session.accounts.toSorted(accountOrder).map((account) => (
            <button
              key={account.accountId}
              disabled={busy}
              aria-current={account.accountId === session.currentAccountId ? 'page' : undefined}
              onClick={() => act(() => signIn(account.accountId))}
            >
              {accountLabel(account.plan, account.status)}
              {account.status !== account.seedStatus && ` (원래 ${statusLabel(account.seedStatus)})`}
            </button>
          ))}
        </nav>
      )}
      {current && current.plan !== 'Free' && (
        <div className="pick" role="group" aria-label="이 계정의 구독 상태 바꾸기">
          <span>구독 상태 바꾸기</span>
          {STATUSES.map((status) => (
            <button
              key={status}
              disabled={busy || status === current.status}
              onClick={() =>
                act(async () => {
                  if ((await changeStatus(current, status)) === 'conflict') return '다른 곳에서 먼저 바뀌었어요. 지금 상태를 다시 보여 드려요.';
                })
              }
            >
              {statusLabel(status)}로 변경
            </button>
          ))}
        </div>
      )}
      {content && <ServiceView content={content} />}
    </main>
  );
}
