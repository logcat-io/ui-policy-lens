// DESIGN.md의 문구. 켠 결함 이름이 아니라 관찰값(differences)에서 고른다.
import type { Cell, Difference, Resource, Verdict } from './run';
import { statusLabel } from '../service/labels';

export const RESOURCE_NAMES: Record<Resource | 'notice', string> = {
  free: '무료 아티클',
  paid: '유료 본문',
  video: '강의 영상',
  download: '자료',
  advert: '광고',
  notice: '상태 안내',
};
export const VERDICT_NAMES: Record<Verdict | 'pending', string> = {
  match: '일치',
  mismatch: '어긋남',
  unreachable: '도달 불가',
  uninspected: '검사 못 함',
  pending: '검사 중',
};
export const FAULTS = [
  { value: 'none', label: '결함 끔' },
  { value: 'hidden-leak', label: '응답 누출' },
  { value: 'visible-leak', label: '화면 노출' },
  { value: 'false-lock', label: '잘못 잠김' },
];
export const faultLabel = (value: string) => FAULTS.find((it) => it.value === value)?.label ?? value;

export const cellName = (cell: Cell) => `${cell.plan} · ${statusLabel(cell.status)}`;

export const josa = (word: string, closed: string, open: string) =>
  word + ((word.charCodeAt(word.length - 1) - 0xac00) % 28 ? closed : open);

type Kind = 'hidden' | 'visible' | 'lock' | 'missing' | 'other';

function kind(differences: Difference[]): Kind {
  const resource = differences[0]!.resource;
  const own = differences.filter((it) => it.resource === resource);
  const screen = own.find((it) => it.side === 'screen');
  const server = own.find((it) => it.side === 'server');
  if (resource === 'notice') return 'other';
  if (screen?.expected === false) return 'visible';
  if (server?.expected === false) return 'hidden';
  if (screen?.expected === true) return 'lock';
  return 'missing';
}

const resources = (differences: Difference[]) =>
  [...new Set(differences.map((it) => RESOURCE_NAMES[it.resource]))].join(', ');

export function summary(differences: Difference[]): string {
  if (differences.length === 0) return '';
  const names = resources(differences);
  const prefix = {
    hidden: '응답에만 있음',
    visible: '화면에 노출',
    lock: '잘못 잠김',
    missing: '응답에 없음',
    other: '안내가 다름',
  }[kind(differences)];
  return `${prefix}: ${names}`;
}

export function headline(differences: Difference[]): { title: string; why: string } {
  const names = resources(differences);
  switch (kind(differences)) {
    case 'hidden':
      return {
        title: `화면은 잠겼는데 응답에 ${josa(names, '이', '가')} 있어`,
        why: '화면에서는 잠겼지만 서버는 본문을 보냈어. 권한 표와 응답을 비교해 봐.',
      };
    case 'visible':
      return { title: `권한 없는 ${josa(names, '이', '가')} 화면에 보여`, why: '응답에도 있고 화면에도 그려졌어.' };
    case 'lock':
      return { title: `권한이 있는데 ${josa(names, '이', '가')} 잠겼어`, why: '서버는 보냈는데 화면이 잠갔어.' };
    case 'missing':
      return { title: `권한이 있는데 응답에 ${josa(names, '이', '가')} 없어`, why: '서버가 보내지 않았어.' };
    case 'other':
      return { title: '상태 안내가 권한 표와 달라', why: '대조표에서 어느 쪽이 다른지 확인해.' };
  }
}

export function failureText(failure: string | null): string {
  if (!failure) return '수집에 실패했어';
  if (failure.includes('capture clipped')) return '캡처가 잘렸어';
  if (failure.includes('Timeout') || failure.includes('초과')) return '응답 시간 초과';
  return /[가-힣]/.test(failure) ? failure : '수집에 실패했어';
}
