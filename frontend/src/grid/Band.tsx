import { useEffect, useState } from 'react';
import { readRun } from './api';
import { cellName, headline, summary } from './copy';
import { cellHref } from './GridView';
import { RawResponse } from './RawResponse';
import { isPending, type Cell, type Run } from './run';

const KEY = 'upl.band';

// 저장값이 없으면 첫 방문이라 펼친다. 저장소를 못 쓰면 펼친다.
function firstVisit(): boolean {
  try {
    const seen = localStorage.getItem(KEY);
    localStorage.setItem(KEY, 'seen');
    return seen === null;
  } catch {
    return true;
  }
}

export function Band({ run }: { run: Run | null }) {
  const [open, setOpen] = useState(firstVisit);
  const [detail, setDetail] = useState<Cell | null>(null);
  const pending = !run || isPending(run);
  const bad = pending ? undefined : run.cells.find((it) => it.verdict === 'mismatch');
  const badId = bad?.cellId;

  useEffect(() => {
    setDetail(null);
    if (!run || !badId) return;
    const controller = new AbortController();
    readRun(`${run.runId}/cells/${badId}`, controller.signal).then(
      (it) => !controller.signal.aborted && setDetail(it.cells[0] ?? null),
      () => {},
    );
    return () => controller.abort();
  }, [run?.runId, badId]);

  const failed = pending ? 0 : run.cells.filter((it) => it.verdict === 'uninspected').length;
  const reachable = run ? run.cells.filter((it) => it.reachable).length : 0;
  const missed = !pending && run.fault !== 'none';
  // DESIGN.md "띠 문구" 표. 위에서부터 먼저 맞는 줄을 쓴다.
  const quiet = pending
    ? { line: '검사 중', title: '새로 검사하고 있어', body: null }
    : failed > 0
      ? {
          line: '검사 못 한 칸이 있어. 어긋남이 없다고 말할 수 없어.',
          title: failed === reachable ? `${reachable}칸을 모두 검사하지 못했어` : '일부 칸을 검사하지 못했어',
          body: '다시 검사해 줘.',
        }
      : missed
        ? {
            line: '결함을 켰는데 어긋난 칸이 없어.',
            title: '켠 결함을 검사가 찾지 못했어',
            body: '결함이 적용되지 않았거나 검사가 놓쳤을 수 있어. 다시 검사해 줘.',
          }
        : {
            line: '어긋난 칸이 없어. 위에서 결함을 켜 봐.',
            title: '지금은 화면·응답·권한 표가 같아',
            body: '결함을 켜면 화면이나 응답이 권한 표와 다른 칸을 볼 수 있어.',
          };
  const line = bad
    ? `${cellName(bad)}: ${summary(bad.differences)}${failed > 0 ? ` · 검사 못 함 ${failed}칸` : ''}`
    : quiet.line;
  return (
    <section className="band" aria-label="어긋난 장면 설명">
      <div className="band-bar">
        <span role="status">{line}</span>
        <button aria-controls="bandbody" aria-expanded={open} onClick={() => setOpen(!open)}>
          {open ? '설명 접기' : '설명 펼치기'}
        </button>
      </div>
      <div className="band-body" id="bandbody" hidden={!open}>
        {bad && run ? (
          <>
            <div>
              <h2>{headline(bad.differences).title}</h2>
              <p>
                {cellName(bad)} 계정이야. {headline(bad.differences).why}
              </p>
              <a className="btn" href={cellHref(run, bad.cellId)}>
                화면·응답·권한 표 대조하기
              </a>
            </div>
            <figure>
              <figcaption>화면 캡처</figcaption>
              {bad.screenshot && <img className="shot" src={bad.screenshot} alt={`${cellName(bad)} 서비스 화면`} />}
            </figure>
            <figure>
              <figcaption>서버 응답</figcaption>
              {detail && <RawResponse cell={detail} />}
            </figure>
          </>
        ) : (
          <div>
            <h2>{quiet.title}</h2>
            {quiet.body && <p>{quiet.body}</p>}
          </div>
        )}
      </div>
    </section>
  );
}
