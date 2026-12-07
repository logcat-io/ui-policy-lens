import { useEffect, useState } from 'react';
import { HttpError } from '../demo';
import { readRun } from './api';
import { CellDetail } from './CellDetail';
import type { Run } from './run';

export function DetailPage() {
  const query = new URLSearchParams(location.search);
  const runId = query.get('run') ?? '';
  const cellId = query.get('cell') ?? '';
  const back = `/?fault=${encodeURIComponent(query.get('fault') ?? 'hidden-leak')}&run=${encodeURIComponent(runId)}#${cellId}`;
  const [state, setState] = useState<Run | 'loading' | 'gone' | 'error'>('loading');

  useEffect(() => {
    const controller = new AbortController();
    readRun(`${encodeURIComponent(runId)}/cells/${encodeURIComponent(cellId)}`, controller.signal).then(
      (run) => !controller.signal.aborted && setState(run),
      (error) => {
        if (controller.signal.aborted) return;
        setState(error instanceof HttpError && (error.status === 404 || error.status === 401) ? 'gone' : 'error');
      },
    );
    return () => controller.abort();
  }, [runId, cellId]);

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') location.href = back;
    };
    addEventListener('keydown', onKey);
    return () => removeEventListener('keydown', onKey);
  }, [back]);

  return (
    <>
      <header className="top">
        <a className="btn" href={back}>
          격자로 (Esc)
        </a>
      </header>
      <main className="page read">
        {typeof state === 'object' && state.cells[0] ? (
          <CellDetail run={state} cell={state.cells[0]} />
        ) : (
          <div className="state" role="status">
            <b>
              {state === 'loading' ? '불러오는 중' : state === 'gone' ? '이 검사 결과는 지워졌어' : '불러오지 못했어'}
            </b>
          </div>
        )}
      </main>
    </>
  );
}
