import type { ServiceContent } from './content';

/**
 * 공개 데모의 false-lock 결함. 서버가 header를 보낼 때만 화면이 유료 본문을 잘못 잠근다.
 * 잠그기만 할 수 있고 여는 값은 없다.
 */
export function applyScreenFault(content: ServiceContent, fault: string | null): ServiceContent {
  return fault === 'lock-paid' ? { ...content, paid: { access: 'locked' } } : content;
}
