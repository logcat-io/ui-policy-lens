export type TestAccount = { accountId: string; plan: string; status: string; revision: number; seedStatus: string };
export type DemoSession = { accounts: TestAccount[]; currentAccountId: string | null };

export async function change(method: 'POST' | 'PATCH', path: string, body?: unknown): Promise<Response> {
  await fetch('/api/demo/csrf', { cache: 'no-store' });
  // SPA 방식에서는 헤더에 XSRF-TOKEN cookie의 값을 그대로 보낸다. Origin은 브라우저가 붙인다.
  const token = document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]+)/)?.[1];
  if (!token) throw new Error('missing csrf cookie');
  return fetch(path, {
    method,
    headers: { 'X-XSRF-TOKEN': decodeURIComponent(token), 'Content-Type': 'application/json' },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
}

export class HttpError extends Error {
  readonly status: number;
  constructor(status: number) {
    super(`request failed: ${status}`);
    this.status = status;
  }
}

function requireOk(response: Response): Response {
  if (!response.ok) throw new HttpError(response.status);
  return response;
}

function toAccount(value: unknown): TestAccount {
  const { accountId, plan, status, revision, seedStatus } = (value ?? {}) as Record<string, unknown>;
  if (
    typeof accountId !== 'string' ||
    typeof plan !== 'string' ||
    typeof status !== 'string' ||
    typeof revision !== 'number' ||
    typeof seedStatus !== 'string'
  ) {
    throw new Error('invalid account');
  }
  return { accountId, plan, status, revision, seedStatus };
}

function toSession(value: unknown): DemoSession {
  const { accounts, currentAccountId } = (value ?? {}) as Record<string, unknown>;
  if (!Array.isArray(accounts)) throw new Error('invalid session response');
  return {
    accounts: accounts.map(toAccount),
    currentAccountId: typeof currentAccountId === 'string' ? currentAccountId : null,
  };
}

/** 방문자가 아직 없으면 null. */
export async function readSession(signal: AbortSignal): Promise<DemoSession | null> {
  const response = await fetch('/api/demo/session', { cache: 'no-store', signal });
  if (response.status === 401) return null;
  return toSession(await requireOk(response).json());
}

export async function startDemo(): Promise<void> {
  requireOk(await change('POST', '/api/demo/session'));
}

export async function signIn(accountId: string): Promise<void> {
  requireOk(await change('POST', `/api/demo/accounts/${encodeURIComponent(accountId)}/sign-in`));
}

/** 409는 다른 곳에서 먼저 바꾼 것이다. 호출부가 다시 읽는다. */
export async function changeStatus(account: TestAccount, status: string): Promise<'changed' | 'conflict'> {
  const response = await change('PATCH', `/api/demo/accounts/${encodeURIComponent(account.accountId)}/subscription`, {
    status,
    revision: account.revision,
  });
  if (response.status === 409) return 'conflict';
  requireOk(response);
  return 'changed';
}
