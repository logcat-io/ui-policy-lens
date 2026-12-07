// D39 결과 표. 서버 clock 이벤트(timing.jsonl)와 구동기 결과(driver.jsonl), worker monotonic 구간을 합친다.
// 사용: node e1/tools/analyze-d39.ts e1/out
import { readFileSync } from 'node:fs';

const dir = process.argv[2] ?? 'e1/out';
const read = (name: string) => readFileSync(`${dir}/${name}`, 'utf8').split('\n').filter(Boolean).map((line) => JSON.parse(line) as Record<string, any>);
const timing = read('timing.jsonl');
const driver = read('driver.jsonl');
const worker = (() => { try { return read('worker-timing.jsonl'); } catch { return []; } })();

type Run = { created?: number; claim?: number; boots: number[]; finish?: number };
const runs = new Map<string, Run>();
for (const event of timing) {
  if (!event.runId) continue;
  const run = runs.get(event.runId) ?? { boots: [] };
  const at = Date.parse(event.at);
  if (event.event === 'created') run.created = at;
  if (event.event === 'claim') run.claim = at;
  if (event.event === 'bootstrap') run.boots.push(at);
  if (event.event === 'finish') run.finish = at;
  runs.set(event.runId, run);
}

const pct = (values: number[], p: number) => {
  const sorted = [...values].sort((a, b) => a - b);
  return sorted.length ? sorted[Math.min(sorted.length - 1, Math.ceil((p / 100) * sorted.length) - 1)]! : NaN;
};
const row = (name: string, values: number[], unit = 'ms') =>
  `| ${name} | ${values.length} | ${pct(values, 50).toFixed(0)} | ${pct(values, 95).toFixed(0)} | ${Math.max(...values).toFixed(0)} | ${unit} |`;

const phases = ['cold', 'warm', 'pair', 'queue'];
console.log('# D39 측정 결과\n');
for (const phase of phases) {
  const done = driver.filter((entry) => entry.phase === phase && entry.runId && entry.match !== undefined && entry.label !== 'fill');
  const ids = done.map((entry) => entry.runId as string);
  const joined = ids.map((id) => ({ id, run: runs.get(id)! })).filter((it) => it.run?.created && it.run.claim && it.run.finish);
  if (!joined.length) continue;
  const normal = done.every((entry) => entry.status === 'completed' && entry.match === 13 && entry.unreachable === 3 && entry.mismatch === 0 && entry.uninspected === 0);
  console.log(`## ${phase} (run ${done.length}, 모두 13 match·3 unreachable: ${normal ? '예' : '아니오'})\n`);
  console.log('| 지표 | n | p50 | p95 | max | 단위 |\n|---|---|---|---|---|---|');
  console.log(row('queueMs = claim − created', joined.map(({ run }) => run.claim! - run.created!)));
  console.log(row('tokenAgeMs(run 안 최대) = bootstrap − claim', joined.map(({ run }) => Math.max(...run.boots.map((boot) => boot - run.claim!)))));
  console.log(row('runMs = finish − claim', joined.map(({ run }) => run.finish! - run.claim!)));
  console.log(row('endToEndMs = finish − created', joined.map(({ run }) => run.finish! - run.created!)));
  console.log('');
}

if (worker.length) {
  console.log('## worker 칸별 구간(프로세스 내 monotonic, 칸 수 ' + worker.length + ')\n');
  console.log('| 구간 | n | p50 | p95 | max | 단위 |\n|---|---|---|---|---|---|');
  for (const key of ['bootstrapMs', 'inspectMs', 'recordMs']) console.log(row(key, worker.map((entry) => entry[key] as number)));
  console.log('');
}

const fills = driver.filter((entry) => entry.phase === 'queue' && String(entry.label).startsWith('fill'));
if (fills.length) {
  console.log('## 대기 6 / 실행 2\n');
  console.log(`- run 생성 응답: ${fills.map((entry) => `${entry.label}=${entry.httpStatus}`).join(', ')}`);
  const queued = driver.filter((entry) => entry.phase === 'queue' && entry.label === 'done');
  const intervals = queued.map((entry) => runs.get(entry.runId)!).filter((run) => run?.claim && run.finish);
  const edges = intervals.flatMap((run) => [[run.claim!, 1], [run.finish!, -1]] as [number, number][]).sort((a, b) => a[0] - b[0] || a[1] - b[1]);
  let current = 0;
  let peak = 0;
  for (const [, delta] of edges) peak = Math.max(peak, (current += delta));
  console.log(`- 대기에서 시작한 run ${queued.length}개, 서버 이벤트 기준 최대 동시 실행 ${peak}`);
  const queueRuns = queued.map((entry) => runs.get(entry.runId)!).filter((run) => run?.created && run.claim);
  console.log(`- 대기 run의 queueMs max ${Math.max(...queueRuns.map((run) => run.claim! - run.created!))}ms, tokenAge max ${Math.max(...queueRuns.flatMap((run) => run.boots.map((boot) => boot - run.claim!)))}ms`);
  console.log(`- 결과: ${queued.map((entry) => `${entry.status}:${entry.match}/${entry.unreachable}`).join(' ')}`);
}
