import { cellName, faultLabel, failureText, headline, RESOURCE_NAMES } from './copy';
import { Badge } from './icons';
import { RawResponse } from './RawResponse';
import { RESOURCES, type Cell, type Resource, type Run } from './run';

type Side = 'screen' | 'server' | 'expected';

function word(resource: Resource, side: Side, present: boolean): string {
  if (resource === 'advert') {
    if (side === 'server') return present ? '표시 지시' : '지시 없음';
    return present ? '보임' : '없음';
  }
  if (side === 'screen') return present ? '보임' : '잠금';
  if (side === 'server') return present ? '보냄' : '안 보냄';
  return present ? '허용' : '불허';
}

function Layers({ cell, unknown }: { cell: Cell; unknown: boolean }) {
  return (
    <table className="tri">
      <thead>
        <tr>
          <th>콘텐츠</th>
          <th>화면</th>
          <th>응답</th>
          <th>권한 표</th>
        </tr>
      </thead>
      <tbody>
        {RESOURCES.map((resource) => (
          <tr key={resource}>
            <th scope="row">{RESOURCE_NAMES[resource]}</th>
            {(['screen', 'server', 'expected'] as const).map((side) => {
              const present = unknown && side !== 'expected' ? undefined : cell[side]?.[resource];
              const off = cell.differences.some((it) => it.side === side && it.resource === resource);
              return (
                <td key={side} className={off && !unknown ? 'off' : ''}>
                  <span className="mark" aria-hidden="true">
                    {present === undefined ? '?' : present ? '●' : '—'}
                  </span>
                  {present === undefined ? '모름' : word(resource, side, present)}
                  {off && !unknown ? ' · 다름' : ''}
                </td>
              );
            })}
          </tr>
        ))}
      </tbody>
    </table>
  );
}

export function CellDetail({ run, cell }: { run: Run; cell: Cell }) {
  const unknown = cell.verdict !== 'match' && cell.verdict !== 'mismatch';
  const notices = cell.differences.filter((it) => it.resource === 'notice');
  const title = unknown
    ? '이 칸은 검사하지 못했어'
    : cell.differences.length
      ? headline(cell.differences).title
      : '화면 · 응답 · 권한 표가 같아';
  return (
    <>
      <h1>{title}</h1>
      <p className="sub">
        <Badge verdict={cell.verdict ?? 'pending'} /> {cellName(cell)} · 켠 결함: {faultLabel(run.fault)} · run{' '}
        {run.runId.slice(0, 8)}
        {cell.capturedAt ? ` · ${new Date(cell.capturedAt).toLocaleTimeString('ko-KR')}` : ''}
      </p>
      <Layers cell={cell} unknown={unknown} />
      {notices.map((it) => (
        <p key={it.side}>
          상태 안내가 달라({it.side === 'screen' ? '화면' : '응답'}): 권한 표 {String(it.expected)}, 관찰 {String(it.actual)}
        </p>
      ))}
      <div className="read">
        {unknown || !cell.screenshot ? (
          <div className="state">
            <b>캡처와 응답이 없어</b>
            <p>{failureText(cell.failure)}. 격자에서 다시 검사해.</p>
          </div>
        ) : (
          <>
            <h2>화면 캡처</h2>
            <a className="big" href={cell.screenshot}>
              <img className="shot" src={cell.screenshot} alt={`${cellName(cell)} 서비스 화면, 원본 크기로 열기`} />
            </a>
            <h2>
              서버 응답 원문 <small className="sub">GET /api/service</small>
            </h2>
            <RawResponse cell={cell} />
          </>
        )}
      </div>
    </>
  );
}
