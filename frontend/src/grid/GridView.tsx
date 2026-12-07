import { statusLabel, STATUSES } from '../service/labels';
import { cellName, failureText, summary, VERDICT_NAMES } from './copy';
import { Badge } from './icons';
import { isPending, type Cell, type Run } from './run';

const PLANS = ['Free', 'Basic', 'Pro', 'Ultimate'];

export const cellHref = (run: Run, cellId: string) =>
  `/cell?fault=${encodeURIComponent(run.fault)}&run=${encodeURIComponent(run.runId)}&cell=${cellId}`;

export function Counts({ run }: { run: Run }) {
  if (isPending(run)) return <div className="counts"><Badge verdict="pending" /></div>;
  const count = (verdict: string) => run.cells.filter((it) => it.verdict === verdict).length;
  return (
    <div className="counts">
      {(['mismatch', 'uninspected', 'match', 'unreachable'] as const).map((verdict) => (
        <Badge key={verdict} verdict={verdict} count={count(verdict)} />
      ))}
    </div>
  );
}

function GridCell({ run, cell, onRerun }: { run: Run; cell: Cell; onRerun: () => void }) {
  const name = cellName(cell);
  // 검사가 끝나기 전에는 어떤 판정도 캡처도 보이지 않는다.
  const verdict = !cell.reachable ? 'unreachable' : isPending(run) || !cell.verdict ? 'pending' : cell.verdict;
  const sum = verdict === 'mismatch' ? summary(cell.differences) : '';
  const label = [name, VERDICT_NAMES[verdict], sum].filter(Boolean).join(', ');
  const head = (extra: React.ReactNode) => (
    <header>
      <span className="who">{name}</span>
      <Badge verdict={verdict} />
      {extra}
    </header>
  );

  if (verdict === 'unreachable') {
    return (
      <div className="cell unreachable hatch" id={cell.cellId} role="group" aria-label={label}>
        {head(<span className="who">{cell.reason}</span>)}
        <div className="fill">
          <span>{cell.reason}</span>
        </div>
      </div>
    );
  }
  if (verdict === 'pending') {
    return (
      <div className="cell" id={cell.cellId} role="group" aria-label={label}>
        {head(null)}
        <div className="fill">
          <span>이전 캡처는 지웠어</span>
        </div>
      </div>
    );
  }
  if (verdict === 'uninspected' || !cell.screenshot) {
    const why = failureText(cell.failure);
    return (
      <div className="cell uninspected dots" id={cell.cellId} role="group" aria-label={label}>
        {head(<span className="sum">{why}</span>)}
        <div className="fill">
          <span>일치로 세지 않아</span>
          <button onClick={onRerun}>전체 다시 검사</button>
        </div>
      </div>
    );
  }
  return (
    <a className={`cell ${verdict}`} id={cell.cellId} href={cellHref(run, cell.cellId)} aria-label={label}>
      {head(<span className="sum">{sum}</span>)}
      <img className="shot" src={cell.screenshot} alt="" width="640" height="320" />
    </a>
  );
}

/** 열 = 등급 4, 행 = 구독 상태 4. */
export function Matrix({ run, onRerun }: { run: Run; onRerun: () => void }) {
  return (
    <div className="matrix" id="grid" tabIndex={-1}>
      <div className="corner" />
      {PLANS.map((plan) => (
        <div className="colh" key={plan}>
          {plan}
        </div>
      ))}
      {STATUSES.map((status) => [
        <div className="rowh" key={status}>
          {statusLabel(status)}
        </div>,
        ...PLANS.map((plan) => {
          const cell = run.cells.find((it) => it.plan === plan && it.status === status);
          return cell ? <GridCell key={cell.cellId} run={run} cell={cell} onRerun={onRerun} /> : <div key={plan + status} />;
        }),
      ])}
    </div>
  );
}

const PROGRESS = { queued: '검사기를 기다리는 중', running: '검사 중', completed: '검사 끝', failed: '검사 끝' };

export function Meta({ run }: { run: Run }) {
  return (
    <p className="meta">
      합성 데이터 · run {run.runId.slice(0, 8)} · {new Date(run.createdAt).toLocaleString('ko-KR')} · {PROGRESS[run.status]} ·
      build {run.buildSha} · fixture {run.fixtureRevision}
    </p>
  );
}
