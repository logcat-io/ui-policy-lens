// PRD 북극성(심은 결함 3종 탐지)과 가드레일(결함 없는 run의 거짓 경보·권한 없는 전달 0)을 잰다.
// 판정은 policy-check와 같은 run API의 저장값이다. 조건을 못 맞추면 exit 1, 검사를 믿을 수 없으면 exit 2.
import { parseArgs } from 'node:util';
import { runCheck, type CheckResult } from './policy-check.ts';

const SEEDED = [
  { fault: 'hidden-leak', cellId: 'basic-expired', sides: 'server/paid' },
  { fault: 'visible-leak', cellId: 'basic-expired', sides: 'screen/paid,server/paid' },
  { fault: 'false-lock', cellId: 'basic-active', sides: 'screen/paid' },
];

async function main(): Promise<number> {
  const { values } = parseArgs({
    options: { 'base-url': { type: 'string' }, runs: { type: 'string', default: '20' } },
  });
  const baseUrl = values['base-url'];
  const runs = Number(values.runs);
  if (!baseUrl || !Number.isInteger(runs) || runs < 1) throw new Error('usage: measure --base-url <url> [--runs 20]');

  const durations: number[] = [];
  async function check(fault: string): Promise<CheckResult> {
    const started = Date.now();
    const result = await runCheck({ baseUrl: baseUrl!, fault, json: false, timeoutMs: 120_000 }, () => {});
    durations.push((Date.now() - started) / 1000);
    return result;
  }

  let caught = 0;
  for (const seeded of SEEDED) {
    const result = await check(seeded.fault);
    const flagged = result.cells.filter((it) => it.verdict !== 'match' && it.verdict !== 'unreachable');
    const [only] = flagged;
    const sides = only?.differences.map((it) => `${it.side}/${it.resource}`).join(',');
    const ok = flagged.length === 1 && only!.verdict === 'mismatch' && only!.cellId === seeded.cellId && sides === seeded.sides;
    if (ok) caught++;
    console.log(
      `fault=${seeded.fault} run=${result.runId} flagged=${flagged.map((it) => `${it.cellId}:${it.verdict}`).join(',') || 'none'} ` +
        `sides=${sides ?? '-'} ${ok ? 'CAUGHT' : 'MISSED'}`,
    );
  }

  let falseAlarms = 0;
  let uninspected = 0;
  let unauthorized = 0;
  let matched = 0;
  for (let index = 1; index <= runs; index++) {
    const result = await check('none');
    const count = (verdict: string) => result.cells.filter((it) => it.verdict === verdict).length;
    // 권한이 없는데 응답이나 화면에 있었던 콘텐츠.
    const delivered = result.cells
      .flatMap((it) => it.differences)
      .filter((it) => it.resource !== 'notice' && it.expected === false && it.actual === true).length;
    falseAlarms += count('mismatch');
    uninspected += count('uninspected');
    matched += count('match');
    unauthorized += delivered;
    console.log(
      `none ${index}/${runs} run=${result.runId} match=${count('match')} mismatch=${count('mismatch')} ` +
        `uninspected=${count('uninspected')} unreachable=${count('unreachable')} unauthorized=${delivered} exit=${result.exitCode}`,
    );
  }

  // 검사하지 못한 칸이 있으면 "0건"이라고 말할 수 없다.
  const passed = caught === SEEDED.length && falseAlarms === 0 && unauthorized === 0 && uninspected === 0 && matched === 13 * runs;
  console.log(`north-star caught=${caught}/${SEEDED.length}`);
  console.log(
    `guardrail runs=${runs} matched=${matched}/${13 * runs} false_alarms=${falseAlarms} ` +
      `unauthorized_deliveries=${unauthorized} uninspected=${uninspected}`,
  );
  console.log(`seconds_per_run min=${Math.min(...durations).toFixed(1)} max=${Math.max(...durations).toFixed(1)}`);
  console.log(passed ? 'PASS' : 'FAIL');
  return passed ? 0 : 1;
}

process.exitCode = await main().catch((error: Error) => {
  console.error(`measure: ${error.message}`);
  return 2;
});
