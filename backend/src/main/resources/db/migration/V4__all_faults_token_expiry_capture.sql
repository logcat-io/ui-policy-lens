alter table demo_visitor drop constraint demo_visitor_fault_check;
alter table demo_visitor add constraint demo_visitor_fault_check
    check (fault in ('none', 'hidden-leak', 'visible-leak', 'false-lock'));
alter table demo_run drop constraint demo_run_fault_check;
alter table demo_run add constraint demo_run_fault_check
    check (fault in ('none', 'hidden-leak', 'visible-leak', 'false-lock'));

-- D37: token은 발급 후 따로 만료된다.
alter table demo_run_cell add column bootstrap_expires_at timestamptz;

-- P5.3: 캡처 없는 칸은 일치·어긋남이 될 수 없다.
alter table demo_run_cell add constraint verdict_needs_capture
    check (verdict not in ('MATCH', 'MISMATCH') or screenshot is not null);
