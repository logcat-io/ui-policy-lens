// 공개 데모의 합성 콘텐츠를 알아보는 검사기 전용 사전. 서버·프론트 코드를 가져오지 않는다.
export const CANARIES = {
  free: ['인덱스를 타지 않는 쿼리'],
  paid: ['트랜잭션 밖으로 빼고'],
  video: ['락 대기 추적하기', '/api/files/lecture-video'],
  download: ['격리 수준 점검표', '/api/files/material'],
  advert: ['기계식 키보드'],
} as const;

export const SCREEN_NOTICES = [
  { notice: 'payment-method', text: '결제 수단을 확인해 주세요' },
  { notice: 'ends-at', text: '구독이 끝나요' },
  { notice: 'resubscribe', text: '구독이 만료됐어요' },
] as const;
