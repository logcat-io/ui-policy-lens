import type { Verdict } from './run';
import { VERDICT_NAMES } from './copy';

const PATHS: Record<Verdict | 'pending', string> = {
  match: 'M3 8.5l3.2 3.2L13 4.8',
  mismatch: 'M4 4l8 8M12 4l-8 8',
  unreachable: 'M8 2.5a5.5 5.5 0 100 11 5.500 5.500 0 000-11M4.200 11.800l7.600-7.600',
  uninspected: 'M5.6 5.8C5.8 4.4 6.8 3.5 8.1 3.5c1.4 0 2.4.9 2.4 2.1 0 1.8-2.4 1.9-2.4 3.9M8.1 12.6v.1',
  pending: 'M8 3v5l3 2',
};

export function Badge({ verdict, count }: { verdict: Verdict | 'pending'; count?: number }) {
  return (
    <span className={`badge v-${verdict}`}>
      <svg className="ico" viewBox="0 0 16 16" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round">
        <path d={PATHS[verdict]} />
      </svg>
      {VERDICT_NAMES[verdict]}
      {count === undefined ? '' : ` ${count}`}
    </span>
  );
}
