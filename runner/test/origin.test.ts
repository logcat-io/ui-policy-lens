// 검사기가 고정한 서비스 origin 밖으로 나가지 않는지 본다. 두 서버 모두 loopback이다.
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import { chromium, type Browser } from 'playwright';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import oracle from '../../contracts/policy-oracle.json';
import { inspectCell } from '../src/collect/collectCell';
import { processNextRun } from '../src/worker';

type Handler = (request: IncomingMessage, response: ServerResponse) => void;

let browser: Browser;
beforeAll(async () => {
  browser = await chromium.launch({ channel: process.env.LENS_BROWSER_CHANNEL ?? 'chrome' });
});
afterAll(async () => {
  await browser?.close();
});

const servers: Server[] = [];
async function listen(handler: Handler): Promise<{ url: string; server: Server }> {
  const server = createServer(handler);
  servers.push(server);
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  return { url: `http://127.0.0.1:${(server.address() as { port: number }).port}`, server };
}

/** 바깥 서버가 받은 요청. 비어 있어야 한다. */
let reached: string[] = [];
let outside = '';
beforeEach(async () => {
  reached = [];
  const other = await listen((request, response) => {
    reached.push(`${request.method} ${request.url}`);
    response.end('outside');
  });
  other.server.on('upgrade', (request, socket) => {
    reached.push(`UPGRADE ${request.url}`);
    socket.destroy();
  });
  outside = other.url;
});
afterEach(() => {
  for (const server of servers.splice(0)) {
    server.closeAllConnections();
    server.close();
  }
});

const redirect = (response: ServerResponse, location: string, status = 302) => response.writeHead(status, { Location: location }).end();

/** 검사기가 끝까지 읽을 수 있는 최소 서비스 화면. */
function service(extra: string): Handler {
  return (request, response) => {
    if (request.url === '/api/service') {
      response.setHeader('Content-Type', 'application/json');
      response.end('{"notice":{"kind":"none"}}');
    } else if (request.url === '/moved') {
      redirect(response, `${outside}/moved`);
    } else {
      response.setHeader('Content-Type', 'text/html; charset=utf-8');
      response.end(`<!doctype html><body><p>example service</p>${extra}<script>
        fetch('/api/service').then(() => setTimeout(() => document.body.dataset.ready = 'true', 300));
      </script></body>`);
    }
  };
}

const cell = oracle.cells.find((it) => it.cellId === 'basic-expired')!;
const inspect = (baseUrl: string) => inspectCell(browser, { baseUrl, cell, fault: 'none', signIn: async () => {} });

describe('SEC 검사기는 서비스 origin 밖으로 나가지 않고, 막은 칸은 검사 못 함이다', () => {
  it('SEC 대조군: 같은 origin만 쓰는 화면은 판정까지 간다', async () => {
    const { url } = await listen(service(''));

    expect((await inspect(url)).verdict).toBe('mismatch');
  });

  it('SEC 서비스 화면이 바깥으로 redirect하면 따라가지 않는다', async () => {
    const { url } = await listen((_, response) => redirect(response, `${outside}/landing`));

    const evidence = await inspect(url);

    expect(reached).toEqual([]);
    expect(evidence).toMatchObject({ verdict: 'uninspected', reason: expect.stringContaining('blocked') });
  });

  it.each([
    ['바깥 이미지', () => `<img src="${outside}/pixel.png">`],
    ['바깥 fetch', () => `<script>fetch('${outside}/data').catch(() => {})</script>`],
    ['바깥으로 redirect하는 같은 origin 리소스', () => `<img src="/moved">`],
    ['바깥 WebSocket', () => `<script>new WebSocket('${outside.replace('http', 'ws')}/socket')</script>`],
  ])('SEC %s는 요청하지 않고 검사 못 함이다', async (_, extra) => {
    const { url } = await listen(service(extra()));

    const evidence = await inspect(url);

    expect(reached).toEqual([]);
    expect(evidence).toMatchObject({ verdict: 'uninspected', reason: expect.stringContaining('blocked') });
  });

  it('SEC 내부 API의 redirect에는 key를 들고 따라가지 않는다', async () => {
    const { url } = await listen((_, response) => redirect(response, `${outside}/claim`, 307));

    await expect(processNextRun({ baseUrl: url, key: 'k', browser })).rejects.toThrow();

    expect(reached).toEqual([]);
  });

  it('SEC bootstrap의 redirect는 따라가지 않고 모든 칸이 검사 못 함이다', async () => {
    const verdicts: string[] = [];
    const cells = oracle.cells.filter((it) => it.reachable).map((it) => ({ cellId: it.cellId, token: 't' }));
    const { url } = await listen((request, response) => {
      if (request.url === '/api/internal/claim') {
        response.end(JSON.stringify({ runId: 'r', attemptId: 'a', fault: 'none', cells }));
        return;
      }
      if (request.url === '/api/internal/bootstrap') return void redirect(response, `${outside}/bootstrap`, 307);
      if (request.method !== 'POST') return void service('')(request, response);
      let body = '';
      request.on('data', (chunk) => (body += chunk));
      request.on('end', () => {
        const verdict = (JSON.parse(body) as { verdict?: string }).verdict;
        if (verdict) verdicts.push(verdict);
        response.end();
      });
    });

    await processNextRun({ baseUrl: url, key: 'k', browser });

    expect(reached).toEqual([]);
    expect(verdicts).toEqual(cells.map(() => 'uninspected'));
  });
});
