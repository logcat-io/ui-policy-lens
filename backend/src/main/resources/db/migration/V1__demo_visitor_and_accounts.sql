-- 방문자와 방문자 소유 시험 계정(ADR-003). 모든 조회·쓰기는 owner_id를 조건에 넣는다.
create table demo_visitor (
    owner_id   uuid        primary key,
    fault      text        not null default 'none' check (fault in ('none', 'hidden-leak')),
    created_at timestamptz not null,
    expires_at timestamptz not null
);

create table fixture_account (
    owner_id   uuid        not null references demo_visitor (owner_id) on delete cascade,
    account_id uuid        not null,
    plan       text        not null check (plan in ('FREE', 'BASIC', 'PRO', 'ULTIMATE')),
    status     text        not null check (status in ('ACTIVE', 'PAST_DUE', 'CANCEL_SCHEDULED', 'EXPIRED')),
    ends_at    timestamptz,
    revision   bigint      not null default 0,
    primary key (owner_id, account_id),
    unique (owner_id, plan, status),
    -- D13: Free에는 유료 구독 상태가 없다.
    constraint free_is_always_active check (plan <> 'FREE' or status = 'ACTIVE'),
    constraint cancel_scheduled_has_end check (status <> 'CANCEL_SCHEDULED' or ends_at is not null)
);
