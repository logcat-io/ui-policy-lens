// private bootstrap이 돌려준 세션 cookie를 공개 HTTPS origin의 칸 context에 옮기기 위한 검증.

/** Set-Cookie 헤더 배열에서 JSESSIONID 정확히 하나를 읽고 속성을 확인한다. 값은 오류 메시지에 넣지 않는다. */
export function parseSessionCookie(setCookies: string[]): string {
  const sessions = setCookies.filter((line) => line.trimStart().startsWith('JSESSIONID='));
  if (sessions.length !== 1) throw new Error(`bootstrap returned ${sessions.length} JSESSIONID cookies`);
  const [pair, ...attributes] = sessions[0]!.split(';').map((part) => part.trim());
  const value = pair!.slice('JSESSIONID='.length);
  if (!value) throw new Error('bootstrap JSESSIONID is empty');
  const flags = new Map(attributes.map((part) => {
    const [name, ...rest] = part.split('=');
    return [name!.toLowerCase(), rest.join('=')] as const;
  }));
  if (flags.get('path') !== '/') throw new Error('bootstrap JSESSIONID Path must be /');
  if (!flags.has('secure')) throw new Error('bootstrap JSESSIONID must be Secure');
  if (!flags.has('httponly')) throw new Error('bootstrap JSESSIONID must be HttpOnly');
  if (flags.get('samesite')?.toLowerCase() !== 'lax') throw new Error('bootstrap JSESSIONID must be SameSite=Lax');
  if (flags.has('domain')) throw new Error('bootstrap JSESSIONID must not set Domain');
  return value;
}

/** userinfo·query·fragment 없이 루트 path만 있는 http(s) origin. */
export function parseOrigin(text: string): string {
  const url = new URL(text);
  if (url.protocol !== 'https:' && url.protocol !== 'http:') throw new Error('origin must be http(s)');
  if (url.username || url.password || url.search || url.hash || url.pathname !== '/') {
    throw new Error('origin must be scheme://host[:port] only');
  }
  if (/[?#]/.test(text)) throw new Error('origin must be scheme://host[:port] only');
  return url.origin;
}
