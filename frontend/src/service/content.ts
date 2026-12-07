// 서버 JSON은 타입 선언으로 믿지 않고 읽을 때 검사한다.

export type Notice =
  | { kind: 'none' | 'payment-method' | 'resubscribe' }
  | { kind: 'ends-at'; endsAt: string };

export type Article = { title: string; body: string };
export type Locked = { access: 'locked' };

export type ServiceContent = {
  account: { plan: string; status: string };
  notice: Notice;
  free: Article;
  paid: Locked | ({ access: 'granted' } & Article);
  video: Locked | { access: 'granted'; title: string; src: string };
  download: Locked | { access: 'granted'; name: string; href: string };
  advert: string | null;
};

function record(value: unknown, path: string): Record<string, unknown> {
  if (typeof value !== 'object' || value === null) throw new Error(`invalid response: ${path}`);
  return value as Record<string, unknown>;
}

function text(value: unknown, path: string): string {
  if (typeof value !== 'string') throw new Error(`invalid response: ${path}`);
  return value;
}

function gated<T>(value: unknown, path: string, granted: (data: Record<string, unknown>) => T) {
  const data = record(value, path);
  if (data.access === 'locked') return { access: 'locked' as const };
  if (data.access !== 'granted') throw new Error(`invalid response: ${path}.access`);
  return { access: 'granted' as const, ...granted(data) };
}

function article(data: Record<string, unknown>, path: string): Article {
  return { title: text(data.title, `${path}.title`), body: text(data.body, `${path}.body`) };
}

function notice(value: unknown): Notice {
  const data = record(value, 'notice');
  switch (data.kind) {
    case 'none':
    case 'payment-method':
    case 'resubscribe':
      return { kind: data.kind };
    case 'ends-at':
      return { kind: data.kind, endsAt: text(data.endsAt, 'notice.endsAt') };
    default:
      throw new Error('invalid response: notice.kind');
  }
}

export function parseServiceContent(value: unknown): ServiceContent {
  const data = record(value, 'root');
  const account = record(data.account, 'account');
  return {
    account: { plan: text(account.plan, 'account.plan'), status: text(account.status, 'account.status') },
    notice: notice(data.notice),
    free: article(record(data.free, 'free'), 'free'),
    paid: gated(data.paid, 'paid', (paid) => article(paid, 'paid')),
    video: gated(data.video, 'video', (video) => ({
      title: text(video.title, 'video.title'),
      src: text(video.src, 'video.src'),
    })),
    download: gated(data.download, 'download', (file) => ({
      name: text(file.name, 'download.name'),
      href: text(file.href, 'download.href'),
    })),
    advert: data.advert === null ? null : text(data.advert, 'advert'),
  };
}
