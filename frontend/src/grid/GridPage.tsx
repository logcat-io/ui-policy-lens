import { useCallback, useEffect, useRef, useState } from 'react';
import { HttpError } from '../demo';
import { createRun, ensureDemo, readRun } from './api';
import { Band } from './Band';
import { FAULTS } from './copy';
import { FaultSwitch } from './FaultSwitch';
import { Counts, Matrix, Meta } from './GridView';
import { isPending, type Run } from './run';

type State =
  | { kind: 'loading' }
  | { kind: 'run'; run: Run }
  | { kind: 'empty' }
  | { kind: 'limit' }
  | { kind: 'unsupported' }
  | { kind: 'error' };

const POLL_MS = 700;

function readQuery() {
  const query = new URLSearchParams(location.search);
  const fault = FAULTS.find((it) => it.value === query.get('fault'))?.value ?? 'hidden-leak';
  return { fault, runId: query.get('run') };
}

const writeQuery = (fault: string, runId: string | null) =>
  history.replaceState(null, '', `/?fault=${fault}${runId ? `&run=${runId}` : ''}${location.hash}`);

export function GridPage() {
  const [fault, setFault] = useState(() => readQuery().fault);
  const [state, setState] = useState<State>({ kind: 'loading' });
  const generation = useRef(0);
  const focused = useRef(false);

  /** 새 요청마다 번호를 올려 이전 run의 늦은 응답을 버린다. */
  const follow = useCallback(async (nextFault: string, existing: string | null) => {
    const mine = ++generation.current;
    const current = () => mine === generation.current;
    setState({ kind: 'loading' });
    try {
      await ensureDemo(new AbortController().signal);
      const runId = existing ?? (await createRun(nextFault));
      if (!current()) return;
      writeQuery(nextFault, runId);
      for (;;) {
        const run = await readRun(runId);
        if (!current()) return;
        setState({ kind: 'run', run });
        if (!isPending(run)) return;
        await new Promise((resolve) => setTimeout(resolve, POLL_MS));
        if (!current()) return;
      }
    } catch (error) {
      if (!current()) return;
      const status = error instanceof HttpError ? error.status : 0;
      // 만료됐거나 서버가 다시 시작해 사라진 run은 이전 결과를 지우고 새로 시작하게 한다.
      if (status === 404 || status === 401) {
        writeQuery(nextFault, null);
        setState({ kind: 'empty' });
      } else if (status === 429) setState({ kind: 'limit' });
      else if (status === 400) setState({ kind: 'unsupported' });
      else setState({ kind: 'error' });
    }
  }, []);

  useEffect(() => {
    const query = readQuery();
    void follow(query.fault, query.runId);
    return () => void (generation.current += 1);
  }, [follow]);

  const run = state.kind === 'run' ? state.run : null;
  const busy = state.kind === 'loading' || (run !== null && isPending(run));

  // 상세에서 Esc로 돌아오면 보던 칸에 포커스를 둔다.
  useEffect(() => {
    if (!run || isPending(run) || focused.current) return;
    focused.current = true;
    if (location.hash) document.getElementById(location.hash.slice(1))?.focus();
  }, [run]);

  const start = (next: string) => {
    setFault(next);
    history.replaceState(null, '', `/?fault=${next}`);
    void follow(next, null);
  };
  const rerun = () => start(fault);

  const message = {
    empty: { title: '지난 검사 결과가 지워졌어', text: '새로 검사해 줘.', action: '16칸 검사' },
    limit: { title: '지금 검사 요청이 많아', text: '대기 자리가 없어. 잠시 뒤 다시 눌러.', action: '다시 검사' },
    unsupported: { title: '이 서버는 결함을 켤 수 없어', text: '결함 끔으로 검사해.', action: '다시 검사' },
    error: { title: '검사를 시작하지 못했어', text: '서버에 연결하지 못했어.', action: '다시 검사' },
  };

  return (
    <>
      <a className="skip" href="#grid">
        16칸으로 건너뛰기
      </a>
      <header className="top">
        <h1>UI Policy Lens</h1>
        {run && <Counts run={run} />}
        <FaultSwitch value={fault} busy={busy} onChange={start} />
        <button disabled={busy} onClick={rerun}>
          다시 검사
        </button>
      </header>
      {(busy || run) && <Band run={run} />}
      <main className="page">
        {run ? (
          <>
            <Matrix run={run} onRerun={rerun} />
            <Meta run={run} />
          </>
        ) : state.kind === 'loading' || state.kind === 'run' ? (
          <div className="state" role="status">
            <b>검사 준비 중</b>
          </div>
        ) : (
          <div className="state" role="alert">
            <b>{message[state.kind].title}</b>
            <p>{message[state.kind].text}</p>
            <button onClick={rerun}>{message[state.kind].action}</button>
          </div>
        )}
      </main>
    </>
  );
}
