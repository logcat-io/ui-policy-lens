-- run은 실행 시점의 계정 사본·결함·증거를 갖는다. 방문자가 지워지면 함께 지워진다.
create table demo_run (
    owner_id         uuid        not null references demo_visitor (owner_id) on delete cascade,
    run_id           uuid        not null unique,
    fault            text        not null check (fault in ('none', 'hidden-leak')),
    fixture_revision int         not null,
    status           text        not null check (status in ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    idempotency_key  text        not null,
    attempt_id       uuid,
    oracle_revision  text,
    created_at       timestamptz not null,
    started_at       timestamptz,
    finished_at      timestamptz,
    expires_at       timestamptz not null,
    primary key (owner_id, run_id),
    unique (owner_id, idempotency_key)
);

-- run_id가 null이면 방문자가 만지는 원본, 있으면 그 run의 사본이다.
alter table fixture_account
    add column run_id uuid references demo_run (run_id) on delete cascade,
    add column seed_status text;
update fixture_account set seed_status = status;
alter table fixture_account alter column seed_status set not null;

create table demo_run_cell (
    owner_id       uuid        not null,
    run_id         uuid        not null,
    cell_id        text        not null,
    plan           text        not null,
    status         text        not null,
    account_id     uuid,
    bootstrap_hash text unique,
    verdict        text check (verdict in ('MATCH', 'MISMATCH', 'UNINSPECTED', 'UNREACHABLE')),
    evidence       jsonb,
    screenshot     bytea,
    captured_at    timestamptz,
    primary key (owner_id, run_id, cell_id),
    foreign key (owner_id, run_id) references demo_run (owner_id, run_id) on delete cascade
);
