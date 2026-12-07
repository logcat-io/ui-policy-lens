// 빈 PostgreSQL 컨테이너와 bootJar를 띄우고, 끝나면 둘 다 내린다.
import { execFileSync, spawn } from 'node:child_process';
import { createWriteStream, existsSync, mkdirSync } from 'node:fs';
import { randomBytes } from 'node:crypto';
import { createServer } from 'node:net';
import { fileURLToPath } from 'node:url';
import type { TestProject } from 'vitest/node';

declare module 'vitest' {
  interface ProvidedContext {
    baseUrl: string;
    runnerKey: string;
  }
}

const root = fileURLToPath(new URL('../..', import.meta.url));
const jar = `${root}backend/build/libs/app.jar`;
const docker = (...args: string[]) => execFileSync('docker', args, { encoding: 'utf8' }).trim();

function freePort(): Promise<number> {
  return new Promise((resolve, reject) => {
    const server = createServer().on('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const address = server.address();
      server.close(() => (typeof address === 'object' && address ? resolve(address.port) : reject(new Error('no port'))));
    });
  });
}

async function waitFor(label: string, ready: () => Promise<boolean> | boolean) {
  for (let attempt = 0; attempt < 120; attempt++) {
    try {
      if (await ready()) return;
    } catch {
      // 아직 안 떴다.
    }
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
  throw new Error(`${label} did not become ready; see runner/evidence/server.log`);
}

export default async function setup(project: TestProject) {
  if (!existsSync(jar)) throw new Error('backend/build/libs/app.jar 없음. 루트에서 `npm run test:e2e`를 실행해.');
  mkdirSync(`${root}runner/evidence`, { recursive: true });
  const database = docker(
    'run', '-d', '--rm', '-p', '127.0.0.1::5432',
    '-e', 'POSTGRES_DB=lens', '-e', 'POSTGRES_USER=lens', '-e', 'POSTGRES_HOST_AUTH_METHOD=trust',
    'postgres:19-alpine',
  );
  let server: ReturnType<typeof spawn> | undefined;
  const teardown = () => {
    server?.kill();
    docker('stop', database);
  };
  try {
    // 초기화 중의 임시 서버는 TCP를 열지 않으므로 -h로 본 서버를 기다린다.
    await waitFor('postgres', () => docker('exec', database, 'pg_isready', '-h', '127.0.0.1', '-U', 'lens') !== '');
    const databasePort = docker('port', database, '5432/tcp').split(':').at(-1);
    const port = await freePort();
    const runnerKey = randomBytes(24).toString('hex');
    const log = createWriteStream(`${root}runner/evidence/server.log`);
    server = spawn('java', ['-jar', jar], {
      env: {
        ...process.env,
        LENS_PORT: String(port),
        LENS_ADDRESS: '127.0.0.1',
        LENS_DB_URL: `jdbc:postgresql://127.0.0.1:${databasePort}/lens`,
        LENS_DB_USER: 'lens',
        SPRING_PROFILES_ACTIVE: 'fault-injection',
        LENS_RUNNER_KEY: runnerKey,
        // e2e는 칸마다 방문자를 새로 만든다.
        LENS_MAX_VISITORS: '2000',
        // 한 IP에서 방문자를 계속 만든다. IP 생성 제한은 백엔드 테스트가 따로 본다.
        LENS_CREATE_LIMIT_PER_WINDOW: '100000',
      },
    });
    server.stdout?.pipe(log);
    server.stderr?.pipe(log);
    const baseUrl = `http://127.0.0.1:${port}`;
    await waitFor('server', async () => (await fetch(`${baseUrl}/api/demo/csrf`)).ok);
    project.provide('baseUrl', baseUrl);
    project.provide('runnerKey', runnerKey);
  } catch (error) {
    teardown();
    throw error;
  }
  return teardown;
}
