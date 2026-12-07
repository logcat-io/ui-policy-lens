// 화면 문구. 권한 판정에는 쓰지 않는다. 열림·잠김은 서버 응답의 access만 따른다.
const STATUS: Record<string, string> = {
  active: '정상',
  past_due: '결제 실패',
  cancel_scheduled: '해지 예약',
  expired: '만료',
};

export const accountLabel = (plan: string, status: string) => `${plan} · ${STATUS[status] ?? status}`;
export const statusLabel = (status: string) => STATUS[status] ?? status;
export const STATUSES = Object.keys(STATUS);

const PLANS = ['Free', 'Basic', 'Pro', 'Ultimate'];

/** 디자인의 계정 줄 순서: 상태별로 묶고 그 안에서 등급순. */
export function accountOrder(a: { plan: string; status: string }, b: { plan: string; status: string }): number {
  return STATUSES.indexOf(a.status) - STATUSES.indexOf(b.status) || PLANS.indexOf(a.plan) - PLANS.indexOf(b.plan);
}
