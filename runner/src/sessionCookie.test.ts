import { describe, expect, it } from 'vitest';
import { parseSessionCookie, parseOrigin } from './sessionCookie.ts';

const good = 'JSESSIONID=ABC123; Path=/; Secure; HttpOnly; SameSite=Lax';

describe('T2 private bootstrap의 JSESSIONID 파싱', () => {
  it('정상 헤더는 값을 돌려주고 쉼표가 든 다른 cookie와 섞여도 정식 배열로 처리한다', () => {
    expect(parseSessionCookie([good, 'XSRF-TOKEN=a,b; Path=/'])).toBe('ABC123');
  });

  it.each([
    ['없음', ['XSRF-TOKEN=a']],
    ['둘', [good, good]],
    ['빈 값', ['JSESSIONID=; Path=/; Secure; HttpOnly; SameSite=Lax']],
    ['Secure 없음', ['JSESSIONID=A; Path=/; HttpOnly; SameSite=Lax']],
    ['HttpOnly 없음', ['JSESSIONID=A; Path=/; Secure; SameSite=Lax']],
    ['SameSite 다름', ['JSESSIONID=A; Path=/; Secure; HttpOnly; SameSite=None']],
    ['Path 다름', ['JSESSIONID=A; Path=/x; Secure; HttpOnly; SameSite=Lax']],
    ['Domain 있음', ['JSESSIONID=A; Path=/; Domain=lens.test; Secure; HttpOnly; SameSite=Lax']],
  ])('%s이면 거부한다', (_name, headers) => {
    expect(() => parseSessionCookie(headers)).toThrow();
  });

  it('오류 메시지에 cookie 값을 담지 않는다', () => {
    try {
      parseSessionCookie(['JSESSIONID=SECRETVALUE; Path=/; HttpOnly; SameSite=Lax']);
    } catch (error) {
      expect(String(error)).not.toContain('SECRETVALUE');
    }
  });
});

describe('T2 origin 검증', () => {
  it.each(['https://lens.test:8060', 'http://app:8061', 'https://x.y/'])('%s 허용', (value) => {
    expect(parseOrigin(value)).toBeTruthy();
  });
  it.each(['https://u:p@x', 'https://x/path', 'https://x?q=1', 'https://x#f', 'ftp://x', 'nope'])('%s 거부', (value) => {
    expect(() => parseOrigin(value)).toThrow();
  });
});
