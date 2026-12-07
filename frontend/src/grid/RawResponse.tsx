import type { Cell } from './run';

/** `/api/service` 원문을 글자로만 그린다. 응답 쪽 차이가 있는 최상위 필드만 칠한다. */
export function RawResponse({ cell }: { cell: Cell }) {
  const service = cell.responses.find((it) => it.url === '/api/service');
  if (service?.body === undefined) return <p className="sub">저장된 응답 원문이 없어.</p>;
  // 권한이 없는데 보낸 것만 칠한다.
  const leaked = new Set<string>(
    cell.differences.filter((it) => it.side === 'server' && it.expected !== true).map((it) => it.resource),
  );
  let fields: [string, unknown][];
  try {
    fields = Object.entries(JSON.parse(service.body) as Record<string, unknown>);
  } catch {
    return <pre tabIndex={0}>{service.body}</pre>;
  }
  return (
    <pre tabIndex={0}>
      <span className="ln">{'{'}</span>
      {fields.map(([key, value], index) => (
        <span className={leaked.has(key) ? 'ln flag' : 'ln'} key={key}>
          {`  ${JSON.stringify(key)}: ${JSON.stringify(value)}${index < fields.length - 1 ? ',' : ''}`}
        </span>
      ))}
      <span className="ln">{'}'}</span>
    </pre>
  );
}
