import type { ReactNode } from 'react';
import type { Notice, ServiceContent } from './content';
import { accountLabel } from './labels';

const ICONS = {
  lock: 'M3.5 7h9v6.5h-9zM5.5 7V5.2a2.5 2.5 0 015 0V7',
  play: 'M5 3.5l7.5 4.5L5 12.5z',
  down: 'M8 2.5v8M4.5 7.5L8 11l3.5-3.5M3 13.5h10',
};

function Icon({ name }: { name: keyof typeof ICONS }) {
  return (
    <svg className="ico" viewBox="0 0 16 16" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round">
      <path d={ICONS[name]} />
    </svg>
  );
}

const koreanDate = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric', timeZone: 'Asia/Seoul' });

// action은 결제 흐름이 없어 누를 수 없는 글자다(D33).
function noticeCopy(notice: Notice): { message: string; action: string } | null {
  switch (notice.kind) {
    case 'none':
      return null;
    case 'payment-method':
      return { message: '결제 수단을 확인해 주세요', action: '결제 확인' };
    case 'ends-at':
      return { message: `${koreanDate.format(new Date(notice.endsAt))}에 구독이 끝나요`, action: '해지 취소' };
    case 'resubscribe':
      return { message: '구독이 만료됐어요', action: '다시 구독' };
  }
}

function lockReason(notice: Notice, requiredPlan: string): string {
  if (notice.kind === 'payment-method') return '결제 확인 후 열려요';
  if (notice.kind === 'resubscribe') return '다시 구독하면 열려요';
  return `${requiredPlan}부터 열려요`;
}

function Slot({ id, title, lockedBy, children }: { id: string; title: string; lockedBy?: string; children?: ReactNode }) {
  return (
    <section className={lockedBy ? 'slot locked' : 'slot'} data-testid={id}>
      <h3>{title}</h3>
      {lockedBy ? (
        <>
          <Icon name="lock" />
          <b>{lockedBy}</b>
        </>
      ) : (
        children
      )}
    </section>
  );
}

export function ServiceView({ content }: { content: ServiceContent }) {
  const { account, notice, free, paid, video, download, advert } = content;
  const copy = noticeCopy(notice);
  const locked = (granted: boolean, plan: string) => (granted ? {} : { lockedBy: lockReason(notice, plan) });
  return (
    <div className="svc" data-ready="true">
      <header>
        <strong>주간 설계실</strong>
        <span>{accountLabel(account.plan, account.status)}</span>
      </header>
      <div className="strips">
        {copy ? (
          <div className="strip" data-testid="notice">
            <span>{copy.message}</span>
            <span className="hint">{copy.action}</span>
          </div>
        ) : (
          <div className="strip none" data-testid="notice">
            구독 안내 없음
          </div>
        )}
        {advert !== null && (
          <aside className="strip ad" data-testid="advert">
            {advert}
          </aside>
        )}
      </div>
      <div className="slots">
        <Slot id="free" title={free.title}>
          <p>{free.body}</p>
        </Slot>
        <Slot id="paid" title="유료 본문" {...locked(paid.access === 'granted', 'Basic')}>
          {paid.access === 'granted' && <p>{paid.body}</p>}
        </Slot>
        <Slot id="video" title="강의 영상" {...locked(video.access === 'granted', 'Pro')}>
          {video.access === 'granted' && (
            <>
              <a className="media" href={video.src} aria-label={`${video.title} 재생`}>
                <Icon name="play" />
              </a>
              <p>{video.title}</p>
            </>
          )}
        </Slot>
        <Slot id="download" title="자료" {...locked(download.access === 'granted', 'Ultimate')}>
          {download.access === 'granted' && (
            <>
              <a className="media" href={download.href} download={download.name} aria-label={`${download.name} 내려받기`}>
                <Icon name="down" />
              </a>
              <p>{download.name}</p>
            </>
          )}
        </Slot>
      </div>
    </div>
  );
}
