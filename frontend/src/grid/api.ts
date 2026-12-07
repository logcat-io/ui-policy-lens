import { change, HttpError, readSession, startDemo } from '../demo';
import { parseRun, type Run } from './run';

/** 지금 계정 구성의 판. 서버와 다르면 409가 온다. */
const FIXTURE_REVISION = 1;

export async function ensureDemo(signal: AbortSignal): Promise<void> {
  if ((await readSession(signal)) === null) await startDemo();
}

export async function createRun(fault: string): Promise<string> {
  const response = await change('POST', '/api/runs', {
    fault,
    fixtureRevision: FIXTURE_REVISION,
    idempotencyKey: crypto.randomUUID(),
  });
  if (!response.ok) throw new HttpError(response.status);
  const body = (await response.json()) as { runId?: unknown };
  if (typeof body.runId !== 'string') throw new Error('invalid run response');
  return body.runId;
}

export async function readRun(path: string, signal?: AbortSignal): Promise<Run> {
  const response = await fetch(`/api/runs/${path}`, { cache: 'no-store', ...(signal ? { signal } : {}) });
  if (!response.ok) throw new HttpError(response.status);
  return parseRun(await response.json());
}
