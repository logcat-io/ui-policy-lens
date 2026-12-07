import { useCallback, useEffect, useRef, useState } from 'react';
import { flushSync } from 'react-dom';

export type LoadResult<T> = { kind: 'ready'; content: T } | { kind: 'signed-out' } | { kind: 'error' };
export type View<T> = LoadResult<T> | { kind: 'loading' };

/**
 * 보호 콘텐츠의 수명(P3). 페이지를 떠날 때 동기적으로 비우고, 돌아오면 다시 조회한다.
 * 요청마다 번호를 올려서 늦게 도착한 이전 응답을 버린다.
 */
export function useServiceContent<T>(load: (signal: AbortSignal) => Promise<LoadResult<T>>) {
  const [view, setView] = useState<View<T>>({ kind: 'loading' });
  const generation = useRef(0);
  const controller = useRef<AbortController | null>(null);

  const discard = useCallback(() => {
    generation.current += 1;
    controller.current?.abort();
    setView({ kind: 'loading' });
  }, []);

  const reload = useCallback(() => {
    discard();
    const mine = generation.current;
    const next = new AbortController();
    controller.current = next;
    const apply = (result: LoadResult<T>) => {
      if (generation.current === mine) setView(result);
    };
    load(next.signal).then(apply, () => apply({ kind: 'error' }));
  }, [discard, load]);

  useEffect(() => {
    // bfcache에 보관되기 전에 DOM까지 지워야 복원 첫 화면에 이전 내용이 없다.
    const onPageHide = () => flushSync(discard);
    const onPageShow = (event: PageTransitionEvent) => {
      if (event.persisted) reload();
    };
    window.addEventListener('pagehide', onPageHide);
    window.addEventListener('pageshow', onPageShow);
    window.addEventListener('popstate', reload);
    reload();
    return () => {
      window.removeEventListener('pagehide', onPageHide);
      window.removeEventListener('pageshow', onPageShow);
      window.removeEventListener('popstate', reload);
      discard();
    };
  }, [discard, reload]);

  return { view, reload };
}
