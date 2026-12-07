import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const read = (path: string) => readFileSync(new URL(`../../${path}`, import.meta.url), 'utf8');

describe('DESIGN 예시 서비스는 토큰만 쓴다', () => {
  it.each(['service.css', 'grid.css'])('DESIGN %s에는 색·길이 원시 값이 없고 모든 var가 tokens.css에 있다', (file) => {
    // media query 조건에는 var()를 쓸 수 없어 900px 하나만 예외다.
    const css = read(`frontend/src/${file}`).replace(/\/\*[\s\S]*?\*\//g, '').replace('@media (max-width: 900px)', '');
    const defined = new Set(read('frontend/src/tokens.css').match(/--[\w-]+(?=:)/g));

    expect(css.match(/#[0-9a-fA-F]{3,8}\b|\b(?:rgb|hsl)a?\(|\b\d*\.?\d+(?:px|rem|em|pt)\b/g)).toBeNull();
    expect([...css.matchAll(/var\((--[\w-]+)/g)].map((it) => it[1]!).filter((it) => !defined.has(it))).toEqual([]);
  });
});
